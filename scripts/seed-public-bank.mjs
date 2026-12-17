#!/usr/bin/env node
/**
 * 把题库 JSON 导入到云端「公共题库」（走与 App 相同的边缘函数协议）。
 *
 * 用法（Node 18+）：
 *   node scripts/seed-public-bank.mjs \
 *     --base https://api.example.edu \
 *     --anon-key <SUPABASE_ANON_KEY> \
 *     --file docs/题库数据/人工智能应用导论_选择判断填空专项_539题.json \
 *     --email seed-admin@example.edu --password <至少 8 位>
 *
 * 行为：
 *   1. 注册（已存在则登录）一个发布账号；账号只用于托管公共题库，可用任意邮箱；
 *   2. 把题库与题目分批 upsert 到 quiz_banks / quiz_questions（每批约 120 题）；
 *   3. 创建分享记录（quiz_shares，触发服务端写共享快照）；
 *   4. 调用 /public/v1/publish 把题库写进公共目录（可按名称/标签搜索）。
 *
 * 幂等：同一 bankId 重复执行会覆盖题目与目录项，不会产生重复题库。
 * 下架：把 --unpublish 加上即可从公共目录移除。
 */
import fs from 'node:fs'

function arg(name, fallback) {
  const i = process.argv.indexOf(`--${name}`)
  return i >= 0 && i + 1 < process.argv.length ? process.argv[i + 1] : fallback
}
const flag = (name) => process.argv.includes(`--${name}`)

const BASE = String(arg('base', '')).replace(/\/+$/, '')
const ANON = arg('anon-key', '')
const FILE = arg('file', '')
const EMAIL = String(arg('email', 'seed-admin@example.edu')).toLowerCase()
const PASSWORD = arg('password', '')
const UNPUBLISH = flag('unpublish')

if (!BASE || !ANON || !FILE) {
  console.error('缺少参数：--base <url> --anon-key <key> --file <题库.json>')
  process.exit(1)
}

