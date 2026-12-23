/**
 * CampusLink 同步后端 —— 阿里云 ESA 边缘函数 + OSS 对象存储
 *
 * ## 为什么是 OSS
 *
 * 边缘存储（EdgeKV）是最终一致的，只有 get/put/delete，没有 list/CAS，
 * 实测会出现"写入后几十秒读不到"和"读-改-写覆盖别人数据"。
 * OSS 强一致、支持 If-Match 条件写，正好当乐观锁用；数据按
 * "每用户一个 JSON 对象"存，一次 GET + 一次 PUT 就能完成同步。
 *
 * ## 运行时约束（每条都对应一处设计）
 *
 * - 入口 Workers 风格：`export default { fetch(request, env, ctx) }`
 * - **没有 TCP/socket**（实测 hasConnect/hasSocket 都是 undefined），
 *   所以连不了 MySQL —— 数据只能放 HTTP 可达的存储
 * - **出站会丢弃 Authorization 头**（实测 OSS 报 "Authorization header
 *   value is empty"），所以 OSS 一律用**预签名 URL**（签名放 query）
 * - CPU 时间片 5/50/100ms：PBKDF2 只用 10000 次（实测 7ms）
 * - 子请求 ≤4：每次请求只碰 OSS 一两次
 * - 无环境变量配置：密钥/桶名由部署脚本注入 INJECTED_CONFIG
 *
 * ## 存储布局
 *
 *   acct/{email}.json   → 账号（盐、哈希、迭代数、令牌版本）
 *   data/{uid}.json     → 该用户六张表的全部数据
 */

// 部署时由脚本整行替换成真实配置（源码里永远是空对象）
const INJECTED_CONFIG = {}

// ======================================================================
// 表配置
// ======================================================================

const TABLES = {
  timetable_entries: { key: 'entries', idField: 'entry_id' },
  terms: { key: 'terms', idField: 'term_id' },
  period_schedules: { key: 'schedules', idField: 'schedule_id' },
  timetable_overrides: { key: 'overrides', idField: 'override_id' },
  todos: { key: 'todos', idField: 'todo_id' },
  user_profiles: { key: 'profile', idField: 'user_id', singleRow: true },
  quiz_banks: { key: 'quiz_banks', idField: 'bank_id' },
  quiz_questions: { key: 'quiz_questions', idField: 'question_id' },
  quiz_sessions: { key: 'quiz_sessions', idField: 'session_id' },
  quiz_answers: { key: 'quiz_answers', idField: 'answer_id' },
  quiz_wrong_items: { key: 'quiz_wrong_items', idField: 'wrong_id' },
  quiz_favorites: { key: 'quiz_favorites', idField: 'favorite_id' },
  quiz_shares: { key: 'quiz_shares', idField: 'share_id' },
}

const ACCESS_TTL = 7 * 24 * 3600
const REFRESH_TTL = 30 * 24 * 3600
const PBKDF2_ITER = 10000
// 防盗刷护栏：单表 1MB（正常课表约 20KB）、单请求体 256KB。
// 被刷时每个账号/每次请求的成本有硬上限，账单不会失控。
// 题库导入可能一次上传几百道题（539 题约 280KB），请求体上限放宽到 2MB，
// 客户端 pushAll 也按 300KB 分片；单表上限 4MB（539 题约 300KB，留足余量）。
const DATA_MAX_BYTES = 4 * 1024 * 1024
const BODY_MAX_BYTES = 2 * 1024 * 1024

// 管理员：独立口令（部署时注入 PBKDF2 哈希与盐），令牌 4 小时过期。
// 管理页面由本函数直接返回，避免再部署一个静态站点。
const ADMIN_TOKEN_TTL = 4 * 3600
const ADMIN_INDEX_KEY = 'admin/users.json'
const ADMIN_LOGIN_MAX = 5
const ADMIN_LOGIN_LOCK_MS = 15 * 60 * 1000

// ======================================================================
// 基础工具
// ======================================================================

const enc = new TextEncoder()
const NL = String.fromCharCode(10)

function b64url(bytes) {
  let bin = ''
  const arr = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes)
  for (let i = 0; i < arr.length; i++) bin += String.fromCharCode(arr[i])
  return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
}

function b64urlEncodeText(t) {
  return b64url(enc.encode(t))
}

function b64urlDecodeText(s) {
  const pad = s.replace(/-/g, '+').replace(/_/g, '/')
  const bin = atob(pad + '='.repeat((4 - (pad.length % 4)) % 4))
  const bytes = new Uint8Array(bin.length)
  for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i)
  return new TextDecoder().decode(bytes)
}

function toHex(bytes) {
  const arr = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes)
  return Array.from(arr).map((b) => b.toString(16).padStart(2, '0')).join('')
}

function randomHex(n) {
  const buf = new Uint8Array(n)
  crypto.getRandomValues(buf)
  return toHex(buf)
}

async function sha256Hex(text) {
  return toHex(await crypto.subtle.digest('SHA-256', enc.encode(text)))
}

async function pbkdf2(password, saltHex, iterations) {
  const key = await crypto.subtle.importKey('raw', enc.encode(password), { name: 'PBKDF2' }, false, [
    'deriveBits',
  ])
  const salt = new Uint8Array(saltHex.match(/.{2}/g).map((h) => parseInt(h, 16)))
  const bits = await crypto.subtle.deriveBits(
    { name: 'PBKDF2', salt, iterations, hash: 'SHA-256' },
    key,
    256,
  )
  return toHex(bits)
}

async function hmac(keyBytes, dataBytes) {
  const k = await crypto.subtle.importKey('raw', keyBytes, { name: 'HMAC', hash: 'SHA-256' }, false, [
    'sign',
  ])
  return new Uint8Array(await crypto.subtle.sign('HMAC', k, dataBytes))
}

async function signJwt(payload, secret) {
  const header = b64urlEncodeText(JSON.stringify({ alg: 'HS256', typ: 'JWT' }))
  const body = b64urlEncodeText(JSON.stringify(payload))
  const sig = await hmac(enc.encode(secret), enc.encode(`${header}.${body}`))
  return `${header}.${body}.${b64url(sig)}`
}

async function verifyJwt(token, secret) {
  const parts = String(token || '').split('.')
  if (parts.length !== 3) return null
  const [header, body, sig] = parts
  const expected = b64url(await hmac(enc.encode(secret), enc.encode(`${header}.${body}`)))
  // 恒定时间比较：`!==` 逐字符提前返回，会把"前几位猜对了"泄露成时序差
  if (!safeEqual(expected, sig)) return null
  let payload
  try {
    payload = JSON.parse(b64urlDecodeText(body))
  } catch {
    return null
  }
  if (!payload || !payload.sub) return null
  if (payload.exp && payload.exp * 1000 < Date.now()) return null
  return payload
}

function safeEqual(a, b) {
  const x = String(a)
  const y = String(b)
  if (x.length !== y.length) return false
  let diff = 0
  for (let i = 0; i < x.length; i++) diff |= x.charCodeAt(i) ^ y.charCodeAt(i)
  return diff === 0
}

// ======================================================================
// OSS 客户端（V4 预签名）
// ======================================================================

/** OSS 的 UriEncode：只保留 unreserved 字符，路径里的 / 不编码 */
function uriEncode(str, keepSlash = false) {
  let out = ''
  for (const b of enc.encode(str)) {
    const ch = String.fromCharCode(b)
    if (/[A-Za-z0-9\-_.~]/.test(ch)) out += ch
    else if (keepSlash && ch === '/') out += '/'
    else out += '%' + b.toString(16).toUpperCase().padStart(2, '0')
  }
  return out
}

function ossTimestamp() {
  return new Date().toISOString().replace(/[-:]/g, '').replace(/\.\d{3}Z$/, 'Z')
}

/**
 * 生成 OSS V4 预签名 URL。
 *
 * 两个必须踩准的点（都实测踩过）：
 * 1. 预签名时 canonical headers 与 additional headers 都是空串，
 *    不能写成 `host:...`；
 * 2. 请求不能带 content-type，它是默认参与签名的头，带了就失配。
 */
async function ossSignedUrl(cfg, method, key, expires = 900, extraParams = {}) {
  const timestamp = ossTimestamp()
  const date = timestamp.slice(0, 8)
  const scope = `${date}/${cfg.region}/oss/aliyun_v4_request`
  const params = {
    'x-oss-credential': `${cfg.accessKeyId}/${scope}`,
    'x-oss-date': timestamp,
    'x-oss-expires': String(expires),
    'x-oss-signature-version': 'OSS4-HMAC-SHA256',
    ...extraParams,
  }
  const canonicalQuery = Object.keys(params)
    .sort()
    .map((k) => `${uriEncode(k)}=${uriEncode(params[k])}`)
    .join('&')

  // 注意：canonical URI 要带桶名，**实际请求路径不带**（虚拟主机风格，
  // 桶名已经在域名里）。早先把两者写成同一个，路径里出现两次桶名，签名必失配。
  const canonicalUri = uriEncode(`/${cfg.bucket}/${key}`, true)
  const canonicalRequest = [
    method,
    canonicalUri,
    canonicalQuery,
    '',
    '',
    'UNSIGNED-PAYLOAD',
  ].join(NL)

  const stringToSign = ['OSS4-HMAC-SHA256', timestamp, scope, await sha256Hex(canonicalRequest)].join(NL)

  const kDate = await hmac(enc.encode(`aliyun_v4${cfg.accessKeySecret}`), enc.encode(date))
  const kRegion = await hmac(kDate, enc.encode(cfg.region))
  const kService = await hmac(kRegion, enc.encode('oss'))
  const kSigning = await hmac(kService, enc.encode('aliyun_v4_request'))
  const signature = toHex(await hmac(kSigning, enc.encode(stringToSign)))

  const path = uriEncode(`/${key}`, true)
  return `https://${cfg.bucket}.${cfg.endpoint}${path}?${canonicalQuery}&x-oss-signature=${signature}`
}

/** 读 JSON 对象；不存在返回 { value: null, etag: null } */
async function ossGetJson(cfg, key) {
  const res = await fetch(await ossSignedUrl(cfg, 'GET', key))
  if (res.status === 404) return { value: null, etag: null }
  if (!res.ok) {
    throw new Error(`OSS GET ${key} 失败：${res.status} ${(await res.text()).slice(0, 160)}`)
  }
  const text = await res.text()
  const etag = res.headers.get('etag') || null
  let value = null
  try {
    value = text ? JSON.parse(text) : null
  } catch {
    value = null
  }
  return { value, etag }
}

/**
 * 写 JSON 对象。带 etag 时用 If-Match 做乐观锁：被并发改过返回 412，
 * 调用方重新读取再合并，避免旧数据覆盖新数据。
 * （if-match 不是默认签名头，不影响预签名校验。）
 */
async function ossPutJson(cfg, key, value, etag) {
  const body = JSON.stringify(value)
  if (body.length > DATA_MAX_BYTES) {
    const err = new Error('数据超过单对象上限')
    err.code = 'TOO_LARGE'
    throw err
  }
  // 管理端的对象（用户索引、登录限流、账号状态）没有稳定的 ETag 写入语义；
  // 线上 OSS 实测启用 if-match 会返回 NotImplemented，因此这些路径只做普通覆盖写。
  const headers = {}
  if (etag && !key.startsWith('admin/') && !key.startsWith('acct/')) headers['if-match'] = etag
  const res = await fetch(await ossSignedUrl(cfg, 'PUT', key), {
    method: 'PUT',
    headers,
    body: enc.encode(body),
  })
  if (res.status === 412) return { conflict: true, etag: null }
  if (!res.ok) {
    throw new Error(`OSS PUT ${key} 失败：${res.status} ${(await res.text()).slice(0, 160)}`)
  }
  return { conflict: false, etag: res.headers.get('etag') || null }
}

// ======================================================================
// 账号与数据文档
// ======================================================================

async function uidForEmail(email) {
  return (await sha256Hex(`uid:${String(email).toLowerCase()}`)).slice(0, 32)
}

/**
 * 账号对象的 key。
 *
 * 用邮箱的哈希而不是邮箱本身：邮箱里的 `@`、`.` 在 URL 里要编码，
 * 而不同运行时对路径编码的规范化不一致（实测导致 OSS 签名失配）。
 * 纯十六进制 key 没有任何需要编码的字符，最稳。
 */
async function acctKey(email) {
  return `acct/${await sha256Hex(String(email || '').toLowerCase())}.json`
}

/**
 * 数据对象 key：**每张表一个对象**。
 *
 * 为什么不整用户一个对象：OSS 的 PutObject **不支持 If-Match**
 * （返回 NotImplemented），拿不到 CAS 就只能靠"读-改-写"。
 * 拆成每表一个对象后，并发写最坏只影响同一张表，不会把整份课表带走。
 */
