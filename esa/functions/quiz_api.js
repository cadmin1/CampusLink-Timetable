// ======================================================================
// 题库网页端后端（/quiz/api/*）
//
// 与 App 共用同一份 OSS 数据（data/{uid}/quiz_*.json），协议字段与
// PostgREST 行完全一致：网页端写的每一行 App 拉下来就能用，反之亦然。
//
// 鉴权：网页端会话 = HMAC 签名的 HttpOnly Cookie（quiz_sess），payload 与
// App 的 access token 同构（sub/email/role/aud/tv/exp），校验规则复用
// authUser：账号存在、未禁用、令牌版本 tv 一致。退出登录会把 tv 加一，
// 与 App 的 /auth/v1/logout 同一语义（App 与网页的登录态一起失效）。
//
// 子请求预算（ESA 边缘函数上限 4，含 authUser 读账号那 1 次）：
//   - state：authUser(1) + 读 banks/wrong/favorites(3) = 4 ✓
//   - sessions：authUser(1) + 读 sessions(1) = 2 ✓
//   - bank：authUser(1) + 读 banks + 读 questions = 3 ✓
//   - 每个写接口：authUser(1) + 读表(1) + 写表(1) = 3 ✓
//   - 公共题库导入拆两段：bank 行（authUser+banks 读+写=3）→ 题目行
//     （authUser+questions 读+写=3），前端顺序调用。
// ======================================================================

const QUIZ_COOKIE = 'quiz_sess'
const QUIZ_SESSION_TTL = 7 * 24 * 3600

function quizCookieOf(request) {
  const raw = request.headers.get('cookie') || ''
  for (const part of raw.split(';')) {
    const i = part.indexOf('=')
    if (i < 0) continue
    if (part.slice(0, i).trim() === QUIZ_COOKIE) return decodeURIComponent(part.slice(i + 1).trim())
  }
  return ''
}

function quizSetCookie(token, maxAge) {
  return `${QUIZ_COOKIE}=${encodeURIComponent(token)}; Path=/; HttpOnly; SameSite=Lax; Max-Age=${maxAge}`
}

function quizJson(body, status = 200, extraHeaders = {}) {
  const headers = { ...JSON_HEADERS, ...corsHeaders(), ...extraHeaders }
  return new Response(JSON.stringify(body), { status, headers })
}

/** 网页会话校验：返回 { payload, user } 或 { error: Response } */
async function quizAuth(cfg, request) {
  const token = quizCookieOf(request) || bearer(request) || ''
  const payload = await verifyJwt(token, cfg.authSecret)
  if (!payload || !payload.email) return { error: quizJson({ message: '请先登录' }, 401) }
  const { value: user } = await ossGetJson(cfg, await acctKey(payload.email))
  if (!user) return { error: quizJson({ message: '账号不存在，请重新登录' }, 401) }
  if (user.disabled) return { error: quizJson({ message: '账号已被管理员禁用' }, 403) }
  if ((payload.tv || 0) !== (user.tv || 0)) return { error: quizJson({ message: '登录已过期，请重新登录' }, 401) }
  return { payload, user }
}

function quizEmailOf(name) {
  const t = String(name || '').trim().toLowerCase()
  return t.includes('@') ? t : `${t}@users.campuslink.app`
}

async function quizIssueCookie(cfg, user) {
  const now = Math.floor(Date.now() / 1000)
  const token = await signJwt(
    {
      sub: user.id,
      email: user.email,
      role: 'authenticated',
      aud: 'authenticated',
      tv: user.tv || 0,
      iat: now,
      exp: now + QUIZ_SESSION_TTL,
    },
    cfg.authSecret,
  )
  return { token, maxAge: QUIZ_SESSION_TTL }
}

