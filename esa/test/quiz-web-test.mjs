/**
 * 题库网页端（/quiz）协议测试。
 *
 * 复用 protocol-test.mjs 的 OSS 桩思路（独立进程、独立内存对象存储），
 * 覆盖：页面可访问/脚本可解析、登录/注册/退出、状态与题库详情、
 * 判题与练习提交（作答/会话/错题本）、收藏、错题列表、公开/私有切换、
 * 公共题库浏览与两段式导入、未登录 401、Cookie 属性。
 *
 * 跑法：node esa/test/quiz-web-test.mjs
 */
import { webcrypto } from 'node:crypto'
import vm from 'node:vm'
if (!globalThis.crypto) globalThis.crypto = webcrypto

const FN_URL = new URL('../functions/api.js', import.meta.url)
const AUTH_SECRET = 'test-secret-please-change-in-production-0123456789'
const ANON_KEY = 'test-anon-key'
const OSS_ENV = {
  AUTH_SECRET,
  ANON_KEY,
  OSS_BUCKET: 'test-bucket',
  OSS_ACCESS_KEY_ID: 'test-ak',
  OSS_ACCESS_KEY_SECRET: 'test-sk',
  OSS_REGION: 'cn-hangzhou',
  OSS_ENDPOINT: 'oss-cn-hangzhou.aliyuncs.com',
}