function dataKey(uid, table) {
  return `data/${uid}/${TABLES[table].key}.json`
}

/** 读某张表的数据：返回 { rows: {id: row}, profile: row|null } */
async function loadTable(cfg, uid, table) {
  const cfgT = TABLES[table]
  const { value } = await ossGetJson(cfg, dataKey(uid, table))
  if (cfgT.singleRow) {
    return { rows: {}, profile: value && typeof value === 'object' ? value : null }
  }
  return { rows: value && typeof value === 'object' ? value : {}, profile: null }
}

async function loadAdminIndex(cfg) {
  const { value } = await ossGetJson(cfg, ADMIN_INDEX_KEY)
  return value && typeof value === 'object' && Array.isArray(value.users) ? value : { users: [] }
}

function decodeXmlText(s) {
  return String(s || '')
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&apos;/g, "'")
}

/** 列一批 acct/ 对象；start_after 用于分批，单请求只处理一个账号。 */
async function listAccountKeys(cfg, startAfter) {
  const extra = { 'list-type': '2', prefix: 'acct/', 'max-keys': '1' }
  if (startAfter) extra['start-after'] = startAfter
  // ListObjectsV2 必须请求桶根目录，用 prefix 过滤；请求 /acct/ 会被当成取对象本身。
  const url = await ossSignedUrl(cfg, 'GET', '', 900, extra)
  const res = await fetch(url)
  if (!res.ok) {
    const detail = (await res.text()).slice(0, 200)
    throw new Error(`OSS ListObjects 失败：${res.status} ${detail}`)
  }
  const xml = await res.text()
  const keys = []
  for (const m of xml.matchAll(/<Key>([^<]+)<\/Key>/g)) {
    const key = decodeXmlText(m[1])
    if (/^acct\/[0-9a-f]{64}\.json$/.test(key)) keys.push(key)
  }
  return keys
}

/** 一次把最多一个未索引账号补进 admin/users.json，返回下一批游标。 */
async function rebuildAdminIndexBatch(cfg, startAfter) {
  const { value: indexRaw, etag } = await ossGetJson(cfg, ADMIN_INDEX_KEY)
  const index = indexRaw && Array.isArray(indexRaw.users) ? indexRaw : { users: [] }
  const keys = await listAccountKeys(cfg, startAfter)
  if (!keys.length) return { ok: true, added: 0, done: true, next_start_after: null }

  let added = 0
  for (const key of keys) {
    const { value: row } = await ossGetJson(cfg, key)
    if (!row?.email || findAdminEntry(index, row.email)) continue
    index.users.push({
      email: row.email,
      id: row.id,
      created_at: row.created_at || null,
      disabled: !!row.disabled,
    })
    added = 1
    break
  }
  if (added) {
    const saved = await saveAdminIndex(cfg, index, etag)
    if (saved.conflict || saved.tooLarge) return restError(409, '用户索引更新冲突，请重试')
  }
  return { ok: true, added, done: false, next_start_after: keys[keys.length - 1] }
}

async function saveAdminIndex(cfg, index, etag) {
  if (index.users.length > 5000) return { conflict: true, etag: null, tooLarge: true }
  index.users.sort((a, b) => String(a.email || '').localeCompare(String(b.email || '')))
  return await ossPutJson(cfg, ADMIN_INDEX_KEY, index, etag)
}

async function adminPasswordConfigured(cfg) {
  return !!(cfg.adminPasswordHash && cfg.adminPasswordSalt)
}

async function verifyAdminPassword(cfg, password) {
  if (!(await adminPasswordConfigured(cfg))) return false
  const hash = await pbkdf2(String(password || ''), cfg.adminPasswordSalt, Number(cfg.adminPasswordIter || PBKDF2_ITER))
  return safeEqual(hash, cfg.adminPasswordHash)
}

async function issueAdminToken(cfg) {
  const now = Math.floor(Date.now() / 1000)
  return signJwt(
    { role: 'campuslink_admin', sub: 'admin', aud: 'campuslink-admin', iat: now, exp: now + ADMIN_TOKEN_TTL },
    cfg.authSecret,
  )
}

async function requireAdmin(cfg, request) {
  const payload = await verifyJwt(bearer(request) || '', cfg.authSecret)
  if (!payload || payload.role !== 'campuslink_admin' || payload.aud !== 'campuslink-admin') {
    return { error: restError(401, '管理员登录已过期') }
  }
  return { payload }
}

function publicUserView(row) {
  return {
    id: row.id,
    email: row.email,
    created_at: row.created_at || null,
    disabled: !!row.disabled,
    disabled_at: row.disabled_at || null,
  }
}

function findAdminEntry(index, emailOrId) {
  const needle = String(emailOrId || '').toLowerCase()
  return index.users.find((u) => String(u.email || '').toLowerCase() === needle || String(u.id || '') === needle)
}

/** 管理后台靠索引列出用户；注册时顺手补索引，失败不影响主流程。 */
async function runCatchingSafe(fn) {
  try { return await fn() } catch { return null }
}

async function ensureAdminUserIndex(cfg, row) {
  if (!row?.email) return
  const { value, etag } = await ossGetJson(cfg, ADMIN_INDEX_KEY)
  const index = value && Array.isArray(value.users) ? value : { users: [] }
  if (findAdminEntry(index, row.email)) return
  index.users.push({
    email: row.email,
    id: row.id,
    created_at: row.created_at || null,
    disabled: !!row.disabled,
  })
  await saveAdminIndex(cfg, index, etag)
}

async function adminLoginKey(request) {
  const raw = request.headers.get('cf-connecting-ip') || request.headers.get('x-forwarded-for') || 'local'
  return `admin-login/${await sha256Hex(String(raw).split(',')[0].trim())}.json`
}

async function handleAdminLogin(cfg, request) {
  if (!(await adminPasswordConfigured(cfg))) {
    return restError(503, '管理员密码未配置：部署时设置 ADMIN_PASSWORD')
  }
  const key = await adminLoginKey(request)
  const { value: rawAttempts } = await ossGetJson(cfg, key)
  const attempts = {
    count: Number(rawAttempts?.count) || 0,
    until: Number(rawAttempts?.until) || 0,
  }
  if (attempts.until > Date.now()) return restError(429, '尝试过多，请稍后再试')
  const body = await readJson(request)
  if (!(await verifyAdminPassword(cfg, body?.password))) {
    attempts.count += 1
    if (attempts.count >= ADMIN_LOGIN_MAX) attempts.until = Date.now() + ADMIN_LOGIN_LOCK_MS
    await ossPutJson(cfg, key, attempts)
    return restError(401, '管理员密码错误')
  }
  // 明文密码绝不写入存储；这里只清掉匿名 IP 对应的失败计数
  await ossPutJson(cfg, key, { count: 0, until: 0 })
  return json({ token: await issueAdminToken(cfg), expires_in: ADMIN_TOKEN_TTL })
}

async function handleAdminUsers(cfg, request, url) {
  const method = request.method.toUpperCase()
  const q = String(url.searchParams.get('q') || '').trim().toLowerCase()
  if (method === 'GET') {
    const { value: indexRaw } = await ossGetJson(cfg, ADMIN_INDEX_KEY)
    const index = indexRaw && Array.isArray(indexRaw.users) ? indexRaw : { users: [] }
    const users = index.users
      .filter((u) => !q || String(u.email || '').toLowerCase().includes(q) || String(u.id || '').includes(q))
      .map((u) => publicUserView(u))
    // 索引是登录时补写的；历史账号可能尚未进索引，按邮箱精确查询时直接读账号对象
    if (q.includes('@') && !users.some((u) => String(u.email || '').toLowerCase() === q)) {
      const { value: row } = await ossGetJson(cfg, await acctKey(q))
      if (row) users.push(publicUserView(row))
    }
    return json({ users })
  }

  const body = await readJson(request)
  const target = String(body?.email || body?.id || '').trim().toLowerCase()
  if (!target) return restError(400, '缺少用户邮箱或 ID')
  // 账号对象按邮箱哈希存储；传 ID 时先从管理索引解析出邮箱
  const { value: indexRaw, etag: indexEtag } = await ossGetJson(cfg, ADMIN_INDEX_KEY)
  const index = indexRaw && Array.isArray(indexRaw.users) ? indexRaw : { users: [] }
  const indexed = findAdminEntry(index, target)
  const email = indexed?.email ? String(indexed.email) : target
  const { value: row, etag } = await ossGetJson(cfg, await acctKey(email))
  if (!row) return restError(404, '用户不存在')
  let entry = indexed || findAdminEntry(index, row.email)
  if (!entry) {
    entry = { email: row.email, id: row.id }
    index.users.push(entry)
  }
  if (body?.action === 'disable') {
    const disabledAt = new Date().toISOString()
    entry.disabled = true
    entry.disabled_at = disabledAt
    row.disabled = true
    row.disabled_at = disabledAt
    row.tv = (row.tv || 0) + 1
    await ossPutJson(cfg, await acctKey(row.email), row, etag)
    const saved = await saveAdminIndex(cfg, index, indexEtag)
    if (saved.conflict || saved.tooLarge) return restError(409, '用户索引更新冲突，请重试')
    return json({ ok: true, disabled: true })
  }
  if (body?.action === 'enable') {
    entry.disabled = false
    delete entry.disabled_at
    delete row.disabled
    delete row.disabled_at
    await ossPutJson(cfg, await acctKey(row.email), row, etag)
    const saved = await saveAdminIndex(cfg, index, indexEtag)
    if (saved.conflict || saved.tooLarge) return restError(409, '用户索引更新冲突，请重试')
    return json({ ok: true, disabled: false })
  }
  if (body?.action === 'delete') {
    const key = await acctKey(row.email)
    // 线上 OSS 子账号只有 Get/Put/Head；这里用覆盖写让账号立即失效并移出索引，
    // 用户数据文件保留，便于误删后找回，也不依赖 DeleteObject 权限。
    const deletedAt = new Date().toISOString()
    const salt = randomHex(16)
    await ossPutJson(cfg, key, {
      ...row,
      disabled: true,
      deleted: true,
      deleted_at: deletedAt,
      disabled_at: deletedAt,
      tv: (row.tv || 0) + 1,
      salt,
      hash: randomHex(32),
      iter: PBKDF2_ITER,
    })
    const next = { users: index.users.filter((u) => String(u.email || '').toLowerCase() !== String(row.email).toLowerCase()) }
    const saved = await saveAdminIndex(cfg, next, indexEtag)
    if (saved.conflict || saved.tooLarge) return restError(409, '用户索引更新冲突，账号已失效但索引未更新，请重试')
    return json({ ok: true, deleted: true })
  }
  return restError(400, '不支持的用户操作')
}

/** 从快照题目提取目录标签：题目标签可能存为数组 tags 或 JSON 字符串 tags_json。 */
function collectTagsFromQuestions(questions, limit = 8) {
  const out = []
  for (const q of Array.isArray(questions) ? questions : []) {
    let tags = q?.tags
    if (!Array.isArray(tags) && typeof q?.tags_json === 'string') {
      try { tags = JSON.parse(q.tags_json) } catch { tags = [] }
    }
    for (const t of Array.isArray(tags) ? tags : []) {
      const s = String(t || '').trim()
      if (s && !out.includes(s)) out.push(s)
      if (out.length >= limit) return out
    }
  }
  return out
}