async function handleQuizLogin(cfg, request) {
  const body = await readJson(request)
  const email = quizEmailOf(body?.email || body?.username)
  const password = String(body?.password || '')
  if (!email || !password) return quizJson({ message: '请输入账号和密码' }, 400)
  const { value: user } = await ossGetJson(cfg, await acctKey(email))
  if (!user) return quizJson({ message: '账号或密码错误' }, 400)
  if (user.disabled) return quizJson({ message: '账号已被管理员禁用' }, 403)
  const hash = await pbkdf2(password, user.salt, user.iter || PBKDF2_ITER)
  if (!safeEqual(hash, user.hash)) return quizJson({ message: '账号或密码错误' }, 400)
  const { token, maxAge } = await quizIssueCookie(cfg, user)
  return quizJson({ ok: true, email: user.email }, 200, { 'set-cookie': quizSetCookie(token, maxAge) })
}

async function handleQuizSignup(cfg, request) {
  const body = await readJson(request)
  const email = quizEmailOf(body?.email || body?.username)
  const password = String(body?.password || '')
  if (!email.includes('@')) return quizJson({ message: '账号格式不正确' }, 400)
  if (password.length < 8) return quizJson({ message: '密码至少 8 位' }, 400)
  if (password.length > 128) return quizJson({ message: '密码过长' }, 400)
  const key = await acctKey(email)
  const { value: existing } = await ossGetJson(cfg, key)
  if (existing) return quizJson({ message: '该账号已注册，请直接登录' }, 422)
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
  await ossPutJson(cfg, key, user)
  await runCatchingSafe(() => ensureAdminUserIndex(cfg, user))
  const { token, maxAge } = await quizIssueCookie(cfg, user)
  return quizJson({ ok: true, email: user.email }, 200, { 'set-cookie': quizSetCookie(token, maxAge) })
}

async function handleQuizLogout(cfg, request) {
  const token = quizCookieOf(request) || bearer(request) || ''
  const payload = await verifyJwt(token, cfg.authSecret)
  if (payload?.email) {
    const key = await acctKey(payload.email)
    const { value: user } = await ossGetJson(cfg, key)
    if (user) await ossPutJson(cfg, key, { ...user, tv: (user.tv || 0) + 1 })
  }
  return quizJson({ ok: true }, 200, { 'set-cookie': quizSetCookie('', 0) })
}

/** 题库列表 + 错题/收藏计数（读 banks/wrong/favorites 3 张表 = 4 个子请求） */
async function handleQuizState(cfg, request) {
  const auth = await quizAuth(cfg, request)
  if (auth.error) return auth.error
  const uid = auth.payload.sub
  const [banksRes, wrongRes, favRes] = await Promise.all([
    loadTable(cfg, uid, 'quiz_banks'),
    loadTable(cfg, uid, 'quiz_wrong_items'),
    loadTable(cfg, uid, 'quiz_favorites'),
  ])
  const banks = Object.values(banksRes.rows)
    .filter((b) => !b.deleted_at)
    .sort((a, b) => String(b.updated_at || '').localeCompare(String(a.updated_at || '')))
    .map((b) => ({
      bank_id: b.bank_id,
      name: b.name,
      description: b.description || null,
      visibility: b.visibility || 'PRIVATE',
      bound_course_name: b.bound_course_name || null,
      source_share_id: b.source_share_id || null,
      source_key: b.source_key || null,
      updated_at: b.updated_at || null,
    }))
  const wrongs = Object.values(wrongRes.rows).filter((w) => !w.deleted_at && !w.mastered)
  const favs = Object.values(favRes.rows).filter((f) => !f.deleted_at)
  return quizJson({
    ok: true,
    email: auth.payload.email,
    banks,
    wrong_count: wrongs.length,
    favorite_count: favs.length,
  })
}

/** 学习记录（最近 30 次练习会话） */
async function handleQuizSessions(cfg, request) {
  const auth = await quizAuth(cfg, request)
  if (auth.error) return auth.error
  const uid = auth.payload.sub
  const { rows } = await loadTable(cfg, uid, 'quiz_sessions')
  const sessions = Object.values(rows)
    .filter((s) => !s.deleted_at)
    .sort((a, b) => Number(b.started_at || 0) - Number(a.started_at || 0))
    .slice(0, 30)
    .map((s) => ({
      session_id: s.session_id,
      bank_id: s.bank_id,
      mode: s.mode,
      started_at: s.started_at,
      finished_at: s.finished_at ?? null,
      total_count: s.total_count || 0,
      correct_count: s.correct_count || 0,
      wrong_count: s.wrong_count || 0,
      skipped_count: s.skipped_count || 0,
      duration_ms: s.duration_ms || 0,
    }))
  return quizJson({ ok: true, sessions })
}

