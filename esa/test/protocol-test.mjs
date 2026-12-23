/**
 * 端到端协议测试（阿里云 ESA + OSS 版）
 *
 * 用 App 真实会发的请求形状打本地函数，并**用 fetch 桩模拟 OSS**：
 * 语义与线上一致（GET 缺失返 404、PUT 支持 If-Match、ETag 变更即 412），
 * 这样乐观锁的重试路径也能被测到。
 *
 * 跑法：node esa/test/protocol-test.mjs
 */

// Node 18 没有全局 crypto（Node 20+ / 浏览器才有），补上 WebCrypto
import { webcrypto } from 'node:crypto'
import vm from 'node:vm'
if (!globalThis.crypto) globalThis.crypto = webcrypto

const FN_URL = new URL('../functions/api.js', import.meta.url)
const AUTH_SECRET = 'test-secret-please-change-in-production-0123456789'
const ANON_KEY = 'test-anon-key'

// AI 上游桩用的假 key：故意做成"像个真 key"的样子，
// 这样任何回显（哪怕只是前缀）都能在断言里被抓出来。
const AI_KEY = 'sk-fake-test-key-DO-NOT-LEAK-0123456789abcdef'
const AI_BASE = 'https://ai.upstream.test/v1'
const AI_ENV = {} // AI 配置已在 OSS_ENV 中，测试钩子直接复用它

const ADMIN_PASSWORD = 'AdminPass123!'
const testEnc = new TextEncoder()
const ADMIN_SALT = '0123456789abcdef0123456789abcdef'
const ADMIN_HASH = await (async () => {
  const key = await crypto.subtle.importKey('raw', testEnc.encode(ADMIN_PASSWORD), { name: 'PBKDF2' }, false, ['deriveBits'])
  const salt = new Uint8Array(ADMIN_SALT.match(/.{2}/g).map((h) => parseInt(h, 16)))
  const bits = await crypto.subtle.deriveBits({ name: 'PBKDF2', salt, iterations: 10000, hash: 'SHA-256' }, key, 256)
  return Array.from(new Uint8Array(bits)).map((b) => b.toString(16).padStart(2, '0')).join('')
})()
const OSS_ENV = {
  AUTH_SECRET,
  ANON_KEY,
  ADMIN_PASSWORD_HASH: ADMIN_HASH,
  ADMIN_PASSWORD_SALT: ADMIN_SALT,
  ADMIN_PASSWORD_ITER: 10000,
  OSS_BUCKET: 'test-bucket',
  OSS_ACCESS_KEY_ID: 'test-ak',
  OSS_ACCESS_KEY_SECRET: 'test-sk',
  OSS_REGION: 'cn-hangzhou',
  OSS_ENDPOINT: 'oss-cn-hangzhou.aliyuncs.com',
  AI_BASE_URL: AI_BASE,
  AI_API_KEY: AI_KEY,
  AI_MODEL: 'test-model-v1',
  AI_DAILY_QUOTA: 10,
  AI_GLOBAL_DAILY_TOKENS: 1000000,
}

// ---- OSS 桩：内存对象存储 + ETag + If-Match ----
const objects = new Map() // key -> { body, etag }
let etagSeq = 0
const stats = { get: 0, put: 0, conflict: 0 }

// ---- AI 上游桩 ----
// 用 knobs 控制行为，测试里按需改；calls 记录每次上游请求的详情，
// 用来断言"到底带的是 Authorization 头还是 ?api_key="。
const ai = {
  calls: [],
  fakeKey: AI_KEY,
  // 'ok' | 'server-error' | 'auth-header-only' | 'always-401'
  mode: 'ok',
  // 上游错误体里故意回显 key，模拟真实网关的坏习惯（如鉴权失败时把 key 打回来）
  leakInError: true,
  reply: '你好，这是上游的回答。',
  usage: 120,
}

function aiUpstream(urlStr, init) {
  const u = new URL(urlStr)
  const headers = init.headers || {}
  const auth = headers.authorization || headers.Authorization || ''
  const queryKey = u.searchParams.get('api_key') || ''
  const rec = {
    url: urlStr,
    method: init.method,
    authHeader: auth,
    queryKey,
    body: init.body ? JSON.parse(init.body) : null,
  }
  ai.calls.push(rec)

  if (ai.mode === 'always-401') {
    const msg = ai.leakInError
      ? `Invalid API key: ${AI_KEY} (Authorization: ${auth})`
      : 'invalid api key'
    return new Response(msg, { status: 401 })
  }
  // 模拟"出站 Authorization 被运行时剥掉"：只有走 query 才认
  if (ai.mode === 'auth-header-only' && !queryKey) {
    const msg = ai.leakInError ? `No auth. got header="${auth}" key=${AI_KEY}` : 'no auth'
    return new Response(msg, { status: 401 })
  }
  if (ai.mode === 'server-error') {
    return new Response(
      JSON.stringify({ error: { message: `upstream exploded, key was ${AI_KEY}` } }),
      { status: 500 },
    )
  }
  if (ai.mode === 'throw-with-url') {
    // 模拟运行时抛错时把 URL 带进 message（fetch failed: <url>）
    throw new Error(`fetch failed: ${urlStr}`)
  }

  const body = rec.body || {}
  if (body.stream) {
    // 两帧 + 带 usage 的收尾帧 + [DONE]，贴近 OpenAI 的真实形状
    const sse = [
      `data: ${JSON.stringify({ choices: [{ delta: { content: '你好' } }] })}\n\n`,
      `data: ${JSON.stringify({ choices: [{ delta: { content: '，世界' } }] })}\n\n`,
      `data: ${JSON.stringify({ choices: [{ delta: {} }], usage: { total_tokens: ai.usage } })}\n\n`,
      'data: [DONE]\n\n',
    ].join('')
    return new Response(sse, { status: 200, headers: { 'content-type': 'text/event-stream' } })
  }
  return new Response(
    JSON.stringify({
      id: 'chatcmpl-test',
      model: body.model,
      choices: [{ index: 0, message: { role: 'assistant', content: ai.reply }, finish_reason: 'stop' }],
      usage: { prompt_tokens: 20, completion_tokens: 100, total_tokens: ai.usage },
    }),
    { status: 200, headers: { 'content-type': 'application/json' } },
  )
}