async function handleAdminBanks(cfg, request, url) {
  const method = request.method.toUpperCase()
  const catalog = await readPublicCatalog(cfg)
  if (method === 'GET') {
    const q = String(url.searchParams.get('q') || '').trim().toLowerCase()
    const banks = Object.values(catalog.banks)
      .filter((b) => {
        if (!q) return true
        const hay = [b.name, b.description, b.bank_id, ...(Array.isArray(b.tags) ? b.tags : [])]
          .map((x) => String(x || '').toLowerCase())
          .join(' ')
        return hay.includes(q)
      })
      .map((b) => ({
        bank_id: b.bank_id,
        name: b.name,
        description: b.description,
        question_count: b.question_count,
        tags: b.tags,
        updated_at: b.updated_at,
        share_code: b.share_code,
        hidden: !!b.hidden,
        unpublished_at: b.unpublished_at || null,
      }))
    // 已下架的排后面，其余保持目录中的顺序
    banks.sort((a, b) => Number(a.hidden) - Number(b.hidden))
    return json({ banks })
  }
  const body = await readJson(request)
  const bankId = String(body?.bank_id || '').trim()
  const action = body?.action
  if (!isValidId(bankId)) return restError(400, 'invalid bank_id')
  let entry = catalog.banks[bankId]
  if (action === 'publish' && !entry) {
    // 兼容旧数据：早期“下架”会删除目录项，但分享快照仍在；
    // 管理员可按分享码从快照恢复目录项并重新上架。
    const code = String(body?.share_code || '').trim().toUpperCase()
    if (!isValidId(code)) return restError(404, '公共题库不存在')
    const snap = await readShareSnapshot(cfg, code)
    if (!snap || !snap.bank || String(snap.bank.bank_id || '') !== bankId) {
      return restError(404, '题库快照不存在')
    }
    const qs = Array.isArray(snap.questions) ? snap.questions.filter((q) => !q.deleted_at) : []
    const tags = collectTagsFromQuestions(qs)
    entry = {
      bank_id: bankId,
      uid: snap.bank.user_id,
      share_code: code,
      name: String(snap.bank.name || '未命名题库'),
      description: String(snap.bank.description || ''),
      question_count: qs.length,
      tags,
      updated_at: snap.bank.updated_at || new Date().toISOString(),
      hidden: true,
    }
    catalog.banks[bankId] = entry
  }
  if (!entry) return restError(404, '公共题库不存在')
  if (action === 'feature') {
    entry.tags = Array.isArray(entry.tags) ? entry.tags : []
    if (!entry.tags.includes('推荐')) entry.tags.unshift('推荐')
  } else if (action === 'unfeature') {
    entry.tags = (entry.tags || []).filter((t) => t !== '推荐')
  } else if (action === 'unpublish') {
    // 下架 = 隐藏目录项 + 撤销分享快照；不删除题目数据，可由管理员重新上架。
    entry.hidden = true
    entry.unpublished_at = new Date().toISOString()
    const code = String(entry.share_code || '')
    if (isValidId(code)) {
      const snap = await readShareSnapshot(cfg, code)
      if (snap && snap.share) {
        const now = new Date().toISOString()
        snap.share = { ...snap.share, revoked_at: now, admin_revoked_at: now }
        await ossPutJson(cfg, `shared/shares/${code}.json`, snap)
      }
    }
  } else if (action === 'publish') {
    const code = String(entry.share_code || '')
    if (!isValidId(code)) return restError(400, '缺少分享码，无法上架')
    const snap = await readShareSnapshot(cfg, code)
    if (!snap || !snap.bank || String(snap.bank.bank_id || '') !== bankId) {
      return restError(404, '题库快照不存在')
    }
    if (snap.bank.deleted_at) return restError(400, '题库已删除，无法上架')
    if (snap.share?.deleted_at) return restError(400, '分享已删除，无法上架')
    if (snap.share?.expires_at != null && Number(snap.share.expires_at) < Date.now()) {
      return restError(400, '分享已过期，无法上架')
    }
    if (snap.share) {
      snap.share = { ...snap.share, revoked_at: null }
      delete snap.share.admin_revoked_at
      await ossPutJson(cfg, `shared/shares/${code}.json`, snap)
    }
    // 旧数据从快照恢复时可能没带标签，上架时补齐
    if (!Array.isArray(entry.tags) || entry.tags.length === 0) {
      entry.tags = collectTagsFromQuestions(snap.questions)
    }
    delete entry.hidden
    delete entry.unpublished_at
    entry.updated_at = new Date().toISOString()
  } else {
    return restError(400, '不支持的题库操作')
  }
  await ossPutJson(cfg, 'public/catalog.json', catalog)
  return json({ ok: true, action, hidden: !!entry.hidden })
}

/** 管理端详情：目录项下架后会标记 hidden，旧数据可能已删除，优先使用列表里记录的 share_code 读取快照。 */
async function handleAdminBankDetail(cfg, request, url, bankId) {
  if (request.method.toUpperCase() !== 'GET') return restError(405, 'method not allowed')
  if (!isValidId(bankId)) return restError(400, 'invalid bank_id')
  const fromQuery = String(url.searchParams.get('share_code') || '').trim().toUpperCase()
  let code = isValidId(fromQuery) ? fromQuery : ''
  if (!code) {
    const catalog = await readPublicCatalog(cfg)
    code = String(catalog.banks[bankId]?.share_code || '')
  }
  if (!isValidId(code)) return restError(404, '题库快照不存在')
  const snap = await readShareSnapshot(cfg, code)
  if (!snap || !snap.bank) return restError(404, '题库快照不存在')
  if (String(snap.bank.bank_id || '') !== bankId) return restError(404, '题库快照不存在')
  const all = Array.isArray(snap.questions) ? snap.questions.filter((q) => !q.deleted_at) : []
  return json({
    bank: snap.bank,
    // 管理员可以检查已撤销分享的快照，便于排查下架后的残留数据
    share_status: snap.share?.revoked_at || snap.share?.deleted_at ? 'revoked' : 'active',
    total: all.length,
    // 详情只做预览：截断长文本并去掉大体积图片，避免管理页被大题库拖垮
    questions: all.slice(0, 100).map((q) => ({
      question_id: q.question_id,
      type: q.type,
      stem: String(q.stem || '').slice(0, 300),
      options_json: q.options_json,
      answer_json: q.answer_json,
      analysis: q.analysis ? String(q.analysis).slice(0, 300) : null,
      has_images: !!(q.images_json || q.answer_images_json),
    })),
  })
}

async function handleAdminApi(cfg, request, url, path) {
  const auth = await requireAdmin(cfg, request)
  if (auth.error) return auth.error
  if (path === '/admin/api/users') return await handleAdminUsers(cfg, request, url)
  if (path === '/admin/api/users/reindex' && request.method.toUpperCase() === 'POST') {
    try {
      const body = await readJson(request)
      const result = await rebuildAdminIndexBatch(cfg, String(body?.start_after || ''))
      return result instanceof Response ? result : json(result)
    } catch (e) {
      return restError(500, String(e?.message || e))
    }
  }
  if (path === '/admin/api/users/index' && request.method.toUpperCase() === 'POST') {
    try {
      const body = await readJson(request)
      const email = String(body?.email || '').trim().toLowerCase()
      if (!email || !email.includes('@')) return restError(400, '缺少有效邮箱')
      const { value: row } = await ossGetJson(cfg, await acctKey(email))
      if (!row?.email) return restError(404, '用户不存在')
      const { value: indexRaw, etag } = await ossGetJson(cfg, ADMIN_INDEX_KEY)
      const index = indexRaw && Array.isArray(indexRaw.users) ? indexRaw : { users: [] }
      if (findAdminEntry(index, row.email)) return json({ ok: true, added: false })
      index.users.push({
        email: row.email,
        id: row.id,
        created_at: row.created_at || null,
        disabled: !!row.disabled,
      })
      const saved = await saveAdminIndex(cfg, index, etag)
      if (saved.conflict || saved.tooLarge) return restError(409, '用户索引更新冲突，请重试')
      return json({ ok: true, added: true })
    } catch (e) {
      return restError(500, String(e?.message || e))
    }
  }
  if (path === '/admin/api/banks') return await handleAdminBanks(cfg, request, url)
  if (path.startsWith('/admin/api/banks/')) {
    let bankId
    try {
      bankId = decodeURIComponent(path.slice('/admin/api/banks/'.length))
    } catch {
      return restError(400, 'invalid bank_id')
    }
    return await handleAdminBankDetail(cfg, request, url, bankId)
  }
  return restError(404, 'no route')
}