function quizParseJsonArray(raw) {
  if (Array.isArray(raw)) return raw
  if (typeof raw !== 'string' || !raw.trim()) return []
  try {
    const v = JSON.parse(raw)
    return Array.isArray(v) ? v : []
  } catch {
    return []
  }
}

/** 把 OSS 里的题目行整理成网页需要的形状（与 App 的 RemoteQuizQuestion 字段一致） */
function quizQuestionView(q) {
  const options = quizParseJsonArray(q.options_json).map((o) => ({ id: String(o.id ?? ''), text: String(o.text ?? '') }))
  const answers = quizParseJsonArray(q.answer_json).map((a) => String(a))
  const tags = quizParseJsonArray(q.tags_json).map((t) => String(t))
  return {
    question_id: q.question_id,
    bank_id: q.bank_id,
    type: q.type,
    stem: q.stem || '',
    options,
    answers,
    analysis: q.analysis || null,
    tags,
    difficulty: q.difficulty || 2,
    source: q.source || 'MANUAL',
    images_json: q.images_json || null,
    answer_images_json: q.answer_images_json || null,
    source_key: q.source_key || null,
  }
}

/** 题库详情 + 题目列表（authUser + banks + questions = 3） */
async function handleQuizBank(cfg, request, url) {
  const auth = await quizAuth(cfg, request)
  if (auth.error) return auth.error
  const uid = auth.payload.sub
  const bankId = String(url.searchParams.get('bank_id') || '')
  if (!isValidId(bankId)) return quizJson({ message: '缺少题库 ID' }, 400)
  const [banksRes, questionsRes] = await Promise.all([
    loadTable(cfg, uid, 'quiz_banks'),
    loadTable(cfg, uid, 'quiz_questions'),
  ])
  const bank = banksRes.rows[bankId]
  if (!bank || bank.deleted_at) return quizJson({ message: '题库不存在' }, 404)
  const questions = Object.values(questionsRes.rows)
    .filter((q) => String(q.bank_id) === bankId && !q.deleted_at)
    .sort((a, b) => Number(a.created_at || 0) - Number(b.created_at || 0))
    .map(quizQuestionView)
  return quizJson({
    ok: true,
    bank: {
      bank_id: bank.bank_id,
      name: bank.name,
      description: bank.description || null,
      visibility: bank.visibility || 'PRIVATE',
      bound_course_name: bank.bound_course_name || null,
      updated_at: bank.updated_at || null,
    },
    questions,
  })
}

// ---- 判题（与 App QuizJudge 同规则：单选/判断/多选/填空/简答） ----

function quizNormalizeText(raw) {
  if (!raw) return ''
  let s = String(raw)
  for (let i = 0; i < s.length; i++) {
    const c = s.charCodeAt(i)
    if (c >= 0xff01 && c <= 0xff5e) s = s.slice(0, i) + String.fromCharCode(c - 0xfee0) + s.slice(i + 1)
  }
  s = s
    .replace(/　/g, ' ')
    .replace(/，/g, ',').replace(/。/g, '.').replace(/；/g, ';').replace(/：/g, ':')
    .replace(/？/g, '?').replace(/！/g, '!').replace(/（/g, '(').replace(/）/g, ')')
    .replace(/“/g, '"').replace(/”/g, '"').replace(/‘/g, "'").replace(/’/g, "'")
  return s.trim().replace(/\s+/g, ' ').toLowerCase()
}

function quizSplitBlanks(question) {
  const answers = question.answers || []
  const splitOne = (raw) => String(raw).split('|').map(quizNormalizeText).filter((x) => x)
  if (answers.length > 1) return answers.map(splitOne)
  const single = String(answers[0] || '')
  if (single.includes('||')) return single.split('||').map(splitOne)
  return [splitOne(single)]
}