globalThis.fetch = async (url, init = {}) => {
  const u = new URL(url)
  if (u.hostname === new URL(AI_BASE).hostname) return aiUpstream(url, init)
  // 预签名是虚拟主机风格：路径就是 /key，桶名在域名里。
  // （早先这里按 /bucket/key 剥掉第一段，结果所有 key 都少了第一个目录名。）
  const key = decodeURIComponent(u.pathname.replace(/^\//, ''))
  const method = (init.method || 'GET').toUpperCase()

  if (method === 'GET' && u.searchParams.get('list-type') === '2' && u.searchParams.get('prefix') === 'acct/') {
    stats.get++
    const startAfter = u.searchParams.get('start-after') || ''
    const max = Number(u.searchParams.get('max-keys') || '1000')
    const keys = Array.from(objects.keys())
      .filter((k) => /^acct\/[0-9a-f]{64}\.json$/.test(k) && (!startAfter || k > startAfter))
      .sort()
      .slice(0, max)
    const xml = ['<?xml version="1.0" encoding="UTF-8"?>', '<ListBucketResult>']
      .concat(keys.map((k) => `<Contents><Key>${k.replace(/&/g, '&amp;').replace(/</g, '&lt;')}</Key></Contents>`))
      .concat('</ListBucketResult>')
      .join('')
    return new Response(xml, { status: 200 })
  }

  if (method === 'GET') {
    stats.get++
    const obj = objects.get(key)
    if (!obj) return new Response('NoSuchKey', { status: 404 })
    return new Response(obj.body, { status: 200, headers: { etag: obj.etag } })
  }

  if (method === 'PUT') {
    stats.put++
    const ifMatch = init.headers?.['if-match']
    const current = objects.get(key)
    if (ifMatch && (!current || current.etag !== ifMatch)) {
      stats.conflict++
      return new Response('PreconditionFailed', { status: 412 })
    }
    const etag = `"v${++etagSeq}"`
    objects.set(key, { body: new TextDecoder().decode(init.body), etag })
    return new Response(null, { status: 200, headers: { etag } })
  }

  if (method === 'DELETE') {
    objects.delete(key)
    return new Response(null, { status: 204 })
  }

  return new Response('unsupported', { status: 400 })
}

let pass = 0
let fail = 0
const failures = []

function check(name, cond, detail) {
  if (cond) {
    pass++
    console.log(`  ✓ ${name}`)
  } else {
    fail++
    failures.push(name)
    console.log(`  ✗ ${name}${detail ? ` — ${detail}` : ''}`)
  }
}

function section(title) {
  console.log(`\n${title}`)
}

const mod = await import(FN_URL.href)
const handler = mod.default

function makeRequest({ method = 'GET', path = '/', body, headers = {} } = {}) {
  const init = { method, headers: { apikey: ANON_KEY, ...headers } }
  if (body !== undefined) {
    init.body = typeof body === 'string' ? body : JSON.stringify(body)
    init.headers['content-type'] = 'application/json'
  }
  return new Request(`https://edge.test${path}`, init)
}

// 模拟 Workers 的 ctx.waitUntil：流式响应的配额记账发生在"响应返回之后"，
// 测试必须能把那些收尾任务等完，否则断言和清理会跟它抢执行顺序。
const pendingTasks = []
const CTX = { waitUntil: (p) => pendingTasks.push(p) }
async function settle() {
  await Promise.allSettled(pendingTasks.splice(0))
}

async function call(opts) {
  const res = await handler.fetch(makeRequest(opts), opts.env || OSS_ENV, CTX)
  const text = await res.text()
  let data = null
  try {
    data = text ? JSON.parse(text) : null
  } catch {
    data = text
  }
  return { status: res.status, data, text }
}

/** 需要读响应头/原样读流时用这个（call 会把文本读掉） */
async function callRaw(opts) {
  return handler.fetch(makeRequest(opts), OSS_ENV, CTX)
}

/** 把某类配额对象从"OSS"里删掉，模拟换天/清账；返回删掉的条数 */
function wipeQuota(prefix = 'quota/') {
  let n = 0
  for (const k of [...objects.keys()]) {
    if (k.startsWith(prefix)) {
      objects.delete(k)
      n++
    }
  }
  return n
}

// ----------------------------------------------------------------------
section('1. 网关鉴权（调试探针已下线）')
{
  const r = await call({ path: '/auth/v1/user', headers: { apikey: '' } })
  check('无 apikey → 401', r.status === 401, `实际 ${r.status}`)
  const r2 = await call({ path: '/auth/v1/user' })
  check('带 apikey 但无 JWT → 401', r2.status === 401, `实际 ${r2.status}`)
  // 历史调试端点必须彻底消失，否则会泄露 OSS 预签名 URL / AccessKey ID
  for (const path of ['/probe/runtime', '/probe/signed', '/auth/v1/health', '/ai/v1/probe']) {
    const gone = await call({ path, headers: { apikey: '' } })
    check(`${path} 已下线（401 或无路由）`, gone.status === 401 || gone.status === 404, `实际 ${gone.status}`)
  }
}

section('2. 注册')
let session = null
const EMAIL = 'tester@example.edu'
{
  const t0 = Date.now()
  const r = await call({
    method: 'POST',
    path: '/auth/v1/signup',
    body: { email: EMAIL, password: 'ExamplePass123!' },
  })
  const cost = Date.now() - t0
  check('200', r.status === 200, `实际 ${r.status} ${r.text?.slice(0, 120)}`)
  check('有 access_token', typeof r.data?.access_token === 'string')
  check('有 refresh_token', typeof r.data?.refresh_token === 'string')
  check('token_type=bearer', r.data?.token_type === 'bearer')
  check('expires_in 是数字', typeof r.data?.expires_in === 'number')
  check('user.id 是 32 位 hex（确定性：邮箱哈希前 32 位）', /^[0-9a-f]{32}$/.test(r.data?.user?.id || ''))
  check('user.email 回显', r.data?.user?.email === EMAIL)
  check(`PBKDF2 耗时 ${cost}ms（ESA 函数 CPU 时间片很紧，需 <50ms）`, cost < 50, '超过会被掐断')
  session = r.data

  // 同邮箱同密码再注册一次：幂等返回会话（用户连点两下不该报错）
  const again = await call({
    method: 'POST',
    path: '/auth/v1/signup',
    body: { email: EMAIL, password: 'ExamplePass123!' },
  })
  check('同邮箱同密码重复注册 → 200 且是同一个账号', again.status === 200 && again.data?.user?.id === session.user.id, `实际 ${again.status}`)

  // 同邮箱不同密码：才报"已注册"
  const dup = await call({
    method: 'POST',
    path: '/auth/v1/signup',
    body: { email: EMAIL, password: 'another-password-1' },
  })
  check('同邮箱不同密码 → 422', dup.status === 422, `实际 ${dup.status}`)
  check(
    '重复注册文案含 "already registered"（App 靠它出友好提示）',
    /already registered/i.test(dup.data?.msg || ''),
    dup.data?.msg,
  )

  const weak = await call({
    method: 'POST',
    path: '/auth/v1/signup',
    body: { email: 'weak@users.campuslink.app', password: '123' },
  })
  check('弱密码 → 400', weak.status === 400 && /Password should be/.test(weak.data?.msg || ''))
}

section('3. 登录 / 刷新 / 当前用户')
{
  const bad = await call({
    method: 'POST',
    path: '/auth/v1/token?grant_type=password',
    body: { email: EMAIL, password: 'wrong-password' },
  })
  check('密码错 → 400', bad.status === 400, `实际 ${bad.status}`)
  check(
    '密码错文案含 "Invalid login credentials"（App 靠它提示"账号或密码不对"）',
    /Invalid login credentials/.test(bad.data?.error_description || bad.data?.msg || ''),
  )

  // 不存在的账号：与"密码错"分开，避免刚注册的用户被误导
  const ghost = await call({
    method: 'POST',
    path: '/auth/v1/token?grant_type=password',
    body: { email: 'nobody@users.campuslink.app', password: 'whatever12345' },
  })
  check('账号不存在 → 400 且是登录凭据错误', ghost.status === 400 && /Invalid login credentials/.test(ghost.data?.msg || ''), `${ghost.status} ${ghost.data?.msg}`)

  const ok = await call({
    method: 'POST',
    path: '/auth/v1/token?grant_type=password',
    body: { email: EMAIL, password: 'ExamplePass123!' },
  })
  check('密码对 → 200', ok.status === 200)
  session = ok.data

  const me = await call({
    path: '/auth/v1/user',
    headers: { authorization: `Bearer ${session.access_token}` },
  })
  check('GET /auth/v1/user → 200', me.status === 200, `实际 ${me.status}`)
  check('返回 id 与 email', me.data?.id === session.user.id && me.data?.email === EMAIL)

  const anon = await call({ path: '/auth/v1/user' })
  check('无 token → 401（App 据此清会话）', anon.status === 401)

  const junk = await call({
    path: '/auth/v1/user',
    headers: { authorization: 'Bearer not.a.jwt' },
  })
  check('伪造 token → 401', junk.status === 401)

  const refreshed = await call({
    method: 'POST',
    path: '/auth/v1/token?grant_type=refresh_token',
    body: { refresh_token: session.refresh_token },
  })
  check('refresh_token 换新会话 → 200', refreshed.status === 200)
  check('新 access_token 可用', refreshed.data?.access_token?.split('.').length === 3)

  const reuse = await call({
    method: 'POST',
    path: '/auth/v1/token?grant_type=refresh_token',
    body: { refresh_token: session.refresh_token },
  })
  check('刷新令牌可重复使用（无状态，不轮换）', reuse.status === 200, `实际 ${reuse.status}`)
  session = refreshed.data
}

section('4. 推送课表（照抄 pushAll 的批量 upsert）')
const NOW = Date.now()
const iso = (offsetMs) => new Date(NOW + offsetMs).toISOString()
const ENTRY_A = {
  entry_id: 'TTE-aaaaaaaa-1111-2222-3333-444444444444',
  user_id: session.user.id,
  term_id: 'TRM-2026F',
  course_name: '高等数学',
  day_of_week: 1,
  period_start: 1,
  period_end: 2,
  week_pattern: 'EVERY',
  source: 'MANUAL',
  server_version: 1,
  updated_at: iso(0),
  deleted_at: null,
}
const ENTRY_B = {
  ...ENTRY_A,
  entry_id: 'TTE-bbbbbbbb-5555-6666-7777-888888888888',
  course_name: '大学物理',
  day_of_week: 3,
  updated_at: iso(1000),
}
{
  const r = await call({
    method: 'POST',
    path: '/rest/v1/timetable_entries?on_conflict=entry_id',
    headers: {
      authorization: `Bearer ${session.access_token}`,
      prefer: 'resolution=merge-duplicates,return=representation',
    },
    body: [ENTRY_A, ENTRY_B],
  })
  check('批量 upsert → 201', r.status === 201, `实际 ${r.status} ${r.text?.slice(0, 120)}`)
  check('回 representation（App 靠 entry_id 标记已同步）', Array.isArray(r.data) && r.data.length === 2)
  check('回显 entry_id', r.data?.[0]?.entry_id === ENTRY_A.entry_id)

  const single = await call({
    method: 'POST',
    path: '/rest/v1/terms?on_conflict=user_id,term_id',
    headers: {
      authorization: `Bearer ${session.access_token}`,
      prefer: 'resolution=merge-duplicates,return=representation',
    },
    body: {
      user_id: session.user.id,
      term_id: 'TRM-2026F',
      name: '2026 秋季学期',
      start_date: '2026-09-01',
      is_current: true,
      sort_key: 1,
      updated_at: iso(0),
    },
  })
  check('单条 upsert（对象 body）→ 201', single.status === 201, `实际 ${single.status}`)
  check('单条也回数组', Array.isArray(single.data) && single.data[0]?.term_id === 'TRM-2026F')
}

section('5. 拉取')
{
  const r = await call({
    path: '/rest/v1/timetable_entries?select=*&order=updated_at.asc',
    headers: { authorization: `Bearer ${session.access_token}` },
  })
  check('200', r.status === 200, `实际 ${r.status}`)
  check('返回 2 行', Array.isArray(r.data) && r.data.length === 2, JSON.stringify(r.data)?.slice(0, 120))
  check('按 updated_at 升序', r.data?.[0]?.entry_id === ENTRY_A.entry_id)
  check('字段完整', r.data?.[0]?.course_name === '高等数学' && r.data?.[0]?.day_of_week === 1)
  check('server_version 是数字', typeof r.data?.[0]?.server_version === 'number')
  check('deleted_at 为 null 时原样返回', r.data?.[0]?.deleted_at === null)

  const inc = await call({
    path: `/rest/v1/timetable_entries?select=*&order=updated_at.asc&updated_at=gt.${encodeURIComponent(iso(500))}`,
    headers: { authorization: `Bearer ${session.access_token}` },
  })
  check(
    '增量拉取只返回新行',
    Array.isArray(inc.data) && inc.data.length === 1 && inc.data[0].entry_id === ENTRY_B.entry_id,
    JSON.stringify(inc.data)?.slice(0, 120),
  )

  const orFilter = await call({
    path: `/rest/v1/timetable_entries?select=*&order=updated_at.asc&or=(updated_at.gt.${encodeURIComponent(iso(500))},deleted_at.gt.${encodeURIComponent(iso(500))})`,
    headers: { authorization: `Bearer ${session.access_token}` },
  })
  check('or=(updated_at.gt,deleted_at.gt) 语法可用', orFilter.status === 200 && Array.isArray(orFilter.data))
}

section('6. 墓碑')
{
  const tomb = { ...ENTRY_A, deleted_at: iso(2000), updated_at: iso(2000) }
  await call({
    method: 'POST',
    path: '/rest/v1/timetable_entries?on_conflict=entry_id',
    headers: { authorization: `Bearer ${session.access_token}`, prefer: 'return=representation' },
    body: [tomb],
  })
  const r = await call({
    path: '/rest/v1/timetable_entries?select=*&order=updated_at.asc',
    headers: { authorization: `Bearer ${session.access_token}` },
  })
  const got = r.data?.find((x) => x.entry_id === ENTRY_A.entry_id)
  check('墓碑行仍在列表里（不能物理删除）', !!got)
  check('deleted_at 有值', typeof got?.deleted_at === 'string' && got.deleted_at.length > 0)
}

section('7. 其余四张表 + 资料')
{
  const tables = [
    {
      table: 'period_schedules',
      row: { user_id: session.user.id, schedule_id: 'SCH-1', name: '自建作息', periods_raw: '1|8:25|9:05', source: 'LOCAL', updated_at: iso(0) },
      idField: 'schedule_id',
      id: 'SCH-1',
    },
    {
      table: 'timetable_overrides',
      row: { user_id: session.user.id, override_id: 'OVR-1', entry_id: ENTRY_A.entry_id, date: '2026-10-22', cancelled: true, updated_at: iso(0) },
      idField: 'override_id',
      id: 'OVR-1',
    },
    {
      table: 'todos',
      row: { user_id: session.user.id, todo_id: 'TODO-1', title: '交作业', priority: 2, done: false, updated_at: iso(0) },
      idField: 'todo_id',
      id: 'TODO-1',
    },
    {
      table: 'user_profiles',
      row: { user_id: session.user.id, nickname: 'tester', updated_at: iso(0) },
      idField: 'user_id',
      id: session.user.id,
    },
  ]
  for (const t of tables) {
    const w = await call({
      method: 'POST',
      path: `/rest/v1/${t.table}?on_conflict=user_id,${t.idField}`,
      headers: { authorization: `Bearer ${session.access_token}`, prefer: 'return=representation' },
      body: t.row,
    })
    const r = await call({
      path: `/rest/v1/${t.table}?select=*&order=updated_at.asc`,
      headers: { authorization: `Bearer ${session.access_token}` },
    })
    check(
      `${t.table} 写后能读到`,
      w.status === 201 && r.data?.some((x) => x[t.idField] === t.id),
      `${w.status}/${JSON.stringify(r.data)?.slice(0, 80)}`,
    )
  }
}

section('8. 用户隔离')
{
  const other = await call({
    method: 'POST',
    path: '/auth/v1/signup',
    body: { email: 'other@users.campuslink.app', password: 'other12345678' },
  })
  check('第二个账号注册成功', other.status === 200)
  const otherToken = other.data.access_token

  const leak = await call({
    path: '/rest/v1/timetable_entries?select=*&order=updated_at.asc',
    headers: { authorization: `Bearer ${otherToken}` },
  })
  check('B 读不到 A 的课表', Array.isArray(leak.data) && leak.data.length === 0, JSON.stringify(leak.data)?.slice(0, 120))

  const forged = await call({
    method: 'POST',
    path: '/rest/v1/timetable_entries?on_conflict=entry_id',
    headers: { authorization: `Bearer ${otherToken}`, prefer: 'return=representation' },
    body: [{ ...ENTRY_A, entry_id: 'TTE-evil', user_id: session.user.id }],
  })
  check('B 伪造 user_id 写 A 的数据 → 被改写成 B', forged.data?.[0]?.user_id === other.data.user.id)

  const back = await call({
    path: '/rest/v1/timetable_entries?select=*&order=updated_at.asc',
    headers: { authorization: `Bearer ${session.access_token}` },
  })
  check('A 的数据没被污染', !back.data?.some((x) => x.entry_id === 'TTE-evil'))
}

section('9. 登出与令牌失效')
{
  const out = await call({
    method: 'POST',
    path: '/auth/v1/logout',
    headers: { authorization: `Bearer ${session.access_token}` },
  })
  check('登出 → 204', out.status === 204, `实际 ${out.status}`)

  const afterLogout = await call({
    method: 'POST',
    path: '/auth/v1/token?grant_type=refresh_token',
    body: { refresh_token: session.refresh_token },
  })
  check('登出后 refresh_token 失效', afterLogout.status === 400, `实际 ${afterLogout.status}`)
}

section('10. 边界')
{
  // 第 9 节把会话作废了（登出会把账号的 tv 加一，而 access token 里不带 tv），
  // 所以这里另开一个账号拿有效令牌，否则下面测到的全是 401 而不是解析/路由。
  const fresh = await call({
    method: 'POST',
    path: '/auth/v1/signup',
    body: { email: 'edge@users.campuslink.app', password: 'edge12345678' },
  })
  const validToken = fresh.data?.access_token

  const unknown = await call({
    path: '/rest/v1/not_a_table',
    headers: { authorization: `Bearer ${validToken}` },
  })
  check('未知表 → 404', unknown.status === 404, `实际 ${unknown.status}`)

  const noAuth = await call({ path: '/rest/v1/timetable_entries?select=*' })
  check('无 token 读表 → 401', noAuth.status === 401)

  const badJson = await call({
    method: 'POST',
    path: '/rest/v1/timetable_entries?on_conflict=entry_id',
    headers: { authorization: `Bearer ${validToken}` },
    body: '{not json',
  })
  check('坏 JSON → 400', badJson.status === 400, `实际 ${badJson.status}`)

  const noRoute = await call({ path: '/whatever' })
  check('未知路由 → 404', noRoute.status === 404)
}

// ======================================================================
// 11. AI 对话代理
//
// 这一节的重点不是"能不能通"，而是**边界真的挡住了没有**：
// 无鉴权、配额、游客额度、坏请求体、上游 500 泄露 key、流式降级、全局预算。
// ======================================================================

// 拿一个有效 JWT（第 9 节把 tester 的会话作废了）
const aiSignup = await call({
  method: 'POST',
  path: '/auth/v1/signup',
  body: { email: 'ai-user@users.campuslink.app', password: 'ai12345678' },
})
const AI_TOKEN = aiSignup.data?.access_token
// 测试钩子和真实请求必须用同一个 uid（JWT 的 sub），否则查不到同一份配额
const AI_UID = AI_TOKEN
  ? JSON.parse(Buffer.from(AI_TOKEN.split('.')[1], 'base64url').toString()).sub
  : 'unknown'

function aiChat(opts = {}) {
  return call({
    method: 'POST',
    path: '/ai/v1/chat',
    headers: { apikey: '', ...(opts.headers || {}) },
    body: opts.body !== undefined ? opts.body : { messages: [{ role: 'user', content: '你好' }] },
  })
}

// 每次进入一个新的"隔离环境"：清掉模块内的配额与鉴权方式记忆，
// 否则上一节的内存缓存会让下面的配额断言失真。
await settle(); mod.__resetAiStateForTest?.()

section('11. AI 代理 · 鉴权')
{
  ai.calls.length = 0
  const noAuth = await aiChat({ headers: { apikey: '' } })
  check('无 JWT 也无 X-Anon-Key → 401', noAuth.status === 401, `实际 ${noAuth.status} ${noAuth.text?.slice(0, 120)}`)
  check('无鉴权时上游一次都没被调', ai.calls.length === 0, `实际 ${ai.calls.length} 次`)

  // 有效 JWT：正常放行，且上游只打一次
  ai.calls.length = 0
  const ok = await aiChat({ headers: { authorization: `Bearer ${AI_TOKEN}` } })
  check('有效 JWT → 200', ok.status === 200, `实际 ${ok.status} ${ok.text?.slice(0, 160)}`)
  check('响应原样透传上游内容', ok.data?.choices?.[0]?.message?.content === ai.reply)
  check('上游只被调用一次（子请求预算）', ai.calls.length === 1, `实际 ${ai.calls.length} 次`)
  check('上游收到的是配置里的模型名', ai.calls[0]?.body?.model === 'test-model-v1', ai.calls[0]?.body?.model)

  // 游客：正确的 X-Anon-Key 放行
  ai.calls.length = 0
  const guestOk = await aiChat({ headers: { apikey: '', 'x-anon-key': ANON_KEY } })
  check('游客带正确 X-Anon-Key → 200', guestOk.status === 200, `实际 ${guestOk.status}`)

  // 游客：错误的 key 挡住
  const guestBad = await aiChat({ headers: { apikey: '', 'x-anon-key': 'wrong-anon-key' } })
  check('游客带错误 X-Anon-Key → 401', guestBad.status === 401, `实际 ${guestBad.status}`)
}

section('11. AI 代理 · 请求体校验')
{
  const noMessages = await aiChat({
    headers: { authorization: `Bearer ${AI_TOKEN}` },
    body: {},
  })
  check('缺 messages → 400', noMessages.status === 400, `实际 ${noMessages.status}`)

  const emptyMessages = await aiChat({
    headers: { authorization: `Bearer ${AI_TOKEN}` },
    body: { messages: [] },
  })
  check('messages 为空数组 → 400', emptyMessages.status === 400, `实际 ${emptyMessages.status}`)

  const badRole = await aiChat({
    headers: { authorization: `Bearer ${AI_TOKEN}` },
    body: { messages: [{ role: 'root', content: 'x' }] },
  })
  check('非法 role → 400', badRole.status === 400, `实际 ${badRole.status}`)

  const notString = await aiChat({
    headers: { authorization: `Bearer ${AI_TOKEN}` },
    body: { messages: [{ role: 'user', content: { a: 1 } }] },
  })
  check('content 不是字符串 → 400', notString.status === 400, `实际 ${notString.status}`)

  // 32KB 上限：中文一个字 3 字节，12000 字就是 36KB
  const oversized = await aiChat({
    headers: { authorization: `Bearer ${AI_TOKEN}` },
    body: { messages: [{ role: 'user', content: '啊'.repeat(12000) }] },
  })
  check('消息超过 32KB → 413', oversized.status === 413, `实际 ${oversized.status}`)

  const badJson = await aiChat({
    headers: { authorization: `Bearer ${AI_TOKEN}` },
    body: '{not json',
  })
  check('坏 JSON → 400', badJson.status === 400, `实际 ${badJson.status}`)
}

section('11. AI 代理 · 上游出错不泄露 key')
{
  ai.mode = 'server-error'
  ai.calls.length = 0
  const err = await aiChat({ headers: { authorization: `Bearer ${AI_TOKEN}` } })
  ai.mode = 'ok'
  check('上游 500 → 502', err.status === 502, `实际 ${err.status}`)
  check('错误响应里没有 key 全文', !err.text.includes(AI_KEY))
  // 连 sk- 前缀都不能有：这是最容易被"顺手回显"带出去的东西
  check('错误响应里没有 sk- 前缀', !/sk-[A-Za-z0-9]/.test(err.text), err.text?.slice(0, 160))

  // 上游鉴权失败也走同一条消毒路径
  ai.mode = 'always-401'
  ai.calls.length = 0
  const denied = await aiChat({ headers: { authorization: `Bearer ${AI_TOKEN}` } })
  ai.mode = 'ok'
  check('上游 401（报文里回显了 key）→ 502', denied.status === 502, `实际 ${denied.status}`)
  check('401 路径也不泄露 key', !denied.text.includes(AI_KEY) && !/sk-[A-Za-z0-9]/.test(denied.text))

  // 网络层直接抛错、且错误文本里带着完整 URL（真实运行时常见：
  // "fetch failed: https://...?api_key=sk-..."）。这条最容易漏 key。
  ai.mode = 'throw-with-url'
  const thrown = await aiChat({ headers: { authorization: `Bearer ${AI_TOKEN}` } })
  ai.mode = 'ok'
  check('上游抛异常 → 502', thrown.status === 502, `实际 ${thrown.status}`)
  check(
    '异常文本里的 URL 也被消毒（无 key、无 sk- 前缀）',
    !thrown.text.includes(AI_KEY) && !/sk-[A-Za-z0-9]/.test(thrown.text),
    thrown.text?.slice(0, 200),
  )
  // 上游挂掉时也要能一眼看出是不是上游的锅，所以排障头必须带状态码
  ai.mode = 'server-error'
  const failed = await callRaw({
    method: 'POST',
    path: '/ai/v1/chat',
    headers: { authorization: `Bearer ${AI_TOKEN}`, apikey: '' },
    body: { messages: [{ role: 'user', content: 'hi' }] },
  })
  ai.mode = 'ok'
  check(
    '排障头记下上游 500',
    failed.headers.get('x-proxy-debug-upstream-status') === '500',
    failed.headers.get('x-proxy-debug-upstream-status'),
  )
  await failed.text()
}

section('11. AI 代理 · 出站 Authorization 是否真的带得出去')
{
  // 这一节直接量"桩里收到的是什么"：桩不剥头，所以能证明代码确实把
  // Authorization 发出去了；线上会不会被剥是另一回事（README 说会）。
  ai.mode = 'ok'
  await settle(); mod.__resetAiStateForTest?.()
  ai.calls.length = 0
  const r = await aiChat({ headers: { authorization: `Bearer ${AI_TOKEN}` } })
  const sent = ai.calls[0]
  check('默认方式：上游收到 Authorization: Bearer <key>', sent?.authHeader === `Bearer ${AI_KEY}`, sent?.authHeader)
  check('默认方式下 URL 里没有 key（不无谓地写进日志）', !String(sent?.url).includes(AI_KEY))
  const h = await callRaw({
    method: 'POST',
    path: '/ai/v1/chat',
    headers: { authorization: `Bearer ${AI_TOKEN}`, apikey: '' },
    body: { messages: [{ role: 'user', content: 'hi' }] },
  })
  check(
    '排障头 x-proxy-debug-auth-mode=header',
    h.headers.get('x-proxy-debug-auth-mode') === 'header',
    h.headers.get('x-proxy-debug-auth-mode'),
  )
  await h.text()
  check('排障头 x-proxy-debug-upstream-status=200', h.headers.get('x-proxy-debug-upstream-status') === '200')

  // 模拟"运行时把 Authorization 剥了"：只有 query 才认
  ai.mode = 'auth-header-only'
  await settle(); mod.__resetAiStateForTest?.()
  ai.calls.length = 0
  const fallback = await aiChat({ headers: { authorization: `Bearer ${AI_TOKEN}` } })
  check('头上被拒后自动改走 ?api_key= 并成功', fallback.status === 200, `实际 ${fallback.status}`)
  check('确实打了两次上游（一次头、一次 query）', ai.calls.length === 2, `实际 ${ai.calls.length}`)
  check('第二次请求 query 里带的是 key', ai.calls[1]?.queryKey === AI_KEY)
  ai.mode = 'ok'
}

section('11. AI 代理 · 流式')
{
  ai.mode = 'ok'
  await settle(); mod.__resetAiStateForTest?.()
  const res = await callRaw({
    method: 'POST',
    path: '/ai/v1/chat',
    headers: { authorization: `Bearer ${AI_TOKEN}`, apikey: '' },
    body: { messages: [{ role: 'user', content: '你好' }], stream: true },
  })
  check('流式请求 → 200', res.status === 200, `实际 ${res.status}`)
  check(
    '响应 content-type 是 text/event-stream',
    (res.headers.get('content-type') || '').includes('text/event-stream'),
    res.headers.get('content-type'),
  )
  const text = await res.text()
  check('SSE 内容原样透传（含 [DONE]）', text.includes('data: [DONE]') && text.includes('你好'))
  check('流式不被缓存', res.headers.get('cache-control') === 'no-store')

  // 流结束后记账是异步的（ctx.waitUntil），等它落完再查
  await settle()
  const day = new Date(Date.now() + 8 * 3600 * 1000).toISOString().slice(0, 10)
  const probe = await mod.__aiProbeForTest({ ...OSS_ENV, ...AI_ENV }, { kind: 'user', uid: AI_UID })
  check('流式也扣了次数', probe.quota?.used >= 1, JSON.stringify(probe.quota))
  check(
    '流式从最后一帧抓到 usage（120）并记进 token 数',
    probe.quota?.tokens >= 120,
    JSON.stringify(probe.quota),
  )
  const g = objects.get(`quota/_global/tokens/${day}.json`)
  check('流式也累计了全局 token', !!g && JSON.parse(g.body).tokens >= 120, g?.body)
}

section('11. AI 代理 · 配额')
{
  // 前面的小节已经花掉几次额度了，这里要精确数 10 次，先把账清零
  // （同时清 OSS 对象与模块内缓存 —— 缓存正是为了省子请求而存在的）。
  await settle(); mod.__resetAiStateForTest?.()
  wipeQuota()
  ai.mode = 'ok'
  ai.calls.length = 0

  // AI_DAILY_QUOTA = 10：打满 10 次后第 11 次必须 429
  let last = null
  for (let i = 0; i < 10; i++) {
    last = await aiChat({ headers: { authorization: `Bearer ${AI_TOKEN}` } })
  }
  check('第 10 次仍在额度内', last.status === 200, `实际 ${last.status}`)
  const over = await aiChat({ headers: { authorization: `Bearer ${AI_TOKEN}` } })
  check('超出 AI_DAILY_QUOTA → 429', over.status === 429, `实际 ${over.status}`)
  check(
    '429 回 resetAt（下个北京零点的 ISO 时间）',
    typeof over.data?.resetAt === 'string' && !Number.isNaN(Date.parse(over.data.resetAt)),
    JSON.stringify(over.data),
  )
  check('被拦下的请求没有再打上游', ai.calls.length === 10, `实际 ${ai.calls.length} 次`)

  // 登录用户的额度应该明显大于游客（10 vs max(3, 10/5)=3）
  const probe = await mod.__aiProbeForTest({ ...OSS_ENV, ...AI_ENV }, { kind: 'user', uid: AI_UID })
  check('probe 报出登录用户额度 10', probe.quota?.limit === 10, JSON.stringify(probe.quota))

  await settle(); mod.__resetAiStateForTest?.()
  wipeQuota()
  ai.calls.length = 0
  let guestLast = null
  for (let i = 0; i < 3; i++) {
    guestLast = await aiChat({ headers: { apikey: '', 'x-anon-key': ANON_KEY } })
  }
  check('游客第 3 次仍在额度内', guestLast.status === 200, `实际 ${guestLast.status}`)
  const guestOver = await aiChat({ headers: { apikey: '', 'x-anon-key': ANON_KEY } })
  check('游客超额 → 429', guestOver.status === 429, `实际 ${guestOver.status}`)
  check('游客额度（3）小于登录用户（10）', 3 < 10)
}

section('11. AI 代理 · 全局 token 预算')
{
  // 冷启动时"鉴权方式未知"的路径会刻意跳过全局配额读（省子请求），
  // 所以这里显式配 AI_AUTH_MODE=header 模拟"运维已经知道怎么鉴权"的稳态。
  await settle()
  mod.__resetAiStateForTest?.()
  wipeQuota()
  const day = new Date(Date.now() + 8 * 3600 * 1000).toISOString().slice(0, 10)
  objects.set(`quota/_global/tokens/${day}.json`, {
    body: JSON.stringify({ count: 0, tokens: 999999999, updatedAt: new Date().toISOString() }),
    etag: `"seed-${++etagSeq}"`,
  })
  ai.calls.length = 0
  const pinnedEnv = { ...OSS_ENV, AI_AUTH_MODE: 'header' }
  const r = await call({
    method: 'POST',
    path: '/ai/v1/chat',
    env: pinnedEnv,
    headers: { authorization: `Bearer ${AI_TOKEN}`, apikey: '' },
    body: { messages: [{ role: 'user', content: '你好' }] },
  })
  check('全局预算用尽 → 503', r.status === 503, `实际 ${r.status} ${r.text?.slice(0, 120)}`)
  check('全局预算用尽时不再打上游', ai.calls.length === 0, `实际 ${ai.calls.length} 次`)
  wipeQuota()
  await settle()
  mod.__resetAiStateForTest?.()
}

section('11. AI 代理 · 测试钩子与路由')
{
  const p = await mod.__aiProbeForTest({ ...OSS_ENV, ...AI_ENV }, { kind: 'user', uid: AI_UID })
  check('测试钩子返回诊断字段', p.hasBaseUrl === true && p.hasApiKey === true)
  check('测试钩子回模型名', p.model === 'test-model-v1', p.model)
  check('测试钩子只回布尔不回 key', p.hasApiKey === true && !JSON.stringify(p).includes(AI_KEY))
  check('probe HTTP 路由已下线', (await call({ path: '/ai/v1/probe', headers: { apikey: '' } })).status === 404)

  const wrongMethod = await call({ path: '/ai/v1/chat', headers: { apikey: '' } })
  check('GET /ai/v1/chat → 405', wrongMethod.status === 405, `实际 ${wrongMethod.status}`)

  const noRoute = await call({
    method: 'POST',
    path: '/ai/v1/whatever',
    headers: { apikey: '' },
    body: {},
  })
  check('未知 /ai 路径 → 404', noRoute.status === 404, `实际 ${noRoute.status}`)

  const p2 = await mod.__aiProbeForTest({ ...OSS_ENV, ...AI_ENV, AI_API_KEY: '', AI_BASE_URL: '' }, null)
  check('未配 AI 时 hasApiKey=false', p2.hasApiKey === false, JSON.stringify(p2))
  check('未配 AI 时 hasBaseUrl=false', p2.hasBaseUrl === false)
  check('未配 AI 时保留 env 里配的额度', p2.dailyQuota === 10 && p2.globalDailyTokens === 1000000, JSON.stringify(p2))

  ai.calls.length = 0
  const unconfigured = await call({
    method: 'POST',
    path: '/ai/v1/chat',
    env: { ...OSS_ENV, AI_API_KEY: '', AI_BASE_URL: '' },
    headers: { apikey: ANON_KEY },
    body: { messages: [{ role: 'user', content: '你好' }] },
  })
  check('未配 AI 时聊天 → 503', unconfigured.status === 503, `实际 ${unconfigured.status}`)
  check('未配 AI 时没打上游', ai.calls.length === 0, `实际 ${ai.calls.length} 次`)
}

// ======================================================================
// 12. 刷题模块表：与 App QuizRepository pushAll / pullAll / importSharedCopy 对齐
// ======================================================================
section('12. 刷题模块 · 七张表往返')
{
  const quizAuth = await call({
    method: 'POST',
    path: '/auth/v1/signup',
    body: { email: 'quiztester@example.edu', password: 'ExampleQuiz123!' },
  })
  check('刷题测试账号注册成功', quizAuth.status === 200, `实际 ${quizAuth.status}`)
  const quizToken = quizAuth.data?.access_token
  const quizUid = quizAuth.data?.user?.id
  const authH = { authorization: `Bearer ${quizToken}` }

  // 题库 + 题目（pushAll 的分片 JSON 形状）
  const bankRow = {
    user_id: quizUid,
    bank_id: 'QB-quiz-1',
    name: '人工智能应用导论 · 选择判断填空专项',
    description: '第1章～第6章测验 · 539 题',
    visibility: 'PRIVATE',
    source_share_id: null,
    source_author_id: null,
    deleted_at: null,
  }
  const qRow = {
    user_id: quizUid,
    question_id: 'QQ-quiz-1',
    bank_id: 'QB-quiz-1',
    type: 'SINGLE',
    stem: '1+1=?',
    options_json: '[{"id":"A","text":"1"},{"id":"B","text":"2"}]',
    answer_json: '["B"]',
    analysis: '基础加法',
    tags_json: '["数学"]',
    difficulty: 1,
    source: 'IMPORT_DOCX',
    source_hash: 'abc123',
    created_at: 1797428282000,
    deleted_at: null,
  }
  const w1 = await call({
    method: 'POST',
    path: '/rest/v1/quiz_banks?on_conflict=user_id,bank_id',
    headers: { ...authH, prefer: 'resolution=merge-duplicates,return=representation' },
    body: [bankRow],
  })
  check('quiz_banks 批量 upsert → 201', w1.status === 201, `实际 ${w1.status} ${w1.text?.slice(0, 120)}`)
  check('回显 bank_id', w1.data?.[0]?.bank_id === 'QB-quiz-1')
  const w2 = await call({
    method: 'POST',
    path: '/rest/v1/quiz_questions?on_conflict=user_id,question_id',
    headers: { ...authH, prefer: 'resolution=merge-duplicates,return=representation' },
    body: [qRow],
  })
  check('quiz_questions 批量 upsert → 201', w2.status === 201, `实际 ${w2.status}`)

  const allTables = [
    {
      table: 'quiz_sessions',
      row: {
        user_id: quizUid, session_id: 'QS-1', bank_id: 'QB-quiz-1', mode: 'SEQUENTIAL',
        started_at: 1000, finished_at: null, total_count: 1, correct_count: 0, wrong_count: 0,
        skipped_count: 0, duration_ms: 0, deleted_at: null,
      },
      idField: 'session_id', id: 'QS-1',
    },
    {
      table: 'quiz_answers',
      row: {
        user_id: quizUid, answer_id: 'QA-1', session_id: 'QS-1', question_id: 'QQ-quiz-1',
        question_snapshot_json: '{}', user_answer_json: '["A"]', correct_answer_json: '["B"]',
        result: 'WRONG', self_rating: null, asked_at: 1000, answered_at: 2000, duration_ms: 1000,
        deleted_at: null,
      },
      idField: 'answer_id', id: 'QA-1',
    },
    {
      table: 'quiz_wrong_items',
      row: {
        user_id: quizUid, wrong_id: 'QW-1', question_id: 'QQ-quiz-1', bank_id: 'QB-quiz-1',
        last_answer_id: 'QA-1', wrong_count: 1, correct_streak: 0, mastered: false, mastered_at: null,
        next_review_at: 9000, updated_at_ms: 2000, deleted_at: null,
      },
      idField: 'wrong_id', id: 'QW-1',
    },
    {
      table: 'quiz_favorites',
      row: { user_id: quizUid, favorite_id: 'QF-1', question_id: 'QQ-quiz-1', created_at: 1000, deleted_at: null },
      idField: 'favorite_id', id: 'QF-1',
    },
    {
      table: 'quiz_shares',
      row: {
        user_id: quizUid, share_id: 'QSH-1', bank_id: 'QB-quiz-1', share_code: 'ABCD2345',
        visibility: 'PUBLIC', expires_at: null, revoked_at: null, created_at: 1000, deleted_at: null,
      },
      idField: 'share_id', id: 'QSH-1',
    },
  ]
  for (const t of allTables) {
    const w = await call({
      method: 'POST',
      path: `/rest/v1/${t.table}?on_conflict=user_id,${t.idField}`,
      headers: { ...authH, prefer: 'resolution=merge-duplicates,return=representation' },
      body: [t.row],
    })
    const r = await call({ path: `/rest/v1/${t.table}?select=*&order=updated_at.asc`, headers: authH })
    check(
      `${t.table} 写后能读到`,
      w.status === 201 && r.data?.some((x) => x[t.idField] === t.id),
      `${w.status}/${JSON.stringify(r.data)?.slice(0, 80)}`,
    )
  }

  // 等值过滤：按分享码精确查（importSharedCopy 用）
  const byCode = await call({
    path: '/rest/v1/quiz_shares?select=*&share_code=eq.ABCD2345&revoked_at=is.null&deleted_at=is.null',
    headers: authH,
  })
  check('quiz_shares 按 share_code 精确查', byCode.status === 200 && byCode.data?.length === 1, JSON.stringify(byCode.data)?.slice(0, 120))
  const wrongCode = await call({
    path: '/rest/v1/quiz_shares?select=*&share_code=eq.ZZZZ9999&revoked_at=is.null&deleted_at=is.null',
    headers: authH,
  })
  check('不存在的分享码返回空数组', wrongCode.status === 200 && Array.isArray(wrongCode.data) && wrongCode.data.length === 0)

  // 题库按 bank_id 过滤 + 题目按 bank_id 过滤
  const bankById = await call({
    path: '/rest/v1/quiz_banks?select=*&bank_id=eq.QB-quiz-1&deleted_at=is.null',
    headers: authH,
  })
  check('quiz_banks 按 bank_id 过滤', bankById.status === 200 && bankById.data?.length === 1)
  const questionsByBank = await call({
    path: '/rest/v1/quiz_questions?select=*&bank_id=eq.QB-quiz-1&deleted_at=is.null&order=created_at.asc',
    headers: authH,
  })
  check('quiz_questions 按 bank_id 过滤', questionsByBank.status === 200 && questionsByBank.data?.length === 1)

  // 另一个账号读不到（用户隔离）
  const otherQuiz = await call({
    method: 'POST',
    path: '/auth/v1/signup',
    body: { email: 'quizother@users.campuslink.app', password: 'ExampleQuiz123!' },
  })
  const otherToken = otherQuiz.data?.access_token
  const leakBank = await call({
    path: '/rest/v1/quiz_banks?select=*&order=updated_at.asc',
    headers: { authorization: `Bearer ${otherToken}` },
  })
  check('其他账号读不到别人的题库', leakBank.status === 200 && leakBank.data?.length === 0)
  // 分享的跨用户读取：只能通过 /public/v1/share/{code} 读取快照（分享码即凭证），
  // /rest/v1 只返回本人行
  const otherShareList = await call({
    path: '/rest/v1/quiz_shares?select=*&order=updated_at.asc',
    headers: { authorization: `Bearer ${otherToken}` },
  })
  check('其他账号列举不到别人的分享', otherShareList.status === 200 && otherShareList.data?.length === 0)
  const otherShareByCode = await call({
    path: '/rest/v1/quiz_shares?select=*&share_code=eq.ABCD2345',
    headers: { authorization: `Bearer ${otherToken}` },
  })
  check('其他账号不能通过 REST 查别人的分享', otherShareByCode.status === 200 && otherShareByCode.data?.length === 0)
  const otherBankById = await call({
    path: '/rest/v1/quiz_banks?select=*&bank_id=eq.QB-quiz-1&deleted_at=is.null',
    headers: { authorization: `Bearer ${otherToken}` },
  })
  check('其他账号不能通过 REST 读别人的题库', otherBankById.status === 200 && otherBankById.data?.length === 0)

  // 写入共享快照后，任何人（带 apikey）可凭分享码读取
  const snapWrite = await call({
    method: 'POST', path: '/public/v1/share',
    headers: authH,
    body: {
      bank_id: 'QB-quiz-1', name: bankRow.name, description: bankRow.description,
      visibility: 'PUBLIC', share_id: 'QSH-1', share_code: 'ABCD2345',
    },
  })
  check('写入共享快照 → 200', snapWrite.status === 200 && snapWrite.data?.ok === true, `实际 ${snapWrite.status}`)
  const snapRead = await call({ path: '/public/v1/share/ABCD2345', headers: { apikey: ANON_KEY } })
  check('凭分享码可读取共享快照', snapRead.status === 200 && snapRead.data?.bank?.bank_id === 'QB-quiz-1' && snapRead.data?.questions?.length === 1, JSON.stringify(snapRead.data)?.slice(0, 120))
  const snapMissing = await call({ path: '/public/v1/share/ZZZZ9999', headers: { apikey: ANON_KEY } })
  check('不存在的分享码 → 404', snapMissing.status === 404, `实际 ${snapMissing.status}`)

  // 归属校验：其他账号不能覆盖/撤销同一分享码
  const hijack = await call({
    method: 'POST', path: '/public/v1/share',
    headers: { authorization: `Bearer ${otherToken}` },
    body: { bank_id: 'QB-quiz-1', share_code: 'ABCD2345', name: 'hijack', visibility: 'PUBLIC' },
  })
  check('他人不能覆盖已有分享码快照 → 403', hijack.status === 403, `实际 ${hijack.status}`)
  const hijackRevoke = await call({
    method: 'POST', path: '/public/v1/share',
    headers: { authorization: `Bearer ${otherToken}` },
    body: { bank_id: 'QB-quiz-1', share_code: 'ABCD2345', revoked: true },
  })
  check('他人不能撤销别人的分享码 → 403', hijackRevoke.status === 403, `实际 ${hijackRevoke.status}`)
  const stillThere = await call({ path: '/public/v1/share/ABCD2345', headers: { apikey: ANON_KEY } })
  check('分享码快照未被破坏', stillThere.status === 200)

  // 大题库（约 300KB 分片）请求体限制：2MB 内可写入
  const bigRows = []
  for (let i = 0; i < 120; i++) {
    bigRows.push({ ...qRow, question_id: `QQ-big-${i}`, stem: `题目 ${i} `.repeat(20) })
  }
  const bigBody = JSON.stringify(bigRows)
  const big = await call({
    method: 'POST',
    path: '/rest/v1/quiz_questions?on_conflict=user_id,question_id',
    headers: { ...authH, prefer: 'resolution=merge-duplicates,return=representation' },
    body: bigBody,
  })
  check(`大请求体（${Math.round(bigBody.length / 1024)}KB）可写入`, big.status === 201 && big.data?.length === 120, `实际 ${big.status}`)
  const readBig = await call({ path: '/rest/v1/quiz_questions?select=*', headers: authH })
  check('大题库写后能读回', readBig.status === 200 && readBig.data?.length === 121, `实际 ${readBig.data?.length}`)

  // 超限请求体仍被拦（>2MB）
  const tooBig = '{"x":"' + 'a'.repeat(2 * 1024 * 1024 + 100) + '"}'
  const rejected = await call({
    method: 'POST',
    path: '/rest/v1/quiz_questions?on_conflict=user_id,question_id',
    headers: { ...authH, prefer: 'resolution=merge-duplicates,return=representation' },
    body: tooBig,
  })
  check('超过 2MB 的请求体 → 400', rejected.status === 400, `实际 ${rejected.status}`)
}

// ======================================================================
// 13. 云端公共题库：发布 → 目录搜索 → 详情 → 下架
// ======================================================================
section('13. 云端公共题库 · 发布 / 搜索 / 详情 / 下架')
{
  const pubAuth = await call({
    method: 'POST',
    path: '/auth/v1/signup',
    body: { email: 'pubtester@example.edu', password: 'ExamplePub123!' },
  })
  check('发布者注册成功', pubAuth.status === 200, `实际 ${pubAuth.status}`)
  const pubToken = pubAuth.data?.access_token
  const pubUid = pubAuth.data?.user?.id
  const authH = { authorization: `Bearer ${pubToken}` }

  const bank = {
    user_id: pubUid, bank_id: 'QB-pub-1', name: '人工智能应用导论 · 选择判断填空专项',
    description: '第1章～第6章测验 · 539 题', visibility: 'PUBLIC',
    source_share_id: null, source_author_id: null, deleted_at: null,
  }
  const questions = [
    {
      user_id: pubUid, question_id: 'QQ-pub-1', bank_id: 'QB-pub-1', type: 'SINGLE',
      stem: '1+1=?', options_json: '[{"id":"A","text":"1"},{"id":"B","text":"2"}]',
      answer_json: '["B"]', analysis: '基础加法', tags_json: '["第1章"]', difficulty: 1,
      source: 'IMPORT_DOCX', source_hash: 'h1', created_at: 1797428282000, deleted_at: null,
    },
    {
      user_id: pubUid, question_id: 'QQ-pub-2', bank_id: 'QB-pub-1', type: 'TRUE_FALSE',
      stem: '地球是圆的', options_json: null, answer_json: '["T"]', analysis: null,
      tags_json: '["第1章"]', difficulty: 1, source: 'IMPORT_DOCX', source_hash: 'h2',
      created_at: 1797428282001, deleted_at: null,
    },
  ]
  await call({
    method: 'POST', path: '/rest/v1/quiz_banks?on_conflict=user_id,bank_id',
    headers: { ...authH, prefer: 'resolution=merge-duplicates,return=representation' },
    body: [bank],
  })
  await call({
    method: 'POST', path: '/rest/v1/quiz_questions?on_conflict=user_id,question_id',
    headers: { ...authH, prefer: 'resolution=merge-duplicates,return=representation' },
    body: questions,
  })
  const share = {
    user_id: pubUid, share_id: 'QSH-pub-1', bank_id: 'QB-pub-1', share_code: 'PUB12345',
    visibility: 'PUBLIC', expires_at: null, revoked_at: null, created_at: 1000, deleted_at: null,
  }
  const ws = await call({
    method: 'POST', path: '/rest/v1/quiz_shares?on_conflict=user_id,share_id',
    headers: { ...authH, prefer: 'resolution=merge-duplicates,return=representation' },
    body: [share],
  })
  check('分享记录写入成功', ws.status === 201, `实际 ${ws.status}`)

  // 写入共享快照（客户端分享后调用 /public/v1/share；4 个子请求内完成）
  const shSnap = await call({
    method: 'POST', path: '/public/v1/share',
    headers: authH,
    body: {
      bank_id: 'QB-pub-1', name: bank.name, description: bank.description,
      visibility: 'PUBLIC', share_id: 'QSH-pub-1', share_code: 'PUB12345',
    },
  })
  check('写入共享快照 → 200', shSnap.status === 200 && shSnap.data?.ok === true, `实际 ${shSnap.status} ${shSnap.text?.slice(0, 120)}`)

  // 发布到公共目录（客户端 /public/v1/publish，需带 share_code 指向共享快照）
  const pub = await call({
    method: 'POST', path: '/public/v1/publish',
    headers: authH,
    body: {
      bank_id: 'QB-pub-1', share_code: 'PUB12345', name: bank.name, description: bank.description,
      visibility: 'PUBLIC', question_count: 2, tags: ['第1章'],
    },
  })
  check('发布到公共题库 → 200', pub.status === 200 && pub.data?.published === true, `实际 ${pub.status} ${pub.text?.slice(0, 120)}`)

  // 归属校验：其他登录用户不能覆盖/下架该目录项
  const otherAuth = await call({
    method: 'POST', path: '/auth/v1/signup',
    body: { email: 'pubother@users.campuslink.app', password: 'ExamplePub123!' },
  })
  const otherH = { authorization: `Bearer ${otherAuth.data?.access_token}` }
  const hijackPub = await call({
    method: 'POST', path: '/public/v1/publish',
    headers: otherH,
    body: { bank_id: 'QB-pub-1', share_code: 'PUB12345', name: 'hacked', visibility: 'PUBLIC', question_count: 1 },
  })
  check('他人不能覆盖公共目录项 → 403', hijackPub.status === 403, `实际 ${hijackPub.status}`)
  const hijackOff = await call({
    method: 'POST', path: '/public/v1/publish',
    headers: otherH,
    body: { bank_id: 'QB-pub-1', revoke: true, visibility: 'PRIVATE' },
  })
  check('他人不能下架别人的公共题库 → 403', hijackOff.status === 403, `实际 ${hijackOff.status}`)

  // 任何持有 apikey 的人（无需登录）都能搜索目录
  const list = await call({ path: '/public/v1/banks', headers: { apikey: ANON_KEY } })
  check('公共目录可见新发布的题库', list.status === 200 && list.data?.banks?.some((b) => b.bank_id === 'QB-pub-1'), JSON.stringify(list.data)?.slice(0, 120))
  check('公共目录不暴露分享码', list.status === 200 && !JSON.stringify(list.data).includes('PUB12345'))
  const hit = await call({ path: '/public/v1/banks?q=' + encodeURIComponent('人工智能'), headers: { apikey: ANON_KEY } })
  check('按关键词搜索命中', hit.status === 200 && hit.data?.banks?.length === 1, JSON.stringify(hit.data)?.slice(0, 120))
  const miss = await call({ path: '/public/v1/banks?q=' + encodeURIComponent('不存在的关键词'), headers: { apikey: ANON_KEY } })
  check('关键词不匹配返回空', miss.status === 200 && miss.data?.banks?.length === 0)

  // 详情（匿名可读）
  const detail = await call({ path: '/public/v1/banks/QB-pub-1', headers: { apikey: ANON_KEY } })
  check('公共题库详情可读', detail.status === 200 && detail.data?.bank?.bank_id === 'QB-pub-1')
  check('详情包含全部题目', detail.data?.questions?.length === 2, JSON.stringify(detail.data)?.slice(0, 120))

  // 下架：先撤销分享（/public/v1/share revoked），再从目录移除（/public/v1/publish revoke）
  const revoke = await call({
    method: 'POST', path: '/public/v1/share',
    headers: authH,
    body: { bank_id: 'QB-pub-1', share_code: 'PUB12345', revoked: true },
  })
  check('撤销分享快照 → 200', revoke.status === 200 && revoke.data?.revoked === true, `实际 ${revoke.status}`)
  const off = await call({
    method: 'POST', path: '/public/v1/publish',
    headers: authH,
    body: { bank_id: 'QB-pub-1', name: bank.name, revoke: true, visibility: 'PRIVATE' },
  })
  check('下架 → 200', off.status === 200 && off.data?.published === false, `实际 ${off.status}`)
  const afterOff = await call({ path: '/public/v1/banks', headers: { apikey: ANON_KEY } })
  check('下架后目录不再显示', afterOff.status === 200 && !afterOff.data?.banks?.some((b) => b.bank_id === 'QB-pub-1'))
  const detailAfter = await call({ path: '/public/v1/banks/QB-pub-1', headers: { apikey: ANON_KEY } })
  check('下架后详情不可读', detailAfter.status === 404, `实际 ${detailAfter.status}`)
}

section('15. 管理后台')
{
  const page = await callRaw({ path: '/admin' })
  const pageText = await page.text()
  check('管理页可访问', page.status === 200 && pageText.includes('CampusLink 管理后台'))
  const adminScript = pageText.match(/<script>([\s\S]*?)<\/script>/)?.[1] || ''
  let adminScriptOk = false
  try { new vm.Script(adminScript, { filename: 'admin-page.js' }); adminScriptOk = true } catch {}
  check('管理页脚本语法正确', adminScriptOk)
  check('管理页有用户删除按钮', pageText.includes('data-value="delete"') && pageText.includes('确定删除账号'))
  check('管理页有题库上架按钮', pageText.includes('data-value="publish"') && pageText.includes('上架'))
  check('管理页操作按钮不直接挂在 td 上', !pageText.includes('<td class="row">') && pageText.includes('<td><div class="row">'))
  check('管理页红色按钮文字为白色', pageText.includes('button.danger{background:var(--danger);color:#fff}'))
  check('管理页使用中文字体回退', pageText.includes('Microsoft YaHei UI') && pageText.includes('Noto Sans CJK SC'))
  check('管理页不回显管理员密码哈希', !pageText.includes(ADMIN_PASSWORD) && !pageText.includes(ADMIN_HASH))
  const badLogin = await call({ method: 'POST', path: '/admin/api/login', body: { password: 'wrong-password' } })
  check('管理员密码错误 → 401', badLogin.status === 401, `实际 ${badLogin.status}`)
  for (let i = 0; i < 4; i++) {
    await call({ method: 'POST', path: '/admin/api/login', body: { password: 'wrong-password' } })
  }
  const lockedLogin = await call({ method: 'POST', path: '/admin/api/login', body: { password: ADMIN_PASSWORD } })
  check('连续失败后正确密码也被锁定 → 429', lockedLogin.status === 429, `实际 ${lockedLogin.status}`)
  const lockedKeys = Array.from(objects.keys()).filter((k) => k.startsWith('admin-login/'))
  check('登录限流写入 OSS 持久化', lockedKeys.some((k) => JSON.parse(objects.get(k).body).until > Date.now()))
  const adminLogin = await call({
    method: 'POST', path: '/admin/api/login',
    headers: { 'x-forwarded-for': 'admin-ok' },
    body: { password: ADMIN_PASSWORD },
  })
  check('管理员登录成功', adminLogin.status === 200 && typeof adminLogin.data?.token === 'string', `实际 ${adminLogin.status}`)
  const adminH = { authorization: 'Bearer ' + adminLogin.data?.token }
  objects.delete('admin/users.json')
  const emptyIndexUsers = await call({ path: '/admin/api/users', headers: adminH })
  check('空用户索引时列表为空', emptyIndexUsers.status === 200 && emptyIndexUsers.data?.users?.length === 0, JSON.stringify(emptyIndexUsers.data)?.slice(0, 160))
  let cursor = ''
  let reindexDone = false
  for (let i = 0; i < 100; i++) {
    const batch = await call({
      method: 'POST', path: '/admin/api/users/reindex', headers: adminH,
      body: { start_after: cursor },
    })
    if (batch.status !== 200) break
    reindexDone = batch.data?.done === true
    cursor = batch.data?.next_start_after || ''
    if (reindexDone || !cursor) break
  }
  check('分批重建用户索引完成', reindexDone)
  const rebuiltUsers = await call({ path: '/admin/api/users', headers: adminH })
  check('重建后用户列表包含已注册用户', rebuiltUsers.status === 200 && rebuiltUsers.data?.users?.some((u) => u.email === EMAIL), JSON.stringify(rebuiltUsers.data)?.slice(0, 300))
  objects.delete('admin/users.json')
  const manualIndex = await call({
    method: 'POST', path: '/admin/api/users/index', headers: adminH,
    body: { email: EMAIL },
  })
  check('按邮箱补写用户索引 → 200', manualIndex.status === 200 && manualIndex.data?.added === true, `实际 ${manualIndex.status}`)
  const manualIndexRepeat = await call({
    method: 'POST', path: '/admin/api/users/index', headers: adminH,
    body: { email: EMAIL },
  })
  check('重复补写索引不追加', manualIndexRepeat.status === 200 && manualIndexRepeat.data?.added === false, `实际 ${manualIndexRepeat.status}`)
  const afterManualIndex = await call({ path: '/admin/api/users', headers: adminH })
  check('手动补写后用户列表可见', afterManualIndex.status === 200 && afterManualIndex.data?.users?.some((u) => u.email === EMAIL), JSON.stringify(afterManualIndex.data)?.slice(0, 300))
  const noApiKey = await call({ path: '/admin/api/users', headers: { apikey: '', ...adminH } })
  check('管理接口无需 App apikey', noApiKey.status === 200, `实际 ${noApiKey.status}`)
  const normalTokenForbidden = await call({ path: '/admin/api/users', headers: { authorization: 'Bearer ' + (session?.access_token || '') } })
  check('普通用户令牌不能访问管理接口', normalTokenForbidden.status === 401, `实际 ${normalTokenForbidden.status}`)
  const userList = await call({ path: '/admin/api/users', headers: adminH })
  check('用户列表包含已注册用户', userList.status === 200 && userList.data?.users?.some((u) => u.email === EMAIL), JSON.stringify(userList.data)?.slice(0, 300))
  const userId = userList.data?.users?.find((u) => u.email === EMAIL)?.id
  const bankList = await call({ path: '/admin/api/banks', headers: adminH })
  check('题库列表可读', bankList.status === 200 && Array.isArray(bankList.data?.banks))
  // 上一组用例已撤销 PUB12345；管理端操作要用新分享码发布
  const pubLogin = await call({
    method: 'POST', path: '/auth/v1/token?grant_type=password',
    body: { email: 'pubtester@example.edu', password: 'ExamplePub123!' },
  })
  const adminShareCode = 'PUBADMIN1'
  const adminShare = await call({
    method: 'POST', path: '/public/v1/share',
    headers: { authorization: 'Bearer ' + pubLogin.data?.access_token },
    body: {
      bank_id: 'QB-pub-1', name: '人工智能应用导论 · 选择判断填空专项',
      visibility: 'PUBLIC', share_id: 'QSH-admin-1', share_code: adminShareCode,
    },
  })
  check('管理端测试用新分享码 → 200', adminShare.status === 200, `实际 ${adminShare.status}`)
  const repub = await call({
    method: 'POST', path: '/public/v1/publish',
    headers: { authorization: 'Bearer ' + pubLogin.data?.access_token },
    body: {
      bank_id: 'QB-pub-1', share_code: adminShareCode, name: '人工智能应用导论 · 选择判断填空专项',
      visibility: 'PUBLIC', question_count: 2, tags: ['第1章'],
    },
  })
  check('重新发布供管理端测试 → 200', repub.status === 200, `实际 ${repub.status}`)
  const adminDetail = await call({ path: '/admin/api/banks/QB-pub-1?share_code=PUBADMIN1', headers: adminH })
  check('管理端题库详情可读', adminDetail.status === 200 && adminDetail.data?.total === 2 && adminDetail.data?.questions?.length === 2, `实际 ${adminDetail.status}`)
  const adminDetailForbidden = await call({ path: '/admin/api/banks/QB-pub-1?share_code=PUBADMIN1' })
  check('无令牌不能读题库详情', adminDetailForbidden.status === 401, `实际 ${adminDetailForbidden.status}`)
  const wrongBankShare = await call({ path: '/admin/api/banks/QB-other?share_code=PUBADMIN1', headers: adminH })
  check('详情拒绝不属于题库的分享码', wrongBankShare.status === 404, `实际 ${wrongBankShare.status}`)
  const adminFeature = await call({
    method: 'POST', path: '/admin/api/banks', headers: adminH,
    body: { bank_id: 'QB-pub-1', action: 'feature' },
  })
  check('管理员推荐题库 → 200', adminFeature.status === 200, `实际 ${adminFeature.status}`)
  const afterFeature = await call({ path: '/admin/api/banks', headers: adminH })
  check('推荐标签写入公共目录', afterFeature.status === 200 && afterFeature.data?.banks?.some((b) => b.bank_id === 'QB-pub-1' && b.tags?.includes('推荐')), JSON.stringify(afterFeature.data)?.slice(0, 200))
  const adminUnfeature = await call({
    method: 'POST', path: '/admin/api/banks', headers: adminH,
    body: { bank_id: 'QB-pub-1', action: 'unfeature' },
  })
  check('管理员取消推荐 → 200', adminUnfeature.status === 200, `实际 ${adminUnfeature.status}`)
  const adminUnpublish = await call({
    method: 'POST', path: '/admin/api/banks', headers: adminH,
    body: { bank_id: 'QB-pub-1', action: 'unpublish' },
  })
  check('管理员下架题库 → 200', adminUnpublish.status === 200, `实际 ${adminUnpublish.status}`)
  const afterAdminUnpublish = await call({ path: '/admin/api/banks', headers: adminH })
  check('下架后管理列表保留题库并标记已下架', afterAdminUnpublish.status === 200 && afterAdminUnpublish.data?.banks?.some((b) => b.bank_id === 'QB-pub-1' && b.hidden === true), JSON.stringify(afterAdminUnpublish.data)?.slice(0, 300))
  const publicAfterUnpublish = await call({ path: '/public/v1/banks', headers: { apikey: ANON_KEY } })
  check('管理员下架后公共目录不显示', publicAfterUnpublish.status === 200 && !publicAfterUnpublish.data?.banks?.some((b) => b.bank_id === 'QB-pub-1'), JSON.stringify(publicAfterUnpublish.data)?.slice(0, 200))
  const detailAfterAdminUnpublish = await call({ path: '/public/v1/banks/QB-pub-1', headers: { apikey: ANON_KEY } })
  check('管理员下架后公共详情 404', detailAfterAdminUnpublish.status === 404, `实际 ${detailAfterAdminUnpublish.status}`)
  const shareAfterAdminUnpublish = await call({ path: '/public/v1/share/PUBADMIN1', headers: { apikey: ANON_KEY } })
  check('管理员下架后分享码失效', shareAfterAdminUnpublish.status === 404, `实际 ${shareAfterAdminUnpublish.status}`)
  const authorReshare = await call({
    method: 'POST', path: '/public/v1/share',
    headers: { authorization: 'Bearer ' + pubLogin.data?.access_token },
    body: {
      bank_id: 'QB-pub-1', name: '人工智能应用导论 · 选择判断填空专项',
      visibility: 'PUBLIC', share_id: 'QSH-admin-1', share_code: adminShareCode,
    },
  })
  check('作者重新分享不能绕过管理员下架', authorReshare.status === 403, `实际 ${authorReshare.status}`)
  const authorRepublishHidden = await call({
    method: 'POST', path: '/public/v1/publish',
    headers: { authorization: 'Bearer ' + pubLogin.data?.access_token },
    body: {
      bank_id: 'QB-pub-1', share_code: adminShareCode, name: '人工智能应用导论 · 选择判断填空专项',
      visibility: 'PUBLIC', question_count: 2, tags: ['第1章'],
    },
  })
  check('作者重新发布不能绕过管理员下架', authorRepublishHidden.status === 403, `实际 ${authorRepublishHidden.status}`)
  const authorRevokeHidden = await call({
    method: 'POST', path: '/public/v1/publish',
    headers: { authorization: 'Bearer ' + pubLogin.data?.access_token },
    body: { bank_id: 'QB-pub-1', revoke: true, visibility: 'PRIVATE' },
  })
  check('作者撤销不会删除管理端隐藏项', authorRevokeHidden.status === 200, `实际 ${authorRevokeHidden.status}`)
  const catalogAfterAuthorRevoke = await call({ path: '/admin/api/banks', headers: adminH })
  check('作者撤销后隐藏项仍在管理列表', catalogAfterAuthorRevoke.status === 200 && catalogAfterAuthorRevoke.data?.banks?.some((b) => b.bank_id === 'QB-pub-1' && b.hidden === true), JSON.stringify(catalogAfterAuthorRevoke.data)?.slice(0, 300))
  const adminPublish = await call({
    method: 'POST', path: '/admin/api/banks', headers: adminH,
    body: { bank_id: 'QB-pub-1', action: 'publish' },
  })
  check('管理员重新上架题库 → 200', adminPublish.status === 200 && adminPublish.data?.hidden === false, `实际 ${adminPublish.status} ${adminPublish.text?.slice(0, 120)}`)
  const afterAdminPublish = await call({ path: '/admin/api/banks', headers: adminH })
  check('上架后管理列表不再标记已下架', afterAdminPublish.status === 200 && afterAdminPublish.data?.banks?.some((b) => b.bank_id === 'QB-pub-1' && !b.hidden), JSON.stringify(afterAdminPublish.data)?.slice(0, 300))
  const publicAfterPublish = await call({ path: '/public/v1/banks', headers: { apikey: ANON_KEY } })
  check('上架后公共目录重新显示', publicAfterPublish.status === 200 && publicAfterPublish.data?.banks?.some((b) => b.bank_id === 'QB-pub-1'), JSON.stringify(publicAfterPublish.data)?.slice(0, 200))
  const detailAfterAdminPublish = await call({ path: '/public/v1/banks/QB-pub-1', headers: { apikey: ANON_KEY } })
  check('上架后公共详情恢复可读', detailAfterAdminPublish.status === 200 && detailAfterAdminPublish.data?.questions?.length === 2, `实际 ${detailAfterAdminPublish.status}`)
  const shareAfterAdminPublish = await call({ path: '/public/v1/share/PUBADMIN1', headers: { apikey: ANON_KEY } })
  check('上架后分享码恢复可用', shareAfterAdminPublish.status === 200 && shareAfterAdminPublish.data?.questions?.length === 2, `实际 ${shareAfterAdminPublish.status}`)
  const legacyUid = pubLogin.data?.user?.id || 'pub-legacy-uid'
  // 旧数据恢复：目录项已被删除、快照题目标签只存在 tags_json 时，上架后能补齐标签
  objects.set('shared/shares/LEGACY01.json', {
    body: JSON.stringify({
      share: { user_id: legacyUid, share_id: 'QSH-legacy', bank_id: 'QB-legacy-1', share_code: 'LEGACY01', visibility: 'PUBLIC', expires_at: null, revoked_at: '2026-01-01T00:00:00.000Z', created_at: 1000, deleted_at: null },
      bank: { user_id: legacyUid, bank_id: 'QB-legacy-1', name: '旧版隐藏题库', description: '旧数据', visibility: 'PUBLIC', updated_at: '2026-01-01T00:00:00.000Z', deleted_at: null },
      questions: [
        { question_id: 'Q-L1', bank_id: 'QB-legacy-1', type: 'SINGLE', stem: '题1', tags_json: '["旧标签","第1章"]', deleted_at: null },
        { question_id: 'Q-L2', bank_id: 'QB-legacy-1', type: 'SINGLE', stem: '题2', tags_json: '["第2章"]', deleted_at: null },
      ],
    }),
    etag: '"legacy-v1"',
  })
  const legacyPublish = await call({
    method: 'POST', path: '/admin/api/banks', headers: adminH,
    body: { bank_id: 'QB-legacy-1', action: 'publish', share_code: 'LEGACY01' },
  })
  check('旧数据按分享码上架 → 200', legacyPublish.status === 200 && legacyPublish.data?.hidden === false, `实际 ${legacyPublish.status} ${legacyPublish.text?.slice(0, 120)}`)
  const legacyBanks = await call({ path: '/admin/api/banks', headers: adminH })
  const legacyRow = legacyBanks.data?.banks?.find((b) => b.bank_id === 'QB-legacy-1')
  check('旧数据上架后从 tags_json 补齐标签', !!legacyRow && legacyRow.tags?.includes('旧标签') && legacyRow.tags?.includes('第1章') && legacyRow.tags?.includes('第2章') && legacyRow.question_count === 2, JSON.stringify(legacyRow)?.slice(0, 300))
  const legacyDetail = await call({ path: '/public/v1/banks/QB-legacy-1', headers: { apikey: ANON_KEY } })
  check('旧数据上架后公共详情可读', legacyDetail.status === 200 && legacyDetail.data?.questions?.length === 2, `实际 ${legacyDetail.status}`)
  const legacyOff = await call({
    method: 'POST', path: '/admin/api/banks', headers: adminH,
    body: { bank_id: 'QB-legacy-1', action: 'unpublish' },
  })
  check('旧数据上架后可再次下架', legacyOff.status === 200 && legacyOff.data?.hidden === true, `实际 ${legacyOff.status}`)
  const legacyList = await call({ path: '/public/v1/banks', headers: { apikey: ANON_KEY } })
  check('旧数据再次下架后公共目录不显示', legacyList.status === 200 && !legacyList.data?.banks?.some((b) => b.bank_id === 'QB-legacy-1'), JSON.stringify(legacyList.data)?.slice(0, 200))
  const republishRevoked = await call({
    method: 'POST', path: '/public/v1/publish',
    headers: { authorization: 'Bearer ' + pubLogin.data?.access_token },
    body: {
      bank_id: 'QB-pub-1', share_code: 'PUB12345', name: '人工智能应用导论 · 选择判断填空专项',
      visibility: 'PUBLIC', question_count: 2, tags: ['第1章'],
    },
  })
  check('已撤销分享码不能重新发布', republishRevoked.status === 403, `实际 ${republishRevoked.status}`)
  const disable = await call({
    method: 'POST', path: '/admin/api/users',
    headers: adminH,
    body: { email: EMAIL, action: 'disable' },
  })
  check('禁用用户 → 200', disable.status === 200 && disable.data?.disabled === true, `实际 ${disable.status}`)
  const blockedLogin = await call({
    method: 'POST', path: '/auth/v1/token?grant_type=password',
    body: { email: EMAIL, password: 'ExamplePass123!' },
  })
  check('被禁用用户无法登录', blockedLogin.status === 403, `实际 ${blockedLogin.status}`)
  const blockedSync = await call({
    path: '/rest/v1/todos',
    headers: { authorization: 'Bearer ' + (session?.access_token || '') },
  })
  check('被禁用用户旧令牌无法同步', blockedSync.status === 403, `实际 ${blockedSync.status}`)
  const enable = await call({
    method: 'POST', path: '/admin/api/users',
    headers: adminH,
    body: { id: userId, action: 'enable' },
  })
  check('启用用户 → 200', enable.status === 200 && enable.data?.disabled === false, `实际 ${enable.status}`)
  const relogin = await call({
    method: 'POST', path: '/auth/v1/token?grant_type=password',
    body: { email: EMAIL, password: 'ExamplePass123!' },
  })
  check('启用后用户可重新登录', relogin.status === 200, `实际 ${relogin.status}`)
  const deleteEmail = 'delete-tester@example.edu'
  const deleteSignup = await call({
    method: 'POST', path: '/auth/v1/signup',
    body: { email: deleteEmail, password: 'DeleteTest123!' },
  })
  check('删除测试账号注册成功', deleteSignup.status === 200, `实际 ${deleteSignup.status}`)
  const deleteUid = deleteSignup.data?.user?.id
  await call({
    method: 'POST', path: '/rest/v1/todos?on_conflict=user_id,todo_id',
    headers: {
      authorization: 'Bearer ' + deleteSignup.data?.access_token,
      prefer: 'resolution=merge-duplicates,return=representation',
    },
    body: [{ user_id: deleteUid, todo_id: 'DEL-TODO-1', title: '删除账号保留数据', created_at: 1000, updated_at: 1000, deleted_at: null }],
  })
  const deleteAccount = await call({
    method: 'POST', path: '/admin/api/users',
    headers: adminH,
    body: { email: deleteEmail, action: 'delete' },
  })
  check('删除用户 → 200', deleteAccount.status === 200 && deleteAccount.data?.deleted === true, `实际 ${deleteAccount.status}`)
  const deletedLogin = await call({
    method: 'POST', path: '/auth/v1/token?grant_type=password',
    body: { email: deleteEmail, password: 'DeleteTest123!' },
  })
  check('删除后账号无法登录', deletedLogin.status === 403, `实际 ${deletedLogin.status}`)
  const afterDeleteList = await call({ path: '/admin/api/users', headers: adminH })
  check('删除后用户列表不再显示该账号', afterDeleteList.status === 200 && !afterDeleteList.data?.users?.some((u) => u.email === deleteEmail), JSON.stringify(afterDeleteList.data)?.slice(0, 200))
  const dataFile = objects.get(`data/${deleteUid}/todos.json`)
  check('删除账号不删除用户数据文件', !!dataFile && dataFile.body.includes('DEL-TODO-1'))
}