const ADMIN_PAGE_HTML = `<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>CampusLink 管理后台</title><style>
:root{color-scheme:light;--bg:#f5f6f8;--card:#fff;--text:#1f2430;--muted:#667085;--line:#e4e7ec;--accent:#2563eb;--danger:#dc2626;--ok:#16a34a}
*{box-sizing:border-box}html{-webkit-text-size-adjust:100%}body{margin:0;background:var(--bg);color:var(--text);font-family:"Microsoft YaHei UI","Microsoft YaHei","PingFang SC","Hiragino Sans GB","Noto Sans CJK SC","Segoe UI",system-ui,-apple-system,sans-serif;font-size:15px;line-height:1.6;-webkit-font-smoothing:antialiased}button,input,select,textarea{font-family:inherit;font-size:inherit}
header{background:#111827;color:#fff;padding:16px 24px;display:flex;justify-content:space-between;align-items:center}
main{max-width:1100px;margin:24px auto;padding:0 16px}section{background:var(--card);border:1px solid var(--line);border-radius:12px;padding:20px;margin-bottom:18px}
h1{font-size:20px;margin:0}h2{font-size:17px;margin:0 0 14px}button,input{font-family:inherit;font-size:inherit}button{background:var(--accent);color:#fff;border:0;border-radius:8px;padding:8px 14px;cursor:pointer}button.secondary{background:#eef2ff;color:#1d4ed8}button.danger{background:var(--danger);color:#fff}button.secondary:hover{background:#e0e7ff}button.danger:hover{background:#b91c1c}button:focus-visible{outline:2px solid #93c5fd;outline-offset:2px}
input{border:1px solid var(--line);border-radius:8px;padding:8px 10px;margin:4px}table{width:100%;border-collapse:collapse;margin-top:10px}td .row{display:flex;flex-wrap:nowrap;gap:6px;align-items:center}td .row button{padding:5px 10px;font-size:13px;white-space:nowrap;flex:0 0 auto}th,td{border-bottom:1px solid var(--line);padding:9px 8px;text-align:left;vertical-align:middle}th{color:var(--muted);font-size:12px}.muted{color:var(--muted)}.ok{color:var(--ok)}.danger:not(button){color:var(--danger)}.row{display:flex;gap:8px;flex-wrap:wrap;align-items:center}.error{color:var(--danger);margin-top:8px}.hidden{display:none}code{background:#f2f4f7;padding:2px 5px;border-radius:4px}</style></head><body>
<header><h1>CampusLink 管理后台</h1><div class="row"><span id="status" class="muted">未登录</span><button id="logout" class="secondary hidden">退出</button></div></header>
<main>
<section id="login"><h2>管理员登录</h2><div class="row"><input id="password" type="password" placeholder="管理员密码" autocomplete="current-password"><button id="loginBtn">登录</button></div><div id="loginError" class="error"></div><p class="muted">密码由部署时注入的哈希校验；浏览器只保存短期管理令牌。</p></section>
<div id="console" class="hidden">
<section><h2>用户管理</h2><div class="row"><input id="userQuery" placeholder="搜索邮箱或用户 ID"><button id="userSearch">搜索</button><button id="userRefresh" class="secondary">刷新</button><button id="userReindex" class="secondary">重建索引</button></div><div class="row"><input id="userEmail" placeholder="按邮箱补写单个用户" type="email"><button id="userAdd" class="secondary">补写用户</button></div><table><thead><tr><th>邮箱</th><th>用户 ID</th><th>注册时间</th><th>状态</th><th>操作</th></tr></thead><tbody id="users"></tbody></table><div id="userError" class="error"></div></section>
<section><h2>公共题库</h2><div class="row"><input id="bankQuery" placeholder="搜索题库名称 / 标签"><button id="bankSearch">搜索</button><button id="bankRefresh" class="secondary">刷新</button></div><table><thead><tr><th>题库</th><th>题数</th><th>标签</th><th>分享码</th><th>操作</th></tr></thead><tbody id="banks"></tbody></table><div id="bankError" class="error"></div></section>
<section id="detail" class="hidden"><div class="row" style="justify-content:space-between"><h2 id="detailTitle">题库详情</h2><button id="detailClose" class="secondary">关闭</button></div><div id="detailMeta" class="muted"></div><table><thead><tr><th>题号</th><th>题型</th><th>题干</th><th>答案</th><th>解析</th></tr></thead><tbody id="detailQuestions"></tbody></table><div id="detailError" class="error"></div></section>
</div></main><script>
const $=id=>document.getElementById(id);let token=sessionStorage.getItem('campuslink_admin_token')||'';
const apiBase=location.origin+'/admin/api';
async function api(path,options={}){const r=await fetch(apiBase+'/'+path,{...options,headers:{'content-type':'application/json','authorization':'Bearer '+token,...(options.headers||{})}});const t=await r.text();let d;try{d=t?JSON.parse(t):null}catch{d=t}if(!r.ok)throw new Error(d?.message||('HTTP '+r.status));return d}
function esc(s){return String(s??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]))}
function showConsole(){if(!token){$('console').classList.add('hidden');$('login').classList.remove('hidden');$('status').textContent='未登录';$('logout').classList.add('hidden');return}$('console').classList.remove('hidden');$('login').classList.add('hidden');$('status').textContent='已登录';$('logout').classList.remove('hidden')}
$('loginBtn').onclick=async()=>{$('loginError').textContent='';try{const r=await fetch(apiBase+'/login',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify({password:$('password').value})});const d=await r.json();if(!r.ok)throw new Error(d.message||'登录失败');token=d.token;sessionStorage.setItem('campuslink_admin_token',token);$('password').value='';showConsole();loadUsers();loadBanks()}catch(e){$('loginError').textContent=e.message}};
$('logout').onclick=()=>{token='';sessionStorage.removeItem('campuslink_admin_token');showConsole()};
async function reindexUsers(forceReload){let cursor='',added=0,rounds=0;try{do{const d=await api('users/reindex',{method:'POST',body:JSON.stringify({start_after:cursor})});added+=d.added||0;cursor=d.next_start_after||'';rounds++}while(cursor&&rounds<500)}catch(e){throw new Error('重建索引失败：'+e.message)}if(forceReload&&added)await loadUsers();return added}
async function loadUsers(){try{$('userError').textContent='';const q=encodeURIComponent($('userQuery').value.trim());const d=await api('users?q='+q);if(!q&&!d.users?.length){const added=await reindexUsers(false);if(added){await loadUsers();return}}$('users').innerHTML=d.users.map(u=>'<tr><td>'+esc(u.email)+'</td><td><code>'+esc(u.id)+'</code></td><td>'+esc(u.created_at||'-')+'</td><td>'+(u.disabled?'<span class="danger">已禁用</span>':'<span class="ok">正常</span>')+'</td><td><div class="row"><button class="'+(u.disabled?'secondary':'danger')+'" data-action="user" data-email="'+esc(u.email)+'" data-value="'+(u.disabled?'enable':'disable')+'">'+(u.disabled?'启用':'禁用')+'</button><button class="danger" data-action="user" data-email="'+esc(u.email)+'" data-value="delete">删除</button></div></td></tr>').join('')||'<tr><td colspan="5" class="muted">暂无用户</td></tr>'}catch(e){$('userError').textContent=e.message}}
async function loadBanks(){try{$('bankError').textContent='';const q=encodeURIComponent($('bankQuery').value.trim());const d=await api('banks?q='+q);$('banks').innerHTML=d.banks.map(b=>'<tr><td>'+esc(b.name)+(b.hidden?' <span class="danger">[已下架]</span>':'')+'<div class="muted"><code>'+esc(b.bank_id)+'</code></div></td><td>'+esc(b.question_count)+'</td><td>'+esc((b.tags||[]).join('、'))+'</td><td><code>'+esc(b.share_code||'-')+'</code></td><td><div class="row"><button class="secondary" data-action="bank" data-id="'+esc(b.bank_id)+'" data-share="'+esc(b.share_code||'')+'" data-value="detail">详情</button>'+(b.hidden?'<button data-action="bank" data-id="'+esc(b.bank_id)+'" data-share="'+esc(b.share_code||'')+'" data-value="publish">上架</button>':'<button class="secondary" data-action="bank" data-id="'+esc(b.bank_id)+'" data-value="'+((b.tags||[]).includes('推荐')?'unfeature':'feature')+'">'+((b.tags||[]).includes('推荐')?'取消推荐':'推荐')+'</button><button class="danger" data-action="bank" data-id="'+esc(b.bank_id)+'" data-value="unpublish">下架</button>')+'</div></td></tr>').join('')||'<tr><td colspan="5" class="muted">暂无公共题库</td></tr>'}catch(e){$('bankError').textContent=e.message}}
async function loadDetail(id,share){try{$('detailError').textContent='';$('detail').classList.remove('hidden');$('detailTitle').textContent='题库详情';$('detailQuestions').innerHTML='<tr><td colspan="5" class="muted">加载中…</td></tr>';const d=await api('banks/'+encodeURIComponent(id)+(share?'?share_code='+encodeURIComponent(share):''));$('detailMeta').textContent='题库 ID: '+id+' · 共 '+d.total+' 题 · 预览前 '+d.questions.length+' 题'+(d.questions.some(q=>q.has_images)?' · 部分题目含图片':'');$('detailQuestions').innerHTML=d.questions.map(q=>'<tr><td><code>'+esc(q.question_id)+'</code></td><td>'+esc(q.type)+'</td><td>'+esc(q.stem)+(q.has_images?' <span class="muted">[图]</span>':'')+'</td><td>'+esc(String(q.answer_json||'').slice(0,160))+'</td><td>'+esc(q.analysis||'-')+'</td></tr>').join('')||'<tr><td colspan="5" class="muted">暂无题目</td></tr>'}catch(e){$('detailQuestions').innerHTML='';$('detailError').textContent=e.message}}
document.addEventListener('click',async e=>{const btn=e.target.closest('button[data-action]');if(!btn)return;const action=btn.dataset.action;if(action==='user'){const email=btn.dataset.email,value=btn.dataset.value;if(value==='delete'){if(!confirm('确定删除账号 '+email+'？\\n\\n该账号会立即失效并从列表移除，用户数据文件保留。'))return}else if(!confirm((value==='disable'?'确定禁用':'确定启用')+' '+email+'？'))return;try{await api('users',{method:'POST',body:JSON.stringify({email,action:value})});await loadUsers()}catch(err){$('userError').textContent=err.message}}else if(action==='bank'){const id=btn.dataset.id,value=btn.dataset.value;if(value==='detail'){await loadDetail(id,btn.dataset.share);return}const label=value==='unpublish'?'下架':value==='publish'?'上架':value==='feature'?'推荐':'取消推荐';if(!confirm('确定'+label+'该题库？'+(value==='unpublish'?'\\n\\n下架后用户端不再显示，可在本页重新上架。':'')))return;try{await api('banks',{method:'POST',body:JSON.stringify({bank_id:id,share_code:btn.dataset.share||undefined,action:value})});await loadBanks()}catch(err){$('bankError').textContent=err.message}}});
$('detailClose').onclick=()=>$('detail').classList.add('hidden');
$('userSearch').onclick=loadUsers;$('userRefresh').onclick=loadUsers;
$('userReindex').onclick=async()=>{try{const added=await reindexUsers(true);$('userError').textContent=added?'已重建 '+added+' 个用户':''}catch(e){$('userError').textContent=e.message}};
$('userAdd').onclick=async()=>{try{const email=$('userEmail').value.trim();if(!email)throw new Error('请输入邮箱');const d=await api('users/index',{method:'POST',body:JSON.stringify({email})});$('userEmail').value='';$('userError').textContent=d.added?'已补写用户':'该用户已在索引中';await loadUsers()}catch(e){$('userError').textContent=e.message}};
$('bankSearch').onclick=loadBanks;$('bankRefresh').onclick=loadBanks;
showConsole();if(token){loadUsers();loadBanks()}
</script></body></html>`

async function handleAdminPage() {
  return new Response(ADMIN_PAGE_HTML, {
    status: 200,
    headers: {
      'content-type': 'text/html; charset=utf-8',
      'cache-control': 'no-store',
      'x-content-type-options': 'nosniff',
      ...corsHeaders(),
    },
  })
}

// ======================================================================
// HTTP 辅助
// ======================================================================

/**
 * 允许的来源。
 *
 * 用模块级变量而不是把 cfg 传进 `json()`：来源是**部署级常量**，一次部署里
 * 所有请求都一样，为它改 30 处调用点不值得。默认 `*` 是因为真实客户端只有
 * Android App 和 curl（App 的 WebView 不依赖 ACAO），而本地调试需要放行；
 * 生产可以注入 `CORS_ALLOW_ORIGIN` 收窄到自己的站点。
 */
let ALLOW_ORIGIN = '*'

function corsHeaders() {
  return {
    'access-control-allow-origin': ALLOW_ORIGIN,
    // x-anon-key 给游客模式用；expose 让前端能读到 AI 代理的排障响应头
    'access-control-allow-headers': 'apikey, authorization, content-type, prefer, x-anon-key',
    'access-control-allow-methods': 'GET, POST, OPTIONS',
    'access-control-expose-headers': 'x-proxy-debug-upstream-status, x-proxy-debug-auth-mode',
  }
}

const JSON_HEADERS = {
  'content-type': 'application/json; charset=utf-8',
}

function json(body, status = 200, extraHeaders) {
  // extraHeaders 给 AI 代理挂排障头用（x-proxy-debug-*），其余路径不传，行为不变
  const headers = { ...JSON_HEADERS, ...corsHeaders(), ...extraHeaders }
  return new Response(JSON.stringify(body), { status, headers })
}

function authError(status, message, errorCode) {
  return json({ code: status, error_code: errorCode, msg: message }, status)
}

function restError(status, message) {
  return json({ message, code: String(status) }, status)
}

function bearer(request) {
  const m = (request.headers.get('authorization') || '').match(/^Bearer\s+(.+)$/i)
  return m ? m[1].trim() : null
}

function apiKeyOf(request) {
  return request.headers.get('apikey') || ''
}

async function readJson(request) {
  try {
    const declared = Number(request.headers.get('content-length') || 0)
    if (declared > BODY_MAX_BYTES) return null
    const text = await request.text()
    if (text.length > BODY_MAX_BYTES) return null
    return text ? JSON.parse(text) : null
  } catch {
    return null
  }
}

// ======================================================================
// 认证
// ======================================================================

async function issueSession(cfg, user) {
  const now = Math.floor(Date.now() / 1000)
  const accessToken = await signJwt(
    {
      sub: user.id,
      email: user.email,
      role: 'authenticated',
      aud: 'authenticated',
      iat: now,
      exp: now + ACCESS_TTL,
    },
    cfg.authSecret,
  )

  // 刷新令牌自签，携带令牌版本 tv：登出时把账号 tv 加一即可全部作废
  const payloadB64 = b64urlEncodeText(
    JSON.stringify({ uid: user.id, email: user.email, tv: user.tv || 0, exp: now + REFRESH_TTL }),
  )
  const sig = b64url(await hmac(enc.encode(cfg.authSecret), enc.encode(payloadB64)))

  return {
    access_token: accessToken,
    refresh_token: `${payloadB64}.${sig}`,
    token_type: 'bearer',
    expires_in: ACCESS_TTL,
    user: { id: user.id, email: user.email },
  }
}

async function verifyRefreshToken(cfg, token) {
  const parts = String(token || '').split('.')
  if (parts.length !== 2) return null
  const [payloadB64, sig] = parts
  const expected = b64url(await hmac(enc.encode(cfg.authSecret), enc.encode(payloadB64)))
  // 同 verifyJwt：refresh token 也是可伪造目标，比较必须恒定时间
  if (!safeEqual(expected, sig)) return null
  try {
    const payload = JSON.parse(b64urlDecodeText(payloadB64))
    if (!payload || !payload.uid) return null
    if (payload.exp * 1000 < Date.now()) return null
    return payload
  } catch {
    return null
  }
}

async function handleSignup(cfg, request) {
  const body = await readJson(request)
  const email = String(body?.email || '').trim().toLowerCase()
  const password = String(body?.password || '')
  if (!email || !email.includes('@')) return authError(400, 'email_address_invalid', 'validation_failed')
  if (email.length > 190) return authError(400, 'email_address_invalid', 'validation_failed')
  if (password.length < 6) {
    return authError(400, 'Password should be at least 6 characters', 'weak_password')
  }
  // 上限 128：避免有人用超长密码把 PBKDF2 的 CPU 时间放大
  if (password.length > 128) {
    return authError(400, 'Password should be at most 128 characters', 'weak_password')
  }

  const { value: existing } = await ossGetJson(cfg, await acctKey(email))
  if (existing) {
    if (existing.disabled) return authError(403, '账号已被管理员禁用', 'account_disabled')
    const hash = await pbkdf2(password, existing.salt, existing.iter || PBKDF2_ITER)
    if (safeEqual(hash, existing.hash)) return json(await issueSession(cfg, existing))
    return authError(422, 'User already registered', 'user_already_exists')
  }

  const salt = randomHex(16)
  const user = {
    id: await uidForEmail(email),
    email,
    salt,
    hash: await pbkdf2(password, salt, PBKDF2_ITER),
    iter: PBKDF2_ITER,
    tv: 0,
    created_at: new Date().toISOString(),
  }
  await ossPutJson(cfg, await acctKey(email), user)
  await runCatchingSafe(() => ensureAdminUserIndex(cfg, user))
  return json(await issueSession(cfg, user))
}

async function handleToken(cfg, request, url) {
  const grantType = url.searchParams.get('grant_type') || ''
  const body = await readJson(request)

  if (grantType === 'password') {
    const email = String(body?.email || '').trim().toLowerCase()
    const password = String(body?.password || '')
    const { value: user } = await ossGetJson(cfg, await acctKey(email))
    if (!user) return authError(400, 'Invalid login credentials', 'invalid_grant')
    if (user.disabled) return authError(403, '账号已被管理员禁用', 'account_disabled')
    const hash = await pbkdf2(password, user.salt, user.iter || PBKDF2_ITER)
    if (!safeEqual(hash, user.hash)) {
      return authError(400, 'Invalid login credentials', 'invalid_grant')
    }
    await runCatchingSafe(() => ensureAdminUserIndex(cfg, user))
    return json(await issueSession(cfg, user))
  }

  if (grantType === 'refresh_token') {
    const payload = await verifyRefreshToken(cfg, body?.refresh_token)
    if (!payload || !payload.email) return authError(400, 'Invalid Refresh Token', 'invalid_grant')
    const { value: user } = await ossGetJson(cfg, await acctKey(payload.email))
    if (!user) return authError(400, 'Invalid Refresh Token: user gone', 'invalid_grant')
    if (user.disabled) return authError(403, '账号已被管理员禁用', 'account_disabled')
    if ((payload.tv || 0) !== (user.tv || 0)) {
      return authError(400, 'Invalid Refresh Token: revoked', 'invalid_grant')
    }
    await runCatchingSafe(() => ensureAdminUserIndex(cfg, user))
    return json(await issueSession(cfg, user))
  }

  return authError(400, `unsupported grant_type: ${grantType}`, 'unsupported_grant_type')
}