function quizJudge(question, userAnswer) {
  const type = question.type
  const answers = question.answers || []
  const noTextAnswer = answers.every((a) => !String(a).trim())
  if (noTextAnswer && type !== 'SHORT_ANSWER') {
    return { correct: null, no_standard_answer: true, needs_self_rating: false, message: '暂无标准答案' }
  }
  if (type === 'SINGLE' || type === 'TRUE_FALSE') {
    const user = String(userAnswer[0] || '').trim()
    const correct = String(answers[0] || '').trim()
    const ok = user !== '' && user.toLowerCase() === correct.toLowerCase()
    return { correct: ok, message: ok ? '回答正确' : '回答错误，正确答案：' + answers.join('、') }
  }
  if (type === 'MULTIPLE') {
    const user = new Set(userAnswer.map((x) => String(x).trim().toUpperCase()).filter((x) => x))
    const correct = new Set(answers.map((x) => String(x).trim().toUpperCase()).filter((x) => x))
    const ok = user.size > 0 && user.size === correct.size && [...user].every((x) => correct.has(x))
    return { correct: ok, message: ok ? '回答正确' : '回答错误，正确答案：' + answers.join('、') }
  }
  if (type === 'BLANK') {
    const blanks = quizSplitBlanks(question)
    const user = userAnswer.map(quizNormalizeText)
    const ok = blanks.length > 0 && user.length === blanks.length && blanks.every((b, i) => b.includes(user[i]))
    return { correct: ok, message: ok ? '回答正确' : '回答错误，参考答案：' + blanks.map((b) => b.join(' 或 ')).join(' / ') }
  }
  if (type === 'SHORT_ANSWER') {
    return { correct: null, needs_self_rating: true, message: '简答题请对照参考答案自评' }
  }
  return { correct: false, message: '不支持的题型：' + type }
}

/**
 * 练习提交：单表写，前端按需分多次调用（每次 ≤3 个子请求）：
 *   kind=answer  → 写 quiz_answers
 *   kind=session → 读+写 quiz_sessions
 *   kind=wrong   → 读+写 quiz_wrong_items（答错 wrong:true；答对 wrong:false 连续答对 2 次自动掌握）
 */