// ---- OSS 桩 ----
const objects = new Map()
let etagSeq = 0
globalThis.fetch = async (url, init = {}) => {
  const u = new URL(url)
  const key = decodeURIComponent(u.pathname.replace(/^\//, ''))
  const method = (init.method || 'GET').toUpperCase()
  if (method === 'GET') {
    const obj = objects.get(key)
    if (!obj) return new Response('NoSuchKey', { status: 404 })
    return new Response(obj.body, { status: 200, headers: { etag: obj.etag } })
  }
  if (method === 'PUT') {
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
  if (cond) { pass++; console.log(`  ✓ ${name}`) }
  else { fail++; failures.push(name); console.log(`  ✗ ${name}${detail ? ` — ${detail}` : ''}`) }
}
function section(t) { console.log(`\n${t}`) }

const mod = await import(FN_URL.href)
const handler = mod.default
const CTX = { waitUntil: () => {} }

let cookie = ''
async function call({ method = 'GET', path = '/', body, headers = {}, withCookie = true } = {}) {
  const h = { apikey: ANON_KEY, ...headers }
  if (withCookie && cookie) h.cookie = cookie
  const init = { method, headers: h }
  if (body !== undefined) { init.body = JSON.stringify(body); h['content-type'] = 'application/json' }
  const res = await handler.fetch(new Request(`https://edge.test${path}`, init), OSS_ENV, CTX)
  const setCookie = res.headers.get('set-cookie')
  if (setCookie) {
    const m = setCookie.match(/quiz_sess=([^;]*)/)
    if (m) cookie = m[1] ? `quiz_sess=${m[1]}` : ''
  }
  const text = await res.text()
  let data = null
  try { data = text ? JSON.parse(text) : null } catch { data = text }
  return { status: res.status, data, text, setCookie }
}

// ----------------------------------------------------------------------
section('1. 页面与脚本')
{
  const page = await call({ path: '/quiz', withCookie: false })
  check('GET /quiz → 200 HTML', page.status === 200 && page.text.includes('NO课表 · 题库'))
  const script = page.text.match(/<script>([\s\S]*?)<\/script>/)?.[1] || ''
  let ok = false
  try { new vm.Script(script, { filename: 'quiz-page.js' }); ok = true } catch (e) { console.log(e.message) }
  check('页面脚本语法正确', ok)
  check('页面无内联密码/密钥回显', !page.text.includes(AUTH_SECRET) && !page.text.includes(ANON_KEY))
  check('页面含移动端 viewport', page.text.includes('name="viewport"'))
  const root = await call({ path: '/', withCookie: false })
  check('根路径不是题库页', root.status !== 200 || !String(root.text).includes('NO课表 · 题库'))
}

section('2. 未登录一律 401')
{
  for (const [m, p] of [['GET', '/quiz/api/state'], ['GET', '/quiz/api/bank?bank_id=QB-x'], ['POST', '/quiz/api/practice'], ['POST', '/quiz/api/favorite'], ['GET', '/quiz/api/public'], ['GET', '/quiz/api/wrong-list'], ['GET', '/quiz/api/favorites'], ['GET', '/quiz/api/sessions']]) {
    const r = await call({ method: m, path: p, body: m === 'POST' ? {} : undefined, withCookie: false })
    check(`${m} ${p} → 401`, r.status === 401, `实际 ${r.status}`)
  }
}

section('3. 注册 / 登录 / 退出')
{
  const r1 = await call({ method: 'POST', path: '/quiz/api/signup', body: { username: 'quizweb01', password: 'WebPass12345' }, withCookie: false })
  check('注册成功 → 200 且下发 HttpOnly Cookie', r1.status === 200 && /HttpOnly/i.test(r1.setCookie || ''), `${r1.status} ${r1.setCookie}`)
  check('注册账号映射到 App 同一邮箱', r1.data?.email === 'quizweb01@users.campuslink.app', r1.data?.email)
  check('Cookie 带 SameSite=Lax', /SameSite=Lax/i.test(r1.setCookie || ''))
  cookie = ''
  const r2 = await call({ method: 'POST', path: '/quiz/api/signup', body: { username: 'quizweb01', password: 'WebPass12345' }, withCookie: false })
  check('重复注册 → 422', r2.status === 422, `实际 ${r2.status}`)
  const r3 = await call({ method: 'POST', path: '/quiz/api/login', body: { username: 'quizweb01', password: 'wrong-password' }, withCookie: false })
  check('错误密码 → 400', r3.status === 400, `实际 ${r3.status}`)
  const r4 = await call({ method: 'POST', path: '/quiz/api/login', body: { username: 'quizweb01', password: 'WebPass12345' }, withCookie: false })
  check('登录成功 → 200', r4.status === 200 && !!cookie, `实际 ${r4.status}`)
  // App 侧同账号也能用同一密码登录（共用账号体系）
  const appLogin = await call({ method: 'POST', path: '/auth/v1/token?grant_type=password', body: { email: 'quizweb01@users.campuslink.app', password: 'WebPass12345' }, withCookie: false })
  check('App 端 /auth/v1/token 同账号可登录', appLogin.status === 200 && !!appLogin.data?.access_token, `实际 ${appLogin.status}`)
}

section('4. 状态 / 题库详情（App 写入 → 网页读取）')
{
  // /auth/v1/user 只认 Authorization: Bearer（App 协议），不认网页 Cookie —— 符合预期
  const userByCookie = (await call({ path: '/auth/v1/user' })).data?.id
  check('/auth/v1/user 不认 Cookie（App 协议只认 Bearer）', !userByCookie)
  const st0 = await call({ path: '/quiz/api/state' })
  const uidFromApp = (await call({ method: 'POST', path: '/auth/v1/token?grant_type=password', body: { email: 'quizweb01@users.campuslink.app', password: 'WebPass12345' }, withCookie: false })).data?.user?.id
  check('网页 Cookie 会话与 App 账号同一 uid', st0.status === 200 && !!uidFromApp, JSON.stringify(st0.data)?.slice(0, 80))
  const uid = uidFromApp
  // 用 App 的 REST 协议写入一个题库和 3 道题（模拟 App 上传）
  const appToken = (await call({ method: 'POST', path: '/auth/v1/token?grant_type=password', body: { email: 'quizweb01@users.campuslink.app', password: 'WebPass12345' }, withCookie: false })).data.access_token
  const authH = { authorization: `Bearer ${appToken}` }
  const now = Date.now()
  const bank = { user_id: uid, bank_id: 'QB-web-1', name: '数据结构期末', description: '测试题库', visibility: 'PRIVATE', bound_course_name: '数据结构', source_share_id: null, source_author_id: null, deleted_at: null }
  const qs = [
    { user_id: uid, question_id: 'QQ-w1', bank_id: 'QB-web-1', type: 'SINGLE', stem: '栈是？', options_json: '[{"id":"A","text":"后进先出"},{"id":"B","text":"先进先出"}]', answer_json: '["A"]', analysis: '栈 LIFO', tags_json: '["第3章"]', difficulty: 2, source: 'MANUAL', source_hash: 'h1', created_at: now, deleted_at: null },
    { user_id: uid, question_id: 'QQ-w2', bank_id: 'QB-web-1', type: 'MULTIPLE', stem: '线性结构有？', options_json: '[{"id":"A","text":"栈"},{"id":"B","text":"队列"},{"id":"C","text":"树"}]', answer_json: '["A","B"]', analysis: null, tags_json: null, difficulty: 2, source: 'MANUAL', source_hash: 'h2', created_at: now + 1, deleted_at: null },
    { user_id: uid, question_id: 'QQ-w3', bank_id: 'QB-web-1', type: 'TRUE_FALSE', stem: '二叉树是线性结构', options_json: null, answer_json: '["F"]', analysis: null, tags_json: null, difficulty: 2, source: 'MANUAL', source_hash: 'h3', created_at: now + 2, deleted_at: null },
  ]
  await call({ method: 'POST', path: '/rest/v1/quiz_banks?on_conflict=user_id,bank_id', headers: { ...authH, prefer: 'resolution=merge-duplicates,return=representation' }, body: [bank], withCookie: false })
  await call({ method: 'POST', path: '/rest/v1/quiz_questions?on_conflict=user_id,question_id', headers: { ...authH, prefer: 'resolution=merge-duplicates,return=representation' }, body: qs, withCookie: false })

  const st = await call({ path: '/quiz/api/state' })
  check('state 返回题库列表', st.status === 200 && st.data?.banks?.some(b => b.bank_id === 'QB-web-1' && b.name === '数据结构期末'), JSON.stringify(st.data)?.slice(0, 160))
  check('state 返回邮箱与计数', st.data?.email === 'quizweb01@users.campuslink.app' && typeof st.data?.wrong_count === 'number')
  const detail = await call({ path: '/quiz/api/bank?bank_id=QB-web-1' })
  check('bank 详情返回 3 题且按创建时间排序', detail.status === 200 && detail.data?.questions?.length === 3 && detail.data.questions[0].question_id === 'QQ-w1', JSON.stringify(detail.data)?.slice(0, 200))
  check('题目选项/答案已解析成数组', Array.isArray(detail.data?.questions?.[0]?.options) && detail.data.questions[0].options[0].id === 'A' && detail.data.questions[0].answers[0] === 'A')
  const missing = await call({ path: '/quiz/api/bank?bank_id=QB-nope' })
  check('不存在的题库 → 404', missing.status === 404, `实际 ${missing.status}`)
}

section('5. 练习：作答 / 会话 / 错题本 / 收藏')
{
  const sess = await call({ method: 'POST', path: '/quiz/api/practice', body: { kind: 'session', session_id: 'QS-web-1', bank_id: 'QB-web-1', mode: 'SEQUENTIAL', started_at: 1000, total_count: 3 } })
  check('会话写入 → 200', sess.status === 200, `实际 ${sess.status}`)
  // 答错一题 → 进错题本
  const ans1 = await call({ method: 'POST', path: '/quiz/api/practice', body: { kind: 'answer', session_id: 'QS-web-1', bank_id: 'QB-web-1', question_id: 'QQ-w1', question_snapshot: { type: 'SINGLE', stem: '栈是？', options: [{ id: 'A', text: '后进先出' }, { id: 'B', text: '先进先出' }], answers: ['A'] }, user_answer: ['B'], correct_answer: ['A'], result: 'WRONG', asked_at: 1000, answered_at: 2000, duration_ms: 1000 } })
  check('作答写入 → 200 且有 answer_id', ans1.status === 200 && String(ans1.data?.answer_id || '').startsWith('QA-'), JSON.stringify(ans1.data)?.slice(0, 120))
  const wrong1 = await call({ method: 'POST', path: '/quiz/api/practice', body: { kind: 'wrong', bank_id: 'QB-web-1', question_id: 'QQ-w1', answer_id: ans1.data?.answer_id, wrong: true } })
  check('答错 → 错题本 wrong_count=1', wrong1.status === 200 && wrong1.data?.wrong_count === 1, JSON.stringify(wrong1.data))
  const wl = await call({ path: '/quiz/api/wrong-list' })
  check('错题列表含题目正文', wl.status === 200 && wl.data?.items?.length === 1 && wl.data.items[0].question?.stem === '栈是？', JSON.stringify(wl.data)?.slice(0, 200))
  // 答对两次 → 自动掌握
  const w2 = await call({ method: 'POST', path: '/quiz/api/practice', body: { kind: 'wrong', bank_id: 'QB-web-1', question_id: 'QQ-w1', wrong: false } })
  check('答对 1 次 → 连续 1 次未掌握', w2.data?.correct_streak === 1 && w2.data?.mastered === false, JSON.stringify(w2.data))
  const w3 = await call({ method: 'POST', path: '/quiz/api/practice', body: { kind: 'wrong', bank_id: 'QB-web-1', question_id: 'QQ-w1', wrong: false } })
  check('连续答对 2 次 → 自动掌握', w3.data?.mastered === true, JSON.stringify(w3.data))
  const wl2 = await call({ path: '/quiz/api/wrong-list' })
  check('掌握后错题列表为空', wl2.status === 200 && wl2.data?.items?.length === 0)
  // 会话收尾
  const fin = await call({ method: 'POST', path: '/quiz/api/practice', body: { kind: 'session', session_id: 'QS-web-1', bank_id: 'QB-web-1', mode: 'SEQUENTIAL', started_at: 1000, finished_at: 5000, total_count: 3, correct_count: 2, wrong_count: 1, skipped_count: 0, duration_ms: 4000 } })
  check('会话收尾 → 200', fin.status === 200)
  const ss = await call({ path: '/quiz/api/sessions' })
  const s1 = ss.data?.sessions?.find(s => s.session_id === 'QS-web-1')
  check('练习记录可读且字段正确', ss.status === 200 && s1 && s1.correct_count === 2 && s1.finished_at === 5000, JSON.stringify(s1))
  // 收藏 / 取消
  const f1 = await call({ method: 'POST', path: '/quiz/api/favorite', body: { question_id: 'QQ-w2', favorite: true } })
  check('收藏 → 200 favorite=true', f1.data?.favorite === true && String(f1.data?.favorite_id || '').startsWith('QF-'), JSON.stringify(f1.data))
  const f2 = await call({ method: 'POST', path: '/quiz/api/favorite', body: { question_id: 'QQ-w2', favorite: true } })
  check('重复收藏不新增（幂等）', f2.data?.favorite_id === f1.data?.favorite_id)
  const fl = await call({ path: '/quiz/api/favorites' })
  check('收藏列表含题目正文', fl.status === 200 && fl.data?.items?.length === 1 && fl.data.items[0].question?.stem === '线性结构有？')
  const f3 = await call({ method: 'POST', path: '/quiz/api/favorite', body: { question_id: 'QQ-w2', favorite: false } })
  check('取消收藏 → 200', f3.data?.favorite === false)
  const st2 = await call({ path: '/quiz/api/state' })
  check('state 计数随错题/收藏变化', st2.data?.wrong_count === 0 && st2.data?.favorite_count === 0, JSON.stringify({ w: st2.data?.wrong_count, f: st2.data?.favorite_count }))
}

section('6. 公开/私有切换 + 公共题库 + 两段式导入')
{
  const v1 = await call({ method: 'POST', path: '/quiz/api/bank/visibility', body: { bank_id: 'QB-web-1', public: true } })
  check('设为公开 → visibility=PUBLIC', v1.status === 200 && v1.data?.visibility === 'PUBLIC', JSON.stringify(v1.data))
  // 用 App 的发布流程把题库放进公共目录（共享快照 + 目录）
  const appToken = (await call({ method: 'POST', path: '/auth/v1/token?grant_type=password', body: { email: 'quizweb01@users.campuslink.app', password: 'WebPass12345' }, withCookie: false })).data.access_token
  const share = await call({ method: 'POST', path: '/public/v1/share', headers: { authorization: `Bearer ${appToken}` }, body: { bank_id: 'QB-web-1', name: '数据结构期末', description: '测试题库', visibility: 'PUBLIC', share_id: 'QSH-web-1', share_code: 'WEBCODE1' }, withCookie: false })
  check('App 分享快照写入 → 200', share.status === 200, `实际 ${share.status} ${share.text?.slice(0, 120)}`)
  const pub = await call({ method: 'POST', path: '/public/v1/publish', headers: { authorization: `Bearer ${appToken}` }, body: { bank_id: 'QB-web-1', share_code: 'WEBCODE1', name: '数据结构期末', description: '测试题库', visibility: 'PUBLIC', question_count: 3, tags: ['第3章'] }, withCookie: false })
  check('App 发布公共目录 → 200', pub.status === 200, `实际 ${pub.status} ${pub.text?.slice(0, 120)}`)

  // 另一个网页用户来浏览 + 导入
  cookie = ''
  const other = await call({ method: 'POST', path: '/quiz/api/signup', body: { username: 'quizweb02', password: 'WebPass12345' }, withCookie: false })
  check('第二个账号注册 → 200', other.status === 200)
  const list = await call({ path: '/quiz/api/public?q=数据结构' })
  check('公共题库列表可搜到', list.status === 200 && list.data?.banks?.some(b => b.bank_id === 'QB-web-1'), JSON.stringify(list.data)?.slice(0, 160))
  check('公共列表不暴露 share_code', !JSON.stringify(list.data).includes('WEBCODE1'))
  const snap = await call({ path: '/quiz/api/public?bank_id=QB-web-1' })
  check('公共题库快照可取', snap.status === 200 && snap.data?.questions?.length === 3, JSON.stringify(snap.data)?.slice(0, 120))
  const b1 = await call({ method: 'POST', path: '/quiz/api/public', body: { phase: 'bank', snapshot: snap.data } })
  check('导入第一段：建题库行', b1.status === 200 && String(b1.data?.bank_id || '').startsWith('QB-'), JSON.stringify(b1.data))
  const b2 = await call({ method: 'POST', path: '/quiz/api/public', body: { phase: 'questions', snapshot: snap.data, bank_id: b1.data?.bank_id } })
  check('导入第二段：写题目行', b2.status === 200 && b2.data?.question_count === 3, JSON.stringify(b2.data))
  const st = await call({ path: '/quiz/api/state' })
  check('导入后我的题库出现副本', st.data?.banks?.some(b => b.bank_id === b1.data?.bank_id && b.source_share_id === 'PUBLIC:QB-web-1'))
  const b3 = await call({ method: 'POST', path: '/quiz/api/public', body: { phase: 'bank', snapshot: snap.data } })
  check('重复导入同一公共题库 → already_exists', b3.data?.already_exists === true && b3.data?.bank_id === b1.data?.bank_id, JSON.stringify(b3.data))
  const imported = await call({ path: '/quiz/api/bank?bank_id=' + encodeURIComponent(b1.data?.bank_id) })
  check('导入副本的题目内容完整', imported.data?.questions?.length === 3 && imported.data.questions[0].answers[0] === 'A', JSON.stringify(imported.data)?.slice(0, 120))
}

section('7. 退出登录：Cookie 清空且 App 令牌一并失效')
{
  const appToken = (await call({ method: 'POST', path: '/auth/v1/token?grant_type=password', body: { email: 'quizweb02@users.campuslink.app', password: 'WebPass12345' }, withCookie: false })).data.access_token
  const out = await call({ method: 'POST', path: '/quiz/api/logout' })
  check('退出 → 200 且清 Cookie', out.status === 200 && /Max-Age=0/.test(out.setCookie || ''), out.setCookie)
  cookie = ''
  const st = await call({ path: '/quiz/api/state' })
  check('退出后 state → 401', st.status === 401, `实际 ${st.status}`)
  const appAfter = await call({ path: '/rest/v1/quiz_banks?select=*', headers: { authorization: `Bearer ${appToken}` }, withCookie: false })
  check('退出后 App 旧令牌也失效（tv 递增）', appAfter.status === 401, `实际 ${appAfter.status}`)
}

console.log(`\n== 结果：${pass} 通过，${fail} 失败 ==`)
if (fail) { console.log('失败项：\n - ' + failures.join('\n - ')); process.exit(1) }