async function handleCurrentUser(cfg, request) {
  const auth = await authUser(cfg, request)
  if (auth.error) return authError(401, 'invalid claim: user gone or token revoked', 'invalid_token')
  return json({ id: auth.payload.sub, email: auth.payload.email })
}

async function handleLogout(cfg, request) {
  const payload = await verifyJwt(bearer(request) || '', cfg.authSecret)
  if (payload?.email) {
    const key = await acctKey(payload.email)
    const { value: user } = await ossGetJson(cfg, key)
    if (user) await ossPutJson(cfg, key, { ...user, tv: (user.tv || 0) + 1 })
  }
  return new Response(null, { status: 204, headers: JSON_HEADERS })
}

// ======================================================================
// PostgREST 子集
// ======================================================================

function parseOrder(url) {
  const raw = url.searchParams.get('order')
  if (!raw) return null
  const [column, dir] = raw.split('.')
  return { column, desc: (dir || 'asc').toLowerCase() === 'desc' }
}

function parseTimeFilter(url) {
  const since = url.searchParams.get('updated_at')
  if (since && since.startsWith('gt.')) {
    const cut = since.slice(3)
    return (row) => String(row.updated_at || '') > cut
  }
  const or = url.searchParams.get('or')
  if (or) {
    const cuts = []
    for (const part of or.replace(/^\(/, '').replace(/\)$/, '').split(',')) {
      const m = part.match(/^(updated_at|deleted_at)\.gt\.(.+)$/)
      if (m) cuts.push({ field: m[1], cut: m[2] })
    }
    if (cuts.length) return (row) => cuts.some(({ field, cut }) => String(row[field] || '') > cut)
  }
  return null
}

/**
 * 校验请求身份：**验签 + 账号仍然存在**。
 *
 * 只验签是不够的：JWT 在有效期内一直有效，账号被删掉之后旧令牌照样能
 * 通过签名校验。结果就是"账号已经删了，手机上还是登录态，点同步还能同步"——
 * 数据全写进一个已经不存在的用户目录，用户以为一切正常。
 *
 * 返回 `{ payload, user }` 或 `{ error: Response }`。
 */
async function authUser(cfg, request) {
  const payload = await verifyJwt(bearer(request) || '', cfg.authSecret)
  if (!payload) return { error: restError(401, 'JWT expired or invalid') }
  if (!payload.email) return { error: restError(401, 'JWT missing email') }
  const { value: user } = await ossGetJson(cfg, await acctKey(payload.email))
  if (!user) return { error: restError(401, 'user_gone: account no longer exists') }
  if (user.disabled) return { error: restError(403, 'account_disabled: account disabled by admin') }
  if ((payload.tv || 0) !== (user.tv || 0)) {
    return { error: restError(401, 'token_revoked: please sign in again') }
  }
  return { payload, user }
}

async function handleRestGet(cfg, request, url, table) {
  if (!TABLES[table]) return restError(404, `table not found: ${table}`)
  const auth = await authUser(cfg, request)
  if (auth.error) return auth.error
  const payload = auth.payload

  const { rows: map, profile } = await loadTable(cfg, payload.sub, table)
  let rows = TABLES[table].singleRow
    ? profile
      ? [profile]
      : []
    : Object.values(map)

  // 等值过滤（如 ?share_code=eq.XXXX）—— 客户端按分享码精确查分享记录用
  const eq = parseEqFilter(url)
  if (eq) rows = rows.filter(eq)

  // 跨用户分享/公共题库读取走专用接口（/public/v1/share/{code}、/public/v1/banks/{id}），
  // 这里只返回当前用户自己的行，不再混入共享快照。

  const filter = parseTimeFilter(url)
  if (filter) rows = rows.filter(filter)

  const order = parseOrder(url)
  if (order) {
    const { column, desc } = order
    rows.sort((a, b) => {
      const x = String(a[column] || '')
      const y = String(b[column] || '')
      return desc ? (x < y ? 1 : x > y ? -1 : 0) : x < y ? -1 : x > y ? 1 : 0
    })
  }
  return json(rows)
}

// ---- 共享题库快照（按分享码存储，归属校验） ----
// shared/shares/{share_code}.json = { share, bank, questions }
// public/catalog.json = { banks: { [bank_id]: { bank_id, uid, share_code, name, description, question_count, tags, updated_at } } }
// 归属：shared/shares/{code}.json 的 bank.user_id 是作者；他人不能覆盖/撤销同一分享码。
// 公共题库详情通过目录项里的 share_code 读取对应快照。
// 写入由客户端在分享/发布后调用 POST /public/v1/share 完成（≤4 个子请求）。

const ID_PATTERN = /^[A-Za-z0-9_\-]{1,64}$/

function isValidId(v) {
  return typeof v === 'string' && ID_PATTERN.test(v)
}

async function readShareSnapshot(cfg, code) {
  const { value } = await ossGetJson(cfg, `shared/shares/${code}.json`)
  return value && typeof value === 'object' ? value : null
}

// ---- 公共题库目录（/public/v1/*） ----
async function readPublicCatalog(cfg) {
  const { value } = await ossGetJson(cfg, 'public/catalog.json')
  if (!value || typeof value !== 'object') return { banks: {} }
  if (Array.isArray(value.banks)) {
    const map = {}
    for (const b of value.banks) if (b && b.bank_id) map[String(b.bank_id)] = b
    return { banks: map }
  }
  if (!value.banks || typeof value.banks !== 'object') return { banks: {} }
  return { banks: value.banks }
}

async function handlePublicList(cfg, url) {
  const catalog = await readPublicCatalog(cfg)
  const q = String(url.searchParams.get('q') || '').trim().toLowerCase()
  let banks = Object.values(catalog.banks).filter((b) => b && !b.hidden)
  if (q) {
    banks = banks.filter((b) => {
      const hay = [b.name, b.description, ...(Array.isArray(b.tags) ? b.tags : [])]
        .map((x) => String(x || '').toLowerCase())
        .join(' ')
      return hay.includes(q)
    })
  }
  banks.sort((a, b) => String(b.updated_at || '').localeCompare(String(a.updated_at || '')))
  // 不向匿名调用方暴露分享码
  return json({ banks: banks.map(({ share_code, ...rest }) => rest) })
}

async function handlePublicBank(cfg, bankId) {
  if (!isValidId(bankId)) return restError(400, 'invalid bank_id')
  const catalog = await readPublicCatalog(cfg)
  const entry = catalog.banks[bankId]
  if (!entry || entry.hidden || !entry.share_code) return restError(404, 'public bank not found')
  const snap = await readShareSnapshot(cfg, String(entry.share_code))
  if (!snap || !snap.bank) return restError(404, 'public bank not found')
  const revoked = snap.share && (snap.share.revoked_at || snap.share.deleted_at)
  if (revoked) return restError(404, 'public bank not available')
  const now = Date.now()
  const expired = snap.share && snap.share.expires_at != null && Number(snap.share.expires_at) < now
  if (expired) return restError(404, 'public bank expired')
  return json({
    bank: snap.bank,
    questions: (snap.questions || []).filter((q) => !q.deleted_at),
  })
}

/** 按分享码读取共享快照（导入副本用；只需 apikey，分享码本身即凭证） */
async function handlePublicShareGet(cfg, code) {
  if (!isValidId(code)) return restError(400, 'invalid share_code')
  const snap = await readShareSnapshot(cfg, code)
  if (!snap || !snap.share || !snap.bank) return restError(404, 'share not found')
  if (snap.share.revoked_at || snap.share.deleted_at) return restError(404, 'share revoked')
  const now = Date.now()
  if (snap.share.expires_at != null && Number(snap.share.expires_at) < now) {
    return restError(404, 'share expired')
  }
  return json({
    share: snap.share,
    bank: snap.bank,
    questions: (snap.questions || []).filter((q) => !q.deleted_at),
  })
}

/**
 * 写入/撤销共享快照（登录用户）：POST /public/v1/share
 * body: { bank_id, name, description, share_id, share_code, visibility, expires_at, revoked }
 * 子请求预算：authUser(1) + GET 已有快照(1) + GET 题目(1) + PUT 快照(1) = 4；
 * 撤销：authUser(1) + GET 快照(1) + PUT 快照(1) = 3。
 */
async function handlePublicShare(cfg, request) {
  const auth = await authUser(cfg, request)
  if (auth.error) return auth.error
  const uid = auth.payload.sub
  const body = await readJson(request)
  if (!body || !body.bank_id || !body.share_code) return restError(400, 'missing bank_id or share_code')
  const bankId = String(body.bank_id)
  const code = String(body.share_code).toUpperCase()
  if (!isValidId(bankId) || !isValidId(code)) return restError(400, 'invalid bank_id or share_code')
  const revoked = body.revoked === true
  const now = new Date().toISOString()

  const existing = await readShareSnapshot(cfg, code)
  if (existing && existing.bank && existing.bank.user_id && String(existing.bank.user_id) !== uid) {
    return restError(403, 'share belongs to another user')
  }
  if (existing && existing.bank && existing.bank.bank_id && String(existing.bank.bank_id) !== bankId) {
    return restError(409, 'share code already used by another bank')
  }

  if (revoked) {
    if (existing && existing.share) {
      existing.share = { ...existing.share, revoked_at: now }
      await ossPutJson(cfg, `shared/shares/${code}.json`, existing)
    }
    return json({ ok: true, revoked: true })
  }
  // 管理员下架的快照只能由管理员重新上架，作者重新分享也不能绕过
  if (existing && existing.share && existing.share.admin_revoked_at) {
    return restError(403, 'share revoked by admin')
  }

  const { rows: questions } = await loadTable(cfg, uid, 'quiz_questions')
  const qs = Object.values(questions).filter((q) => String(q.bank_id) === bankId && !q.deleted_at)
  const bank = {
    user_id: uid,
    bank_id: bankId,
    name: String(body.name || '未命名题库'),
    description: body.description || null,
    visibility: String(body.visibility || 'PUBLIC'),
    source_share_id: null,
    source_author_id: null,
    deleted_at: null,
    updated_at: now,
  }
  const share = {
    user_id: uid,
    share_id: String(body.share_id || ''),
    bank_id: bankId,
    share_code: code,
    visibility: String(body.visibility || 'PUBLIC'),
    expires_at: body.expires_at != null ? Number(body.expires_at) : null,
    revoked_at: null,
    created_at: Date.now(),
    deleted_at: null,
  }
  await ossPutJson(cfg, `shared/shares/${code}.json`, { share, bank, questions: qs })
  return json({ ok: true, question_count: qs.length })
}

/**
 * 发布/下架公共题库目录项（登录用户）：POST /public/v1/publish
 * body: { bank_id, name, description, visibility, question_count, tags, share_code, revoke }
 * 归属校验：目录项已存在且 uid 不是调用者 → 403。
 * 子请求预算：authUser(1) + GET 目录(1) + PUT 目录(1) = 3。
 */