async function handleQuizPractice(cfg, request) {
  const auth = await quizAuth(cfg, request)
  if (auth.error) return auth.error
  const uid = auth.payload.sub
  const body = await readJson(request)
  if (!body || typeof body !== 'object') return quizJson({ message: '请求体无效' }, 400)
  const kind = String(body.kind || '')
  const nowIso = new Date().toISOString()
  const nowMs = Date.now()

  if (kind === 'answer') {
    const answerId = String(body.answer_id || `QA-${randomHex(12)}`)
    const row = {
      user_id: uid,
      answer_id: answerId,
      session_id: String(body.session_id || ''),
      question_id: String(body.question_id || ''),
      question_snapshot_json: typeof body.question_snapshot_json === 'string'
        ? body.question_snapshot_json
        : JSON.stringify(body.question_snapshot || {}),
      user_answer_json: typeof body.user_answer_json === 'string'
        ? body.user_answer_json
        : JSON.stringify(Array.isArray(body.user_answer) ? body.user_answer : []),
      correct_answer_json: typeof body.correct_answer_json === 'string'
        ? body.correct_answer_json
        : JSON.stringify(Array.isArray(body.correct_answer) ? body.correct_answer : []),
      result: String(body.result || 'WRONG'),
      self_rating: body.self_rating || null,
      asked_at: Number(body.asked_at) || nowMs,
      answered_at: Number(body.answered_at) || nowMs,
      duration_ms: Math.max(0, Number(body.duration_ms) || 0),
      updated_at: nowIso,
      deleted_at: null,
    }
    const { rows } = await loadTable(cfg, uid, 'quiz_answers')
    rows[answerId] = row
    try {
      await ossPutJson(cfg, dataKey(uid, 'quiz_answers'), rows)
    } catch (e) {
      if (e.code === 'TOO_LARGE') return quizJson({ message: '作答记录超过存储上限' }, 413)
      throw e
    }
    return quizJson({ ok: true, answer_id: answerId })
  }

  if (kind === 'session') {
    const sessionId = String(body.session_id || '')
    if (!sessionId) return quizJson({ message: '缺少 session_id' }, 400)
    const { rows } = await loadTable(cfg, uid, 'quiz_sessions')
    const old = rows[sessionId] || {}
    rows[sessionId] = {
      ...old,
      user_id: uid,
      session_id: sessionId,
      bank_id: String(body.bank_id || old.bank_id || ''),
      mode: String(body.mode || old.mode || 'SEQUENTIAL'),
      started_at: Number(body.started_at ?? old.started_at ?? nowMs),
      finished_at: body.finished_at != null ? Number(body.finished_at) : (old.finished_at ?? null),
      total_count: Number(body.total_count ?? old.total_count ?? 0),
      correct_count: Number(body.correct_count ?? old.correct_count ?? 0),
      wrong_count: Number(body.wrong_count ?? old.wrong_count ?? 0),
      skipped_count: Number(body.skipped_count ?? old.skipped_count ?? 0),
      duration_ms: Number(body.duration_ms ?? old.duration_ms ?? 0),
      updated_at: nowIso,
      deleted_at: null,
    }
    await ossPutJson(cfg, dataKey(uid, 'quiz_sessions'), rows)
    return quizJson({ ok: true, session_id: sessionId })
  }

  if (kind === 'wrong') {
    const questionId = String(body.question_id || '')
    const bankId = String(body.bank_id || '')
    if (!questionId || !bankId) return quizJson({ message: '缺少题目或题库' }, 400)
    const wrong = body.wrong === true
    const { rows } = await loadTable(cfg, uid, 'quiz_wrong_items')
    const existing = Object.values(rows).find(
      (w) => String(w.question_id) === questionId && !w.deleted_at,
    )
    if (wrong) {
      const row = existing || {
        user_id: uid,
        wrong_id: `QW-${randomHex(12)}`,
        question_id: questionId,
        bank_id: bankId,
        last_answer_id: null,
        wrong_count: 0,
        correct_streak: 0,
        mastered: false,
        mastered_at: null,
        next_review_at: null,
        updated_at_ms: nowMs,
      }
      row.last_answer_id = body.answer_id || row.last_answer_id || null
      row.wrong_count = (Number(row.wrong_count) || 0) + 1
      row.correct_streak = 0
      row.mastered = false
      row.mastered_at = null
      row.next_review_at = nowMs + 24 * 60 * 60 * 1000
      row.updated_at_ms = nowMs
      row.updated_at = nowIso
      row.deleted_at = null
      rows[row.wrong_id] = row
      await ossPutJson(cfg, dataKey(uid, 'quiz_wrong_items'), rows)
      return quizJson({ ok: true, wrong_id: row.wrong_id, wrong_count: row.wrong_count })
    }
    // 答对：已有错题则连续答对 +1，达到 2 次自动掌握（与 App MASTER_STREAK 一致）
    if (!existing || existing.mastered) return quizJson({ ok: true, unchanged: true })
    existing.correct_streak = (Number(existing.correct_streak) || 0) + 1
    if (existing.correct_streak >= 2) {
      existing.mastered = true
      existing.mastered_at = nowMs
    }
    existing.last_answer_id = body.answer_id || existing.last_answer_id || null
    existing.updated_at_ms = nowMs
    existing.updated_at = nowIso
    rows[existing.wrong_id] = existing
    await ossPutJson(cfg, dataKey(uid, 'quiz_wrong_items'), rows)
    return quizJson({ ok: true, wrong_id: existing.wrong_id, mastered: !!existing.mastered, correct_streak: existing.correct_streak })
  }

  return quizJson({ message: `不支持的 practice kind: ${kind}` }, 400)
}

/** 错题本手动标记掌握 / 取消掌握 */
async function handleQuizWrong(cfg, request) {
  const auth = await quizAuth(cfg, request)
  if (auth.error) return auth.error
  const uid = auth.payload.sub
  const body = await readJson(request)
  const wrongId = String(body?.wrong_id || '')
  if (!isValidId(wrongId)) return quizJson({ message: '缺少 wrong_id' }, 400)
  const { rows } = await loadTable(cfg, uid, 'quiz_wrong_items')
  const row = rows[wrongId]
  if (!row || row.deleted_at) return quizJson({ message: '错题不存在' }, 404)
  const nowMs = Date.now()
  row.mastered = body.mastered !== false
  row.mastered_at = row.mastered ? nowMs : null
  row.updated_at_ms = nowMs
  row.updated_at = new Date().toISOString()
  rows[wrongId] = row
  await ossPutJson(cfg, dataKey(uid, 'quiz_wrong_items'), rows)
  return quizJson({ ok: true, mastered: row.mastered })
}