async function req(method, path, { token, body, headers = {} } = {}) {
  const h = { apikey: ANON, ...headers }
  if (token) h.authorization = `Bearer ${token}`
  if (body !== undefined) h['content-type'] = 'application/json'
  const res = await fetch(`${BASE}${path}`, {
    method,
    headers: h,
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  const text = await res.text()
  let data = null
  try { data = text ? JSON.parse(text) : null } catch { data = text }
  return { status: res.status, data, text }
}

async function ensureAccount() {
  let r = await req('POST', '/auth/v1/signup', { body: { email: EMAIL, password: PASSWORD } })
  if (r.status === 200 && r.data?.access_token) return r.data
  r = await req('POST', '/auth/v1/token?grant_type=password', { body: { email: EMAIL, password: PASSWORD } })
  if (r.status === 200 && r.data?.access_token) return r.data
  throw new Error(`登录/注册失败：${r.status} ${r.text?.slice(0, 200)}`)
}

function shareCodeFor(bankId) {
  // 固定码，便于重复执行时保持同一分享记录
  let h = 2166136261
  for (const ch of bankId) {
    h ^= ch.codePointAt(0)
    h = Math.imul(h, 16777619)
  }
  const chars = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'
  let n = h >>> 0
  let out = ''
  for (let i = 0; i < 8; i++) {
    out += chars[n % chars.length]
    n = Math.floor(n / chars.length) + 7919 * (i + 1)
  }
  return out
}

async function main() {
  const asset = JSON.parse(fs.readFileSync(FILE, 'utf8'))
  const bankId = String(asset.bankId || `QB-PUBLIC-${Date.now()}`)
  const questions = Array.isArray(asset.questions) ? asset.questions : []
  if (!questions.length) throw new Error('题库文件里没有题目')

  const session = await ensureAccount()
  const token = session.access_token
  const uid = session.user.id
  console.log(`[seed] 账号 ${EMAIL}（${uid}）`)

  const shareId = `QSH-SEED-${bankId}`
  const shareCode = shareCodeFor(bankId)

  if (UNPUBLISH) {
    let r = await req('POST', '/public/v1/share', {
      token,
      body: { bank_id: bankId, share_code: shareCode, revoked: true },
    })
    console.log(`[seed] 撤销分享快照：${r.status} ${r.text?.slice(0, 160)}`)
    r = await req('POST', '/public/v1/publish', {
      token,
      body: { bank_id: bankId, name: asset.name, revoke: true, visibility: 'PRIVATE' },
    })
    console.log(`[seed] 下架：${r.status} ${r.text?.slice(0, 160)}`)
    return
  }

  // 1) 题库
  const now = Date.now()
  const bankRow = {
    user_id: uid,
    bank_id: bankId,
    name: String(asset.name || '公共题库'),
    description: asset.description || null,
    visibility: 'PUBLIC',
    source_share_id: null,
    source_author_id: null,
    deleted_at: null,
  }
  let r = await req('POST', '/rest/v1/quiz_banks?on_conflict=user_id,bank_id', {
    token,
    headers: { prefer: 'resolution=merge-duplicates,return=representation' },
    body: [bankRow],
  })
  if (r.status !== 201) throw new Error(`写题库失败：${r.status} ${r.text?.slice(0, 200)}`)
  console.log(`[seed] 题库已写入：${bankRow.name}`)

  // 2) 题目（分批，每批 120 题，单批约 60-80KB）
  const rows = questions.map((q, i) => ({
    user_id: uid,
    question_id: `QQ-SEED-${bankId.slice(-8)}-${String(i + 1).padStart(4, '0')}`,
    bank_id: bankId,
    type: q.type,
    stem: q.stem,
    options_json: q.options && q.options.length ? JSON.stringify(q.options) : null,
    answer_json: JSON.stringify(q.answers || []),
    analysis: q.analysis || null,
    tags_json: q.tags && q.tags.length ? JSON.stringify(q.tags) : null,
    difficulty: q.difficulty || 2,
    source: 'PUBLIC_SEED',
    source_hash: `seed-${i + 1}`,
    created_at: now + i,
    deleted_at: null,
  }))
  const CHUNK = 120
  for (let i = 0; i < rows.length; i += CHUNK) {
    const chunk = rows.slice(i, i + CHUNK)
    r = await req('POST', '/rest/v1/quiz_questions?on_conflict=user_id,question_id', {
      token,
      headers: { prefer: 'resolution=merge-duplicates,return=representation' },
      body: chunk,
    })
    if (r.status !== 201) throw new Error(`写题目失败（第 ${i + 1} 题起）：${r.status} ${r.text?.slice(0, 200)}`)
    console.log(`[seed] 题目 ${i + chunk.length}/${rows.length}`)
  }

  // 3) 分享记录
  r = await req('POST', '/rest/v1/quiz_shares?on_conflict=user_id,share_id', {
    token,
    headers: { prefer: 'resolution=merge-duplicates,return=representation' },
    body: [{
      user_id: uid,
      share_id: shareId,
      bank_id: bankId,
      share_code: shareCode,
      visibility: 'PUBLIC',
      expires_at: null,
      revoked_at: null,
      created_at: now,
      deleted_at: null,
    }],
  })
  if (r.status !== 201) throw new Error(`写分享失败：${r.status} ${r.text?.slice(0, 200)}`)

  // 4) 写入共享快照（/public/v1/share：题目快照 + 分享码索引）
  r = await req('POST', '/public/v1/share', {
    token,
    body: {
      bank_id: bankId,
      name: bankRow.name,
      description: bankRow.description,
      visibility: 'PUBLIC',
      share_id: shareId,
      share_code: shareCode,
    },
  })
  if (r.status !== 200) throw new Error(`写共享快照失败：${r.status} ${r.text?.slice(0, 200)}`)
  console.log(`[seed] 共享快照已写入：${r.text}`)

  // 5) 发布到公共目录（/public/v1/publish：目录项元信息 + 指向共享快照的 share_code）
  const tags = [...new Set(questions.flatMap((q) => q.tags || []))].slice(0, 8)
  r = await req('POST', '/public/v1/publish', {
    token,
    body: {
      bank_id: bankId,
      share_code: shareCode,
      name: bankRow.name,
      description: bankRow.description,
      visibility: 'PUBLIC',
      question_count: rows.length,
      tags,
    },
  })
  if (r.status !== 200) throw new Error(`发布到公共题库失败：${r.status} ${r.text?.slice(0, 200)}`)
  console.log(`[seed] 已发布到公共题库：${r.text}`)

  // 6) 自检：匿名目录搜索 + 详情
  const check = await req('GET', `/public/v1/banks?q=${encodeURIComponent(bankRow.name.slice(0, 6))}`)
  console.log(`[seed] 目录自检：${check.status} ${check.text?.slice(0, 160)}`)
  const detail = await req('GET', `/public/v1/banks/${encodeURIComponent(bankId)}`)
  if (detail.status === 200) {
    const d = typeof detail.data === 'object' ? detail.data : JSON.parse(detail.text)
    console.log(`[seed] 详情自检：${d.questions?.length ?? 0} 题`)
  } else {
    console.log(`[seed] 详情自检失败：${detail.status} ${detail.text?.slice(0, 120)}`)
  }
}

main().catch((e) => {
  console.error('[seed] 失败：', e.message || e)
  process.exit(1)
})