async function handlePublicPublish(cfg, request) {
  const auth = await authUser(cfg, request)
  if (auth.error) return auth.error
  const uid = auth.payload.sub
  const body = await readJson(request)
  if (!body || !body.bank_id) return restError(400, 'missing bank_id')
  const bankId = String(body.bank_id)
  if (!isValidId(bankId)) return restError(400, 'invalid bank_id')
  const revoke = body.revoke === true || body.visibility !== 'PUBLIC'
  const catalog = await readPublicCatalog(cfg)
  const existing = catalog.banks[bankId]
  if (existing && String(existing.uid || '') !== uid) {
    return restError(403, 'catalog entry belongs to another user')
  }
  if (revoke) {
    // 已被管理员隐藏的题库保持隐藏，作者不能借撤销请求把目录项删掉
    if (existing && !existing.hidden) delete catalog.banks[bankId]
  } else {
    // 管理员下架后，作者重新分享/换分享码也不能自行重新上架
    if (existing && existing.hidden) return restError(403, 'bank hidden by admin')
    const shareCode = body.share_code ? String(body.share_code).toUpperCase() : ''
    if (!isValidId(shareCode)) return restError(400, 'missing or invalid share_code')
    // 目录项会删除，但分享快照仍在；管理员下架后不能靠旧码重新发布
    const snap = await readShareSnapshot(cfg, shareCode)
    if (!snap || !snap.bank || String(snap.bank.bank_id || '') !== bankId) {
      return restError(400, 'share_code does not belong to bank')
    }
    if (String(snap.bank.user_id || '') !== uid) return restError(403, 'share belongs to another user')
    if (snap.share?.revoked_at || snap.share?.admin_revoked_at || snap.share?.deleted_at) {
      return restError(403, 'share revoked')
    }
    if (snap.share?.expires_at != null && Number(snap.share.expires_at) < Date.now()) {
      return restError(403, 'share expired')
    }
    catalog.banks[bankId] = {
      bank_id: bankId,
      uid,
      share_code: shareCode,
      name: String(body.name || '未命名题库'),
      description: body.description || '',
      question_count: Number(body.question_count) || 0,
      tags: Array.isArray(body.tags) ? body.tags.slice(0, 8) : [],
      updated_at: new Date().toISOString(),
    }
  }
  await ossPutJson(cfg, 'public/catalog.json', catalog)
  return json({ ok: true, published: !revoke })
}

function parseEqFilter(url) {
  const filters = []
  for (const [key, value] of url.searchParams.entries()) {
    if (['select', 'order', 'or', 'on_conflict'].includes(key)) continue
    if (value.startsWith('eq.')) filters.push({ field: key, val: value.slice(3) })
    if (value === 'is.null') filters.push({ field: key, isNull: true })
  }
  if (!filters.length) return null
  return (row) =>
    filters.every(({ field, val, isNull }) =>
      isNull ? row[field] === null || row[field] === undefined : String(row[field] ?? '') === val,
    )
}

async function handleRestPost(cfg, request, table) {
  const tcfg = TABLES[table]
  if (!tcfg) return restError(404, `table not found: ${table}`)
  const auth = await authUser(cfg, request)
  if (auth.error) return auth.error
  const payload = auth.payload

  const body = await readJson(request)
  if (!body) return restError(400, 'invalid JSON body')
  const incoming = Array.isArray(body) ? body : [body]
  if (incoming.length === 0) return json([])

  const uid = payload.sub
  const now = new Date().toISOString()
  const { rows: map, profile } = await loadTable(cfg, uid, table)
  const saved = []
  let nextProfile = profile

  for (const raw of incoming) {
    if (!raw || typeof raw !== 'object') continue
    const row = { ...raw, user_id: uid }
    if (!row.updated_at) row.updated_at = now
    if (tcfg.singleRow) {
      nextProfile = row
    } else {
      if (!row[tcfg.idField]) continue
      map[String(row[tcfg.idField])] = row
    }
    saved.push(row)
  }
  if (!saved.length) return json([])

  try {
    // 注意：OSS 的 PutObject 不支持 If-Match（返回 NotImplemented），
    // 所以这里就是"读-改-写"。强一致保证读到的是最新版本，
    // 只有同一用户在同一张表上同时写入才会互相覆盖，概率极低。
    await ossPutJson(cfg, dataKey(uid, table), tcfg.singleRow ? nextProfile : map)
  } catch (e) {
    if (e.code === 'TOO_LARGE') return restError(413, '单表数据超过上限')
    throw e
  }

  // 分享快照由客户端在分享后调用 POST /public/v1/share 写入（见 handlePublicShare）。
  // 不在写路径里顺带同步，避免超过边缘函数 4 个子请求上限。

  // App 的 batchUpload 靠响应里的 entry_id/term_id/... 标记已同步
  return json(saved, 201)
}

// ======================================================================
// AI 对话代理（/ai/v1/*）
//
// 为什么代理而不是让 App 直连大模型：
//   1. API Key 只能待在服务端 —— 打进 APK 就等于公开；
//   2. 游客（未登录）也要能用，但游客没有账号可挂，必须由服务端记账限流。
//
// ## 最大的未知：出站 Authorization 头到底还在不在
//
// 同一个运行时里，OSS 预签名请求实测被剥掉了 Authorization（报
// "Authorization header value is empty"），所以 OSS 走 query 签名。
// 但那次实测的请求是**预签名 URL + 无自定义头**，与"主动带一个
// Authorization 头去打第三方 API"未必同一条代码路径 —— 这一点没在
// 线上验证过（本地 fetch 桩当然也不会剥头，测不出来）。
//
// 所以上游鉴权做成"双保险 + 显式开关"：
//   - 默认先把 key 放 Authorization 头；
//   - 上游返回 401/403 时，自动用 ?api_key= 重试一次（部分网关认这个）；
//   - 配了 AI_AUTH_MODE=query/header 就按配置只走一条路（省一次子请求，
//     也避开"重试把 401 变成两次计费"）。
// 鉴权方式由 AI_AUTH_MODE 显式配置；不再保留在线探针端点。
// ======================================================================

// 单次请求的输入上限：课程表场景的对话上下文远小于此，32KB 足够，
// 同时把"有人用超长 prompt 烧 token"的成本按住。
const AI_INPUT_MAX_BYTES = 32 * 1024
// 原始报文上限留足余量：中文按 UTF-8 是 3 字节/字，JSON 转义后还可能再翻倍。
const AI_RAW_MAX_BYTES = 192 * 1024
const AI_DEFAULT_MAX_TOKENS = 800
const AI_MAX_OUTPUT_TOKENS = 4096
const AI_DEFAULT_DAILY_QUOTA = 50
const AI_DEFAULT_GLOBAL_DAILY_TOKENS = 2000000
const AI_UPSTREAM_TIMEOUT_MS = 60000

// 配额在隔离环境内短缓存：命中时一次请求只花 1 个子请求（上游 AI），
// 冷启动时才多花一两次读。写回同样有配额（见 AI_MAX_SUBREQUESTS），
// 超预算的那一封先记内存、等下一个便宜请求再落盘，保证最坏情况仍 ≤4 个子请求。
// 注意：缓存只是为了省子请求，**不是**安全边界 —— 真正拦截靠每个节点读到的 OSS 值。
const AI_QUOTA_MEMO = new Map() // key -> { value, at }
const AI_QUOTA_MEMO_TTL_MS = 60 * 1000
const AI_GLOBAL_MEMO_TTL_MS = 5 * 60 * 1000
// 已探明的上游鉴权方式，按 baseUrl 记：auto 模式下先试它，
// 避免每个请求都先撞一次 401（那等于每次打两次上游、多花一个子请求）。
// 用 Map 而不是单变量：换网关/灰度时各自独立，测试里也能一址一态。
const AI_AUTH_OK = new Map() // baseUrl -> 'header' | 'query'

function aiModeOf(ai) {
  return ai.authMode || AI_AUTH_OK.get(ai.baseUrl) || ''
}

function aiCfg(cfg) {
  return {
    baseUrl: String(cfg.aiBaseUrl || '').replace(/\/+$/, ''),
    apiKey: String(cfg.aiApiKey || ''),
    model: String(cfg.aiModel || 'gpt-4o-mini'),
    authMode: String(cfg.aiAuthMode || '').toLowerCase(), // '', 'header', 'query'
    dailyQuota: Number(cfg.aiDailyQuota) > 0 ? Number(cfg.aiDailyQuota) : AI_DEFAULT_DAILY_QUOTA,
    globalDailyTokens:
      Number(cfg.aiGlobalDailyTokens) > 0
        ? Number(cfg.aiGlobalDailyTokens)
        : AI_DEFAULT_GLOBAL_DAILY_TOKENS,
  }
}

/** 北京时间的日期串（yyyy-MM-dd）。配额按"用户眼里的今天"重置才符合直觉。 */
function aiDayKey(now = Date.now()) {
  const d = new Date(now + 8 * 3600 * 1000)
  return d.toISOString().slice(0, 10)
}

/** 下一个北京零点对应的 ISO 时间，用于 429 的 resetAt */
function aiResetAt(now = Date.now()) {
  const local = new Date(now + 8 * 3600 * 1000)
  const next = Date.UTC(local.getUTCFullYear(), local.getUTCMonth(), local.getUTCDate() + 1)
  return new Date(next - 8 * 3600 * 1000).toISOString()
}

async function aiIdentity(cfg, request, allowApikey = false) {
  // 已登录：JWT 验签即可，不查账号 —— 查一次账号要多一个子请求，
  // 而 AI 代理的子请求预算很紧，省不起。代价是登出后 access token 仍能用
  // 到过期（7 天），这与现有"access token 不可撤销"的限制一致。
  const token = bearer(request) || ''
  if (token) {
    const payload = await verifyJwt(token, cfg.authSecret)
    if (payload?.sub) {
      return { kind: 'user', uid: String(payload.sub), label: `user:${payload.sub}` }
    }
  }
  // 游客：App 内置的 anon key（公开的，防的是"随手刷"而非有备而来的攻击），
  // 身份按 IP 哈希 —— 不存明文 IP，符合最小化收集。
  // 入口层已经对非 /ai 路径用 apikey 拦过一道；这里再认一次 x-anon-key，
  // 是因为 App 的游客模式拿不到 JWT，只能带这个头来证明"我是 App 用户"。
  const anon = request.headers.get('x-anon-key') || (allowApikey ? apiKeyOf(request) : '')
  if (cfg.anonKey && anon && safeEqual(anon, cfg.anonKey)) {
    const clientIp =
      request.headers.get('cf-connecting-ip') || request.headers.get('x-forwarded-for') || 'unknown'
    const hash = await sha256Hex(`ip:${clientIp.split(',')[0].trim()}`)
    return { kind: 'guest', uid: hash.slice(0, 32), label: `guest:${hash.slice(0, 12)}` }
  }
  return null
}

function aiLimitFor(cfg, identity) {
  // 游客额度是登录用户的 1/5，且不低于 3：游客无成本注册，额度必须更紧
  if (identity.kind === 'guest') return Math.max(3, Math.floor(cfg.dailyQuota / 5))
  return cfg.dailyQuota
}

/**
 * 配额对象的 key。
 *
 * 必须带 identity —— 早先写成 `quota/{scope}/{day}.json`，全站所有用户
 * 会共用同一个计数文件，一个人刷完 50 次别人就全不能用了。
 * 租户哈希只取十六进制前 32 位：够区分，也不会让 key 长到影响 OSS 签名。
 */
function aiQuotaKey(scope, uid, day) {
  return `quota/${scope}/${uid}/${day}.json`
}

/**
 * 读配额。返回 { count, tokens, cached } —— cached 表示这次没花子请求，
 * 上层据此决定"还能不能再写一次全局计数"，保证最坏情况仍 ≤4 个子请求。
 */
async function aiReadQuota(cfg, key, ttl = AI_QUOTA_MEMO_TTL_MS) {
  const memo = AI_QUOTA_MEMO.get(key)
  if (memo && Date.now() - memo.at < ttl) return { ...memo.value, cached: true }
  try {
    const { value } = await ossGetJson(cfg, key)
    const v = value && typeof value === 'object' ? value : {}
    const out = { count: Number(v.count) || 0, tokens: Number(v.tokens) || 0 }
    AI_QUOTA_MEMO.set(key, { value: out, at: Date.now() })
    return { ...out, cached: false }
  } catch {
    // 读不到配额时按 0 处理：宁可放行一次也不能让 OSS 抖动变成"全员不能用"。
    // 代价是被刷时最多多花一次调用，比整站挂掉小得多。
    return { count: 0, tokens: 0, cached: false }
  }
}

/** 写配额：先写内存再写 OSS，OSS 失败不影响本次回答（内存里已扣账） */
async function aiWriteQuota(cfg, key, value) {
  const clean = { count: Number(value.count) || 0, tokens: Number(value.tokens) || 0 }
  AI_QUOTA_MEMO.set(key, { value: clean, at: Date.now() })
  try {
    await ossPutJson(cfg, key, { ...clean, updatedAt: new Date().toISOString() })
  } catch {
    // 写失败不回滚回答：用户已经拿到内容了，顶多这次额度没落盘，
    // 同一节点后续请求仍会被内存计数拦住。
  }
}

const AI_ROLES = new Set(['system', 'user', 'assistant'])