/** 收藏 / 取消收藏（同一题只保留一条有效收藏，与 App toggleFavorite 一致） */
async function handleQuizFavorite(cfg, request) {
  const auth = await quizAuth(cfg, request)
  if (auth.error) return auth.error
  const uid = auth.payload.sub
  const body = await readJson(request)
  const questionId = String(body?.question_id || '')
  if (!questionId) return quizJson({ message: '缺少 question_id' }, 400)
  const want = body?.favorite !== false
  const { rows } = await loadTable(cfg, uid, 'quiz_favorites')
  const nowMs = Date.now()
  const nowIso = new Date().toISOString()
  const active = Object.values(rows).find((f) => String(f.question_id) === questionId && !f.deleted_at)
  if (want) {
    if (active) return quizJson({ ok: true, favorite: true, favorite_id: active.favorite_id })
    const any = Object.values(rows).find((f) => String(f.question_id) === questionId)
    if (any) {
      any.deleted_at = null
      any.created_at = nowMs
      any.updated_at = nowIso
      rows[any.favorite_id] = any
      await ossPutJson(cfg, dataKey(uid, 'quiz_favorites'), rows)
      return quizJson({ ok: true, favorite: true, favorite_id: any.favorite_id })
    }
    const row = {
      user_id: uid,
      favorite_id: `QF-${randomHex(12)}`,
      question_id: questionId,
      created_at: nowMs,
      updated_at: nowIso,
      deleted_at: null,
    }
    rows[row.favorite_id] = row
    await ossPutJson(cfg, dataKey(uid, 'quiz_favorites'), rows)
    return quizJson({ ok: true, favorite: true, favorite_id: row.favorite_id })
  }
  if (!active) return quizJson({ ok: true, favorite: false })
  active.deleted_at = nowIso
  active.updated_at = nowIso
  rows[active.favorite_id] = active
  await ossPutJson(cfg, dataKey(uid, 'quiz_favorites'), rows)
  return quizJson({ ok: true, favorite: false })
}

/** 公开/私有切换：只改 quiz_banks.visibility */
async function handleQuizBankVisibility(cfg, request) {
  const auth = await quizAuth(cfg, request)
  if (auth.error) return auth.error
  const uid = auth.payload.sub
  const body = await readJson(request)
  const bankId = String(body?.bank_id || '')
  if (!isValidId(bankId)) return quizJson({ message: '缺少 bank_id' }, 400)
  const { rows } = await loadTable(cfg, uid, 'quiz_banks')
  const bank = rows[bankId]
  if (!bank || bank.deleted_at) return quizJson({ message: '题库不存在' }, 404)
  bank.visibility = body?.public === true ? 'PUBLIC' : 'PRIVATE'
  bank.updated_at = new Date().toISOString()
  rows[bankId] = bank
  await ossPutJson(cfg, dataKey(uid, 'quiz_banks'), rows)
  return quizJson({ ok: true, visibility: bank.visibility })
}

// ---- 公共题库（网页端浏览 / 导入副本） ----