function aiValidateBody(body) {
  if (!body || typeof body !== 'object') return { error: 'body must be a JSON object' }
  const messages = body.messages
  if (!Array.isArray(messages) || messages.length === 0) {
    return { error: 'messages must be a non-empty array' }
  }
  if (messages.length > 64) return { error: 'too many messages (max 64)' }
  // 按 UTF-8 字节数算上限（不是字符数）：中文一个字 3 字节，
  // 按字符算的话 32KB 字符串实际是 96KB 报文，token 也贵三倍。
  let bytes = 0
  const clean = []
  for (const m of messages) {
    if (!m || typeof m !== 'object') return { error: 'each message must be an object' }
    const role = String(m.role || '')
    if (!AI_ROLES.has(role)) return { error: `invalid role: ${role.slice(0, 16)}` }
    if (typeof m.content !== 'string') return { error: 'message content must be a string' }
    bytes += enc.encode(m.content).length
    if (bytes > AI_INPUT_MAX_BYTES) return { tooLarge: true }
    clean.push({ role, content: m.content })
  }
  const maxTokens = Number(body.maxTokens)
  return {
    messages: clean,
    jsonMode: body.jsonMode === true,
    stream: body.stream === true,
    maxTokens:
      Number.isFinite(maxTokens) && maxTokens > 0
        ? Math.min(Math.floor(maxTokens), AI_MAX_OUTPUT_TOKENS)
        : AI_DEFAULT_MAX_TOKENS,
  }
}

/**
 * 调上游。返回 { res, mode, attempts, error } —— mode 是实际生效的鉴权方式，
 * attempts 是真正发出去的子请求数，供调用方算子请求预算。
 *
 * 为什么要"头失败再试 query"：见本节开头关于 Authorization 的说明。
 * 只在上游明确 401/403 时重试，避免 5xx 也打两次把人家的服务压垮。
 *
 * `forceMode` 用于调用方重发（流式降级）时固定沿用已探明的方式；
 * auto 模式下优先试上次成功的方式，省掉"先撞一次 401"的子请求。
 */
/**
 * 调上游。返回 { res, mode, attempts, error } —— mode 是实际生效的鉴权方式，
 * attempts 是真正发出去的子请求数，供调用方算子请求预算。
 *
 * 为什么要"头失败再试 query"：见本节开头关于 Authorization 的说明。
 * 只在上游明确 401/403 时重试，避免 5xx 也打两次把人家的服务压垮。
 *
 * `maxAttempts` 由调用方按子请求预算给（没探明时给 2，探明后给 1）。
 * 探明后只打一次，是因为"一个已知可行的方式突然 401"只可能是 key 被停用/改坏，
 * 这时换 query 也救不回来，白白多花一个子请求。
 */
async function aiUpstreamFetch(ai, payload, maxAttempts = 2, forceMode = '') {
  const endpoint = `${ai.baseUrl}/chat/completions`
  const reqBody = JSON.stringify(payload)
  const known = aiModeOf(ai)
  let modes
  if (ai.authMode) modes = [ai.authMode]
  else if (forceMode) modes = [forceMode]
  else if (known) modes = [known, ...['header', 'query'].filter((m) => m !== known)]
  else modes = ['header', 'query']
  modes = modes.slice(0, Math.max(1, maxAttempts))

  let last = null
  let sent = 0
  for (const mode of modes) {
    const headers = { 'content-type': 'application/json' }
    let target = endpoint
    if (mode === 'header') {
      headers.authorization = `Bearer ${ai.apiKey}`
    } else {
      // api_key 放 query：部分自建网关（one-api/new-api 之类）支持这种取 key 的方式，
      // 也是 Authorization 头被运行时剥掉时的兜底。
      target = `${endpoint}?api_key=${encodeURIComponent(ai.apiKey)}`
    }
    const ctrl = typeof AbortController === 'function' ? new AbortController() : null
    const timer = ctrl ? setTimeout(() => ctrl.abort(), AI_UPSTREAM_TIMEOUT_MS) : null
    sent++
    try {
      const res = await fetch(target, {
        method: 'POST',
        headers,
        body: reqBody,
        signal: ctrl ? ctrl.signal : undefined,
      })
      if (timer) clearTimeout(timer)
      last = { res, mode, attempts: sent }
      if (res.status !== 401 && res.status !== 403) {
        // 记下走得通的方式，后续请求直接用它（进程内共享，够用了）
        if (res.ok) AI_AUTH_OK.set(ai.baseUrl, mode)
        return last
      }
      // 401/403 且还有下一种方式 → 继续循环重试
    } catch (e) {
      if (timer) clearTimeout(timer)
      // 网络层异常（含 abort）也按"这种鉴权方式走不通"处理
      last = { res: null, mode, attempts: sent, error: e }
    }
  }
  return last
}

/** 统一错误响应：只回 message + 排障头，绝不回上游原文 */
function aiErr(status, message, extraHeaders) {
  return json({ message }, status, extraHeaders)
}

/**
 * 子请求预算。
 *
 * 运行时上限是 4 个/次调用，而 AI 代理天然要花：配额读(1~2) + 上游(1~2) +
 * 配额写(1~2)。所以这里必须先算账再发请求：
 *   - 鉴权方式还没探明时，上游可能打两次 → 这次就**跳过全局配额读**，
 *     只靠内存里的全局计数（冷启动时按 0，最多少拦一次）；
 *   - 鉴权方式确定后（配置指定或上次已探明），上游只打一次 → 两次读都做；
 *   - 全局计数的写回只在"这次没怎么花子请求"时才做，其余靠内存累计，
 *     下个便宜请求再落盘。这样最坏路径也稳定在 4 个以内。
 */
const AI_MAX_SUBREQUESTS = 4

async function handleAiChat(cfg, request, ctx) {
  const ai = aiCfg(cfg)
  const dbg = { 'x-proxy-debug-upstream-status': 'none' }
  if (!ai.baseUrl || !ai.apiKey) {
    return aiErr(503, 'AI 服务未配置', dbg)
  }

  const identity = await aiIdentity(cfg, request)
  if (!identity) return aiErr(401, '需要登录或有效的 X-Anon-Key')

  // ---- 请求体校验（先校验再读配额，避免无效请求白烧子请求）----
  let raw
  try {
    const declared = Number(request.headers.get('content-length') || 0)
    if (declared > AI_RAW_MAX_BYTES) return aiErr(413, '请求体过大', dbg)
    const text = await request.text()
    if (text.length > AI_RAW_MAX_BYTES) return aiErr(413, '请求体过大', dbg)
    raw = text ? JSON.parse(text) : null
  } catch {
    return aiErr(400, 'invalid JSON body', dbg)
  }
  const parsed = aiValidateBody(raw)
  if (parsed.error) return aiErr(400, `参数错误：${parsed.error}`, dbg)
  if (parsed.tooLarge) return aiErr(413, '消息内容超过 32KB 上限', dbg)

  // ---- 配额 ----
  //
  // 记账策略：**内存里先扣、OSS 里后写一封**。
  // 先扣（而不是等回答完再扣）是必须的：否则同一个节点上并发打进来的请求
  // 会读到同一个 count，一起放行；先扣之后最多只超一次。
  // 后写（而不是调用前写一封、调用后再写一封）是为了省子请求：
  // 一次上游调用 + 两次读 + 一次写正好 4 个，再写就超了。
  const day = aiDayKey()
  const limit = aiLimitFor(ai, identity)
  const selfKey = aiQuotaKey(identity.kind === 'guest' ? 'anon' : 'user', identity.uid, day)
  const globalKey = aiQuotaKey('_global', 'tokens', day)
  let subs = 0

  const self = await aiReadQuota(cfg, selfKey)
  if (!self.cached) subs++
  if (self.count >= limit) {
    // resetAt 放在 body 里（客户端好直接展示"明天 0 点重置"），
    // 同时给一个 retry-after 头（标准字段，代理层/curl 都能看）。
    const resetAt = aiResetAt()
    return json(
      { message: `今日额度已用完（${limit} 次/天）`, resetAt },
      429,
      {
        ...dbg,
        'retry-after': String(Math.max(1, Math.floor((Date.parse(resetAt) - Date.now()) / 1000))),
      },
    )
  }

  // 上游鉴权方式是否已确定：确定了才敢在读全局配额上花子请求
  // （没确定时上游可能要打两次，那两次比"全局预算多放一次"重要得多 ——
  //   探明之后所有请求都能省下一次 401，收益远大于这点风险）。
  const modeKnown = !!aiModeOf(ai)
  const global = modeKnown
    ? await aiReadQuota(cfg, globalKey, AI_GLOBAL_MEMO_TTL_MS)
    : AI_QUOTA_MEMO.get(globalKey)?.value || { count: 0, tokens: 0, cached: true }
  if (modeKnown && !global.cached) subs++
  if (global.tokens >= ai.globalDailyTokens) {
    // 全局预算烧光是"全站暂停"，用 503 而不是 429：
    // 429 会让客户端以为"我这个账号歇一会儿就好"，实际是所有账号都停了。
    return json({ message: '今日全局 AI 预算已用尽，请明天再试', resetAt: aiResetAt() }, 503, dbg)
  }

  // 内存里立刻扣一次（失败/超时也算数，否则"故意打上游 500"就成了免费通道）
  const nextSelf = { count: self.count + 1, tokens: self.tokens }
  AI_QUOTA_MEMO.set(selfKey, { value: nextSelf, at: Date.now() })

  // ---- 调上游 ----
  const payload = {
    model: ai.model,
    messages: parsed.messages,
    stream: parsed.stream,
    max_tokens: parsed.maxTokens,
  }
  if (parsed.jsonMode) payload.response_format = { type: 'json_object' }

  // 预算紧（还没探明鉴权方式）时只允许一次尝试，把子请求留给计数落盘
  const attempts = modeKnown ? 1 : 2
  let outcome = await aiUpstreamFetch(ai, payload, attempts)
  subs += outcome?.attempts || 1

  if (!outcome || !outcome.res) {
    // 上游不可达也把这次扣账落盘，别让"打不通"变成免费刷
    await aiWriteQuota(cfg, selfKey, nextSelf)
    return aiErr(502, 'AI 上游不可达', { ...dbg, 'x-proxy-debug-upstream-status': 'network-error' })
  }

  const upstream = outcome.res
  dbg['x-proxy-debug-upstream-status'] = String(upstream.status)
  dbg['x-proxy-debug-auth-mode'] = outcome.mode

  if (!upstream.ok) {
    // 上游错误体可能回显请求内容（个别网关会把 key 打进错误里），
    // 所以只透传状态码 + 消毒后的短摘要；鉴权失败也统一转成 502，
    // 避免客户端把"我们的 key 配错了"误读成"用户自己没登录"。
    let snippet = ''
    try {
      snippet = sanitizeUpstreamError(await upstream.text(), ai.apiKey)
    } catch {
      snippet = ''
    }
    await aiWriteQuota(cfg, selfKey, nextSelf)
    return aiErr(502, `AI 上游返回 ${upstream.status}${snippet ? `：${snippet}` : ''}`, dbg)
  }

  // 子请求预算还剩多少：读 + 上游用掉的之外，最多再写几封
  // 全局计数只在"这次没怎么花子请求"时才落盘，其余靠内存累计，
  // 下个便宜请求再写 —— 会话量大的时候几分钟内必然落盘一次。
  const canWriteGlobal = subs + 2 <= AI_MAX_SUBREQUESTS
  const pending = { ctx, cfg, selfKey, globalKey, baseSelf: nextSelf, baseGlobal: global }

  // ---- 流式：优先原样透传 ----
  // App 端按 content-type 区分处理，所以两条路径都必须能跑：
  // 运行时支持流就直通 SSE；不支持就降级成一次性 JSON，App 不该感知差别。
  // 降级判断不只看抛错，也看运行时有没 TransformStream —— 没有它就没法旁路
  // 记账，宁可走非流式把 token 数记准（预算是硬要求，体验是次要的）。
  if (parsed.stream && typeof TransformStream === 'function') {
    try {
      if (!upstream.body) throw new Error('no body stream')
      // 透传的同时"旁听"字节流，从最后一帧抓 usage 记账（不改变客户端收到的内容）
      const tap = makeSseTap(pending, parsed, canWriteGlobal)
      const body =
        typeof upstream.body.pipeThrough === 'function' ? upstream.body.pipeThrough(tap) : upstream.body
      return new Response(body, {
        status: 200,
        headers: {
          'content-type': 'text/event-stream',
          'cache-control': 'no-store',
          ...corsHeaders(),
          ...dbg,
        },
      })
    } catch {
      // 运行时不支持流（或 body 已被消费）→ 重新以非流式请求一次，
      // 保证"要流式的客户端拿不到流式时，至少还能拿到内容"。
      outcome = await aiUpstreamFetch(ai, { ...payload, stream: false }, 1, outcome.mode)
      if (outcome?.res) {
        dbg['x-proxy-debug-upstream-status'] = String(outcome.res.status)
        dbg['x-proxy-debug-auth-mode'] = outcome.mode
      }
      dbg['x-proxy-debug-stream-fallback'] = '1'
      if (!outcome?.res?.ok) return aiErr(502, 'AI 上游流式与非流式均失败', dbg)
    }
  } else if (parsed.stream) {
    // 运行时没有 TransformStream：不发流式请求，直接要一次性 JSON
    outcome = await aiUpstreamFetch(ai, { ...payload, stream: false }, 1, outcome.mode)
    if (outcome?.res) {
      dbg['x-proxy-debug-upstream-status'] = String(outcome.res.status)
      dbg['x-proxy-debug-auth-mode'] = outcome.mode
    }
    dbg['x-proxy-debug-stream-fallback'] = '1'
    if (!outcome?.res?.ok) return aiErr(502, 'AI 上游流式与非流式均失败', dbg)
  }

  let data
  try {
    data = await outcome.res.json()
  } catch {
    return aiErr(502, 'AI 上游返回的不是 JSON', dbg)
  }

  // ---- token 记账 ----
  const used = aiTokensUsed(data, parsed)
  await aiWriteQuota(cfg, selfKey, {
    count: nextSelf.count,
    tokens: nextSelf.tokens + used,
  })
  if (canWriteGlobal) {
    await aiWriteQuota(cfg, globalKey, { count: 0, tokens: global.tokens + used })
  } else {
    // 子请求不够了：先把全局计数记在内存里，下个便宜请求再落盘。
    AI_QUOTA_MEMO.set(globalKey, { value: { count: 0, tokens: global.tokens + used }, at: Date.now() })
  }

  return json(data, 200, dbg)
}