async function handleQuizPublicList(cfg, request, url) {
  const auth = await quizAuth(cfg, request)
  if (auth.error) return auth.error
  const catalog = await readPublicCatalog(cfg)
  const q = String(url.searchParams.get('q') || '').trim().toLowerCase()
  const bankId = String(url.searchParams.get('bank_id') || '')
  if (bankId) {
    // 取快照（authUser + 目录 + 快照 = 3）：供网页端预览/导入
    const entry = catalog.banks[bankId]
    if (!entry || entry.hidden || !entry.share_code) return quizJson({ message: '公共题库不存在或已下架' }, 404)
    const snap = await readShareSnapshot(cfg, String(entry.share_code))
    if (!snap || !snap.bank) return quizJson({ message: '公共题库不存在或已下架' }, 404)
    const revoked = snap.share && (snap.share.revoked_at || snap.share.deleted_at)
    if (revoked) return quizJson({ message: '该题库已下架' }, 404)
    const now = Date.now()
    if (snap.share && snap.share.expires_at != null && Number(snap.share.expires_at) < now) {
      return quizJson({ message: '该题库分享已过期' }, 404)
    }
    return quizJson({
      ok: true,
      bank: {
        bank_id: snap.bank.bank_id,
        user_id: snap.bank.user_id,
        name: snap.bank.name || '未命名题库',
        description: snap.bank.description || null,
        updated_at: snap.bank.updated_at || null,
      },
      questions: (snap.questions || []).filter((x) => !x.deleted_at).map(quizQuestionView),
    })
  }
  let banks = Object.values(catalog.banks).filter((b) => b && !b.hidden)
  if (q) {
    banks = banks.filter((b) => {
      const hay = [b.name, b.description, ...(Array.isArray(b.tags) ? b.tags : [])]
        .map((x) => String(x || '').toLowerCase()).join(' ')
      return hay.includes(q)
    })
  }
  banks.sort((a, b) => String(b.updated_at || '').localeCompare(String(a.updated_at || '')))
  return quizJson({
    ok: true,
    banks: banks.map(({ share_code, ...rest }) => rest),
  })
}

/**
 * 导入公共题库为「我的题库」副本。前端把快照（来自 GET /quiz/api/public?bank_id=）
 * 回传，服务端分两段写入（每段 ≤3 个子请求）：
 *   phase=bank      → 读+写 quiz_banks（authUser+2=3）
 *   phase=questions → 读+写 quiz_questions（authUser+2=3）
 * 题目行用新 question_id；source_share_id=PUBLIC:{源 bank_id} 用于去重。
 */
async function handleQuizPublicImport(cfg, request) {
  const auth = await quizAuth(cfg, request)
  if (auth.error) return auth.error
  const uid = auth.payload.sub
  const body = await readJson(request)
  const snap = body?.snapshot
  if (!snap || !snap.bank) return quizJson({ message: '缺少题库快照' }, 400)
  const sourceBankId = String(snap.bank.bank_id || '')
  if (!isValidId(sourceBankId)) return quizJson({ message: '题库 ID 无效' }, 400)
  const sourceId = `PUBLIC:${sourceBankId}`
  const phase = String(body?.phase || 'bank')
  const nowMs = Date.now()
  const nowIso = new Date().toISOString()

  if (phase === 'bank') {
    const newBankId = `QB-${randomHex(12)}`
    const { rows: banks } = await loadTable(cfg, uid, 'quiz_banks')
    const existing = Object.values(banks).find((b) => b.source_share_id === sourceId && !b.deleted_at)
    if (existing) return quizJson({ ok: true, already_exists: true, bank_id: existing.bank_id })
    banks[newBankId] = {
      user_id: uid,
      bank_id: newBankId,
      name: String(snap.bank.name || '未命名题库'),
      description: snap.bank.description || null,
      visibility: 'PRIVATE',
      source_share_id: sourceId,
      source_author_id: snap.bank.user_id || null,
      bound_course_name: null,
      source_key: null,
      source_url: null,
      updated_at: nowIso,
      deleted_at: null,
    }
    await ossPutJson(cfg, dataKey(uid, 'quiz_banks'), banks)
    return quizJson({ ok: true, bank_id: newBankId })
  }

  if (phase === 'questions') {
    const bankId = String(body?.bank_id || '')
    if (!isValidId(bankId)) return quizJson({ message: '缺少 bank_id' }, 400)
    const questions = Array.isArray(snap.questions) ? snap.questions : []
    const { rows } = await loadTable(cfg, uid, 'quiz_questions')
    let inserted = 0
    questions.filter((q) => q && !q.deleted_at).forEach((q, i) => {
      const qid = `QQ-${randomHex(12)}`
      rows[qid] = {
        user_id: uid,
        question_id: qid,
        bank_id: bankId,
        type: q.type || 'SINGLE',
        stem: String(q.stem || ''),
        options_json: typeof q.options_json === 'string' ? q.options_json : (q.options && q.options.length ? JSON.stringify(q.options) : null),
        answer_json: typeof q.answer_json === 'string' ? q.answer_json : JSON.stringify(q.answers || []),
        analysis: q.analysis || null,
        tags_json: typeof q.tags_json === 'string' ? q.tags_json : (q.tags && q.tags.length ? JSON.stringify(q.tags) : null),
        images_json: q.images_json || null,
        answer_images_json: q.answer_images_json || null,
        difficulty: Number(q.difficulty) || 2,
        source: 'MANUAL',
        source_hash: q.source_hash || `pub-${sourceBankId}-${i + 1}`,
        source_key: null,
        created_at: nowMs + i,
        updated_at: nowIso,
        deleted_at: null,
      }
      inserted++
    })
    try {
      await ossPutJson(cfg, dataKey(uid, 'quiz_questions'), rows)
    } catch (e) {
      if (e.code === 'TOO_LARGE') return quizJson({ message: '题目数据超过单表上限，无法导入' }, 413)
      throw e
    }
    return quizJson({ ok: true, question_count: inserted })
  }

  return quizJson({ message: `不支持的 phase: ${phase}` }, 400)
}

/** 网页端「与 App 同步」只是确认云端数据是最新的（数据同源，无需合并） */
async function handleQuizSync(cfg, request) {
  const auth = await quizAuth(cfg, request)
  if (auth.error) return auth.error
  return quizJson({ ok: true, synced_at: new Date().toISOString() })
}

/** 错题列表（含题目正文）：authUser(1) + wrong(1) + questions(1) = 3 */
async function handleQuizWrongList(cfg, request) {
  const auth = await quizAuth(cfg, request)
  if (auth.error) return auth.error
  const uid = auth.payload.sub
  const [wrongRes, questionsRes] = await Promise.all([
    loadTable(cfg, uid, 'quiz_wrong_items'),
    loadTable(cfg, uid, 'quiz_questions'),
  ])
  const wrongs = Object.values(wrongRes.rows)
    .filter((w) => !w.deleted_at && !w.mastered)
    .sort((a, b) => Number(b.updated_at_ms || 0) - Number(a.updated_at_ms || 0))
  const items = wrongs.map((w) => {
    const q = questionsRes.rows[w.question_id]
    return {
      wrong_id: w.wrong_id,
      question_id: w.question_id,
      bank_id: w.bank_id,
      wrong_count: Number(w.wrong_count) || 0,
      correct_streak: Number(w.correct_streak) || 0,
      updated_at_ms: w.updated_at_ms || 0,
      question: q && !q.deleted_at ? quizQuestionView(q) : null,
    }
  })
  return quizJson({ ok: true, items })
}

/** 收藏列表（含题目正文）：authUser(1) + favorites(1) + questions(1) = 3 */
async function handleQuizFavorites(cfg, request) {
  const auth = await quizAuth(cfg, request)
  if (auth.error) return auth.error
  const uid = auth.payload.sub
  const [favRes, questionsRes] = await Promise.all([
    loadTable(cfg, uid, 'quiz_favorites'),
    loadTable(cfg, uid, 'quiz_questions'),
  ])
  const favs = Object.values(favRes.rows)
    .filter((f) => !f.deleted_at)
    .sort((a, b) => Number(b.created_at || 0) - Number(a.created_at || 0))
  const items = favs.map((f) => {
    const q = questionsRes.rows[f.question_id]
    return {
      favorite_id: f.favorite_id,
      question_id: f.question_id,
      created_at: f.created_at || 0,
      question: q && !q.deleted_at ? quizQuestionView(q) : null,
    }
  })
  return quizJson({ ok: true, items })
}

async function handleQuizPage() {
  return new Response(QUIZ_WEB_HTML, {
    status: 200,
    headers: {
      'content-type': 'text/html; charset=utf-8',
      'cache-control': 'no-store',
      'x-content-type-options': 'nosniff',
      ...corsHeaders(),
    },
  })
}