/**
 * 流式响应的旁路解析：原样转发每个 chunk，结束时把 usage 记进配额。
 *
 * 流式申请里若上游不返回 usage（很多网关都不返回），按"输入字符 + 输出字符 / 2"
 * 估一个数 —— 不估的话全局预算永远不减，等于没有预算。
 *
 * 实现上只留尾部 4KB 用来找 usage 帧（不必把整个回答攒在内存里，
 * CPU 时间片很紧），另记一个累计字节数用于没有 usage 时的估算。
 */
function makeSseTap(pending, parsed, canWriteGlobal) {
  const decoder = new TextDecoder()
  let tail = ''
  let chars = 0
  return new TransformStream({
    transform(chunk, controller) {
      try {
        const piece = decoder.decode(chunk, { stream: true })
        chars += piece.length
        // usage 一定在最后一帧里，留尾部就够
        tail = (tail + piece).slice(-4096)
      } catch {
        /* 解码失败不影响转发 */
      }
      controller.enqueue(chunk)
    },
    flush() {
      try {
        let used = aiTokensFromSse(tail)
        if (!used) {
          let inputChars = 0
          for (const m of parsed.messages) inputChars += m.content.length
          used = Math.floor((inputChars + chars) / 2)
        }
        const writes = [
          aiWriteQuota(pending.cfg, pending.selfKey, {
            count: pending.baseSelf.count,
            tokens: pending.baseSelf.tokens + used,
          }),
        ]
        if (canWriteGlobal) {
          writes.push(
            aiWriteQuota(pending.cfg, pending.globalKey, {
              count: 0,
              tokens: pending.baseGlobal.tokens + used,
            }),
          )
        } else {
          // 子请求不够了：全局计数先记内存，下个便宜请求再落盘（与 JSON 路径一致）
          AI_QUOTA_MEMO.set(pending.globalKey, {
            value: { count: 0, tokens: pending.baseGlobal.tokens + used },
            at: Date.now(),
          })
        }
        const all = Promise.allSettled(writes)
        // 流已经返回给客户端了，用 waitUntil 把"流结束后的记账"挂到这次调用的生命周期上
        if (pending.ctx && typeof pending.ctx.waitUntil === 'function') pending.ctx.waitUntil(all)
      } catch {
        /* 记账失败绝不影响已经发出去的流 */
      }
    },
  })
}

/**
 * token 数：优先上游 usage.total_tokens；没有就按字符数/2 估。
 * 为什么要估：不少自建网关根本不返回 usage，不估的话全局预算永远不减，
 * 等于没有预算。
 */
function aiTokensUsed(data, parsed) {
  const n = Number(data?.usage?.total_tokens)
  if (Number.isFinite(n) && n > 0) return n
  let chars = 0
  for (const m of parsed.messages) chars += m.content.length
  const out = data?.choices?.[0]?.message?.content
  if (typeof out === 'string') chars += out.length
  return Math.floor(chars / 2)
}

/** 上游错误摘要：去掉 key 的任何出现形式，再截断 */
function sanitizeUpstreamError(text, apiKey) {
  if (!text) return ''
  let s = String(text)
  if (apiKey) s = s.split(apiKey).join('[redacted]')
  // 常见泄露形状：Bearer xxx / api_key=xxx / sk-xxxxx
  s = s
    .replace(/Bearer\s+[A-Za-z0-9\-._~+/]+=*/gi, 'Bearer [redacted]')
    .replace(/api_key=[^&\s"']+/gi, 'api_key=[redacted]')
    .replace(/sk-[A-Za-z0-9\-_]{8,}/g, 'sk-[redacted]')
  return s.slice(0, 200)
}

/** SSE 里最后一帧可能带 usage（OpenAI 的 stream_options.include_usage） */
function aiTokensFromSse(text) {
  if (!text) return 0
  let total = 0
  for (const line of String(text).split('\n')) {
    const t = line.trim()
    if (!t.startsWith('data:')) continue
    const payload = t.slice(5).trim()
    if (!payload || payload === '[DONE]') continue
    try {
      const obj = JSON.parse(payload)
      const n = Number(obj?.usage?.total_tokens)
      if (Number.isFinite(n) && n > 0) total = n
    } catch {
      /* 非 JSON 的帧忽略 */
    }
  }
  return total
}



function configOf(env) {
  const cfg = { ...INJECTED_CONFIG }
  if (env?.AUTH_SECRET) cfg.authSecret = env.AUTH_SECRET
  if (env?.OSS_BUCKET) cfg.bucket = env.OSS_BUCKET
  if (env?.OSS_ACCESS_KEY_ID) cfg.accessKeyId = env.OSS_ACCESS_KEY_ID
  if (env?.OSS_ACCESS_KEY_SECRET) cfg.accessKeySecret = env.OSS_ACCESS_KEY_SECRET
  if (env?.OSS_REGION) cfg.region = env.OSS_REGION
  if (env?.OSS_ENDPOINT) cfg.endpoint = env.OSS_ENDPOINT
  // anon key 也放进 cfg：AI 代理的游客档要拿它比对（原来只在入口用 env 读）
  if (env?.ANON_KEY) cfg.anonKey = env.ANON_KEY
  // 管理后台密码哈希（部署时注入；本地测试用 env 覆盖）
  if (env?.ADMIN_PASSWORD_HASH) cfg.adminPasswordHash = env.ADMIN_PASSWORD_HASH
  if (env?.ADMIN_PASSWORD_SALT) cfg.adminPasswordSalt = env.ADMIN_PASSWORD_SALT
  if (env?.ADMIN_PASSWORD_ITER) cfg.adminPasswordIter = Number(env.ADMIN_PASSWORD_ITER)
  // AI 代理配置。key 只在这里落进内存，任何路径都不得回显（见 aiCfg/sanitize）。
  if (env?.AI_BASE_URL) cfg.aiBaseUrl = env.AI_BASE_URL
  if (env?.AI_API_KEY) cfg.aiApiKey = env.AI_API_KEY
  if (env?.AI_MODEL) cfg.aiModel = env.AI_MODEL
  if (env?.AI_DAILY_QUOTA) cfg.aiDailyQuota = env.AI_DAILY_QUOTA
  if (env?.AI_GLOBAL_DAILY_TOKENS) cfg.aiGlobalDailyTokens = env.AI_GLOBAL_DAILY_TOKENS
  if (env?.AI_AUTH_MODE) cfg.aiAuthMode = env.AI_AUTH_MODE
  return cfg
}

// 只给本地测试用：清掉配额缓存与"已探明的鉴权方式"。
// 线上没有任何路由能调到它（ESA 只调 default.fetch），导出它不增加攻击面，
// 但能让测试在同一个模块实例里模拟"冷启动"。
export function __resetAiStateForTest() {
  AI_QUOTA_MEMO.clear()
  AI_AUTH_OK.clear()
}

// 只给本地单测用：返回原 /ai/v1/probe 的诊断字段。
// 线上没有任何 HTTP 路由能调到它 —— ESA 只调 default.fetch，
// 所以不增加任何攻击面（key 只以布尔形式出现，不回显值）。
export async function __aiProbeForTest(env, identity) {
  const cfg = configOf(env)
  const ai = aiCfg(cfg)
  const day = aiDayKey()
  const body = {
    hasBaseUrl: !!ai.baseUrl,
    hasApiKey: !!ai.apiKey,
    model: ai.model,
    authMode: ai.authMode || 'auto(header→query)',
    upstreamAuthObserved: aiModeOf(ai) || null,
    dailyQuota: ai.dailyQuota,
    globalDailyTokens: ai.globalDailyTokens,
    day,
    resetAt: aiResetAt(),
    quota: null,
  }
  if (identity) {
    const selfKey = aiQuotaKey(identity.kind === 'guest' ? 'anon' : 'user', identity.uid, day)
    const q = await aiReadQuota(cfg, selfKey)
    body.quota = { used: q.count, tokens: q.tokens, limit: aiLimitFor(ai, identity) }
  }
  return body
}

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url)
    const path = url.pathname
    const method = request.method.toUpperCase()
    if (method === 'OPTIONS') return new Response(null, { status: 204, headers: JSON_HEADERS })

    const cfg = configOf(env)
    if (!cfg.authSecret) return json({ message: '服务端缺少 AUTH_SECRET' }, 500)
    if (!cfg.bucket || !cfg.accessKeyId) return json({ message: '服务端缺少 OSS 配置' }, 500)

    const expectedKey = env?.ANON_KEY || cfg.anonKey
    // /ai/v1/* 放行到各自的鉴权里处理：游客档认的是 X-Anon-Key（或 apikey 兜底），
    // 登录档认 JWT，在这里用 apikey 一刀切会把"只带 JWT 的请求"也挡掉。
    if (expectedKey && !path.startsWith('/ai/v1/') && !path.startsWith('/admin') && !safeEqual(apiKeyOf(request), expectedKey)) {
      return json({ message: 'No API key found in request' }, 401)
    }

    if (path === '/admin' || path === '/admin/') return handleAdminPage()
    if (path === '/admin/api/login' && method === 'POST') return await handleAdminLogin(cfg, request)
    if (path.startsWith('/admin/api/')) return await handleAdminApi(cfg, request, url, path)

    try {
      if (path === '/auth/v1/signup' && method === 'POST') return await handleSignup(cfg, request)
      if (path === '/auth/v1/token' && method === 'POST') return await handleToken(cfg, request, url)
      if (path === '/auth/v1/user' && method === 'GET') return await handleCurrentUser(cfg, request)
      if (path === '/auth/v1/logout' && method === 'POST') return await handleLogout(cfg, request)

      // 公共题库（只读，只需 apikey，不要求登录）
      if (path === '/public/v1/banks' && method === 'GET') return await handlePublicList(cfg, url)
      if (path === '/public/v1/share' && method === 'POST') return await handlePublicShare(cfg, request)
      if (path === '/public/v1/publish' && method === 'POST') return await handlePublicPublish(cfg, request)
      const publicShareMatch = path.match(/^\/public\/v1\/share\/([A-Za-z0-9_\-]{1,64})$/)
      if (publicShareMatch && method === 'GET') return await handlePublicShareGet(cfg, publicShareMatch[1])
      const publicMatch = path.match(/^\/public\/v1\/banks\/([A-Za-z0-9_\-]+)$/)
      if (publicMatch && method === 'GET') return await handlePublicBank(cfg, publicMatch[1])

      const restMatch = path.match(/^\/rest\/v1\/([A-Za-z0-9_]+)$/)
      if (restMatch) {
        const table = restMatch[1]
        if (method === 'GET') return await handleRestGet(cfg, request, url, table)
        if (method === 'POST') return await handleRestPost(cfg, request, table)
        return restError(405, `method ${method} not allowed`)
      }

      // AI 对话代理：只认 POST /ai/v1/chat，其余方法一律 405
      // （不是 404 —— 路径存在但方法不对，客户端排错时需要这个区别）
      if (path === '/ai/v1/chat') {
        if (method !== 'POST') return json({ message: `method ${method} not allowed` }, 405)
        return await handleAiChat(cfg, request, ctx)
      }

      return json({ message: `no route: ${method} ${path}` }, 404)
    } catch (e) {
      // 错误信息可能带上请求 URL（fetch 抛错时常见），而 AI 上游的兜底 URL
      // 里带着 ?api_key=... —— 出站前必须先消毒，绝不能让 key 从这里漏出去。
      const msg = String(e && e.message ? e.message : e)
      return json({ message: `internal error: ${sanitizeUpstreamError(msg, cfg.aiApiKey)}` }, 500)
    }
  },
}
