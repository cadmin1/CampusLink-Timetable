package cn.campuslink.app.data.chaoxing

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * 学习通作业/考试详情页解析：HTML → [ParsedWorkDetail]。
 *
 * 只做纯解析，不碰网络与数据库，方便用真实页面片段做 JVM 单测。
 *
 * ## 页面结构（2026-11 实测）
 *
 * 作业详情页（`/mooc-ans/mooc2/work/view` 与 `/work/dowork`）里每题是一个
 * `div.questionLi`（`data="题目id"`），内部：
 * - `h3.mark_name`：题号 + `span.colorShallow` 题型/分值 + `span.qtContent` 题干；
 * - 选择题选项：`ul.mark_letter li`（新）或 `.answerBg`（旧，含 `.num_option` / `.answer_p`）；
 * - 答案区 `div.mark_answer`：
 *   - 选择题正确答案在 `span.rightAnswerContent`（外层 `span.colorGreen` / `dl.mark_fill.colorGreen`）；
 *   - 填空/简答/论述/程序题在 `dl.mark_fill.colorGreen dd.rightAnswerContent`；
 *   - 解析在 `.qtAnalysis`，知识点在 `.knowledgePointBx .answerCon li`；
 * - **没有正确答案时**页面里只有「我的答案」，没有 `正确答案` 区块（未交的作业甚至没有 `.mark_answer`）。
 *   这里绝不能拿「我的答案」冒充标准答案：解析结果 answers 为空，界面显示「暂无标准答案」。
 *
 * 考试回顾页部分版本用 `div.TiMu` 作为题目容器，这里作为退让选择器一并支持。
 */
object ChaoxingWorkParser {

    private val TYPE_IN_PAREN = Regex("""[（(]\s*(单选题|多选题|判断题|填空题|简答题|论述题|程序题|名词解释题|计算题|材料题|其他)\s*(?:[,，][^)）]*)?[)）]""")
    /** 只包含题型标签（如 "(单选题)"）的文本，不是题干 */
    private val TYPE_ONLY = Regex("""^\s*[（(]?\s*(?:单选题|多选题|判断题|填空题|简答题|论述题|程序题|名词解释题|计算题|材料题|其他)(?:[,，]\s*\d+(?:\.\d+)?\s*分)?\s*[)）]?\s*$""")
    private val QUESTION_NUMBER_PREFIX = Regex("""^\s*\d{1,4}\s*[.、．)）]\s*""")
    private val TRAILING_TYPE_LINE = Regex("""(?m)^\s*[（(]\s*(?:单选题|多选题|判断题|填空题|简答题|论述题|程序题|名词解释题|其他)\s*[)）]\s*$""")
    private val OPTION_PREFIX = Regex("""^\s*([A-Ha-h])\s*[.、．:：)）]\s*(.*)$""", RegexOption.DOT_MATCHES_ALL)
    private val BLANK_NUMBER = Regex("""^\s*[（(]\s*(\d{1,2})\s*[)）]\s*(.*)$""", RegexOption.DOT_MATCHES_ALL)
    private val SCORE_IN_HEADER = Regex("""(\d+(?:\.\d+)?)\s*分""")
    private val NUMERIC_ENTITY = Regex("""&#(x?)([0-9a-fA-F]+);""")
    private val SPACE_RUN = Regex("""[ \t 　  ​]+""")

    /** 装饰性/图标类图片，不当作题目配图 */
    private val DECORATIVE_IMAGE = Regex(
        """(popClose|icon|logo|loading|blank\.gif|spacer|arrow|btn_|close\.png|avatar)""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * 解析作业/考试详情页。
     *
     * 支持三种页面结构：
     * 1. 新工作台作答/回顾页：`/mooc-ans/mooc2/work/view`、`/mooc-ans/mooc2/work/dowork`
     *    与 `.../selectWorkQuestionYiPiYue?...&openc=...` 返回的 `div.TiMu`（`Zy_TItle` + `Zy_ulTop`）；
     * 2. 旧版答案/作答页：`div.questionLi`（`h3.mark_name` + `ul.mark_letter` / `answerBg`）；
     * 3. 考试回顾页：`div.TiMu`（`Cy_TItle` + `Cy_ulTop`）。
     *
     * 不抛异常：任何选择器失效都退化为空列表，避免一次改版把整个生成流程炸掉。
     */
    fun parseDetail(html: String): ParsedWorkDetail {
        if (html.isBlank()) return ParsedWorkDetail(null, emptyList())
        return try {
            val doc = Jsoup.parse(html)
            val title = normalizeInline(
                doc.selectFirst("h2.mark_title")?.text()
                    ?: doc.selectFirst(".mark_title")?.text()
                    ?: doc.title(),
            ).takeIf { it.isNotEmpty() }
            var containers = doc.select("div.questionLi")
            if (containers.isEmpty()) containers = doc.select("div.TiMu")
            // 分节标题（一.单选题 / 二.判断题 / 三.填一填 / 四.简答题）：新版页面题干里
            // 常常不写题型，题型只出现在分节标题和每题的 answertype 隐藏域里。
            val sectionTypeByContainer = sectionTypesOf(doc)
            val questions = containers.mapNotNull { q -> parseQuestion(q, sectionTypeByContainer[q]) }
                .distinctBy { it.qid.ifEmpty { it.stem.take(80) } }
            ParsedWorkDetail(title = title, questions = questions)
        } catch (t: Throwable) {
            ParsedWorkDetail(null, emptyList())
        }
    }

    /**
     * 每道题所在分节的题型：沿 `div.Cy_TItle1 > h2` 的文档顺序向前找最近的标题。
     *
     * 用文档位置比较而不是 DOM 父子关系 —— 题目块和节标题是兄弟节点，
     * 而新工作台（mooc2）页面的题目块被包在 `div.CyBottom` 里，层级更深。
     */
    private fun sectionTypesOf(doc: org.jsoup.nodes.Document): Map<Element, String> {
        val headings = doc.select("div.Cy_TItle1 h2, div.type_tit, h2.type_tit")
        if (headings.isEmpty()) return emptyMap()
        val pos = java.util.IdentityHashMap<Element, Int>()
        doc.getAllElements().forEachIndexed { i, e -> pos[e] = i }
        val out = LinkedHashMap<Element, String>()
        for (q in doc.select("div.questionLi, div.TiMu")) {
            val qPos = pos[q] ?: continue
            var best: Element? = null
            var bestPos = -1
            for (h in headings) {
                val hp = pos[h] ?: continue
                if (hp < qPos && hp > bestPos) {
                    best = h
                    bestPos = hp
                }
            }
            val type = best?.let { typeFromSectionTitle(it.text()) }
            if (!type.isNullOrEmpty()) out[q] = type
        }
        return out
    }

    /** 分节标题 → 题型：如 "三.填一填（共30题,30.0分）" -> "填空题" */
    private fun typeFromSectionTitle(text: String): String? {
        val t = normalizeInline(text)
        return when {
            t.contains("多选") || t.contains("多项选择") -> "多选题"
            t.contains("判断") -> "判断题"
            t.contains("填空") || t.contains("填一填") || t.contains("填 空") -> "填空题"
            t.contains("单选") || t.contains("单项选择") -> "单选题"
            t.contains("简答") || t.contains("问答") -> "简答题"
            t.contains("论述") -> "论述题"
            t.contains("程序") || t.contains("编程") || t.contains("其它") || t.contains("其他") -> "简答题"
            t.contains("名词解释") -> "名词解释题"
            else -> null
        }
    }

    // ------------------------------------------------------------------
    // 单题解析
    // ------------------------------------------------------------------

    private fun parseQuestion(q: Element, sectionType: String? = null): ChaoxingQuestion? {
        val qid = cleanId(q.attr("data")).ifEmpty { cleanId(q.id().removePrefix("question")) }
        val h3 = q.selectFirst("h3.mark_name")
            ?: q.selectFirst(".Zy_TItle")
            ?: q.selectFirst(".Cy_TItle")
            ?: q.selectFirst("h3")
        val headerText = normalizeInline(h3?.text().orEmpty())
        val typeRaw = extractTypeRaw(q, headerText, sectionType)
        val score = SCORE_IN_HEADER.find(headerText)?.groupValues?.get(1)

        val stemEl = q.selectFirst("span.qtContent") ?: q.selectFirst(".qtContent")
        val rawStem = if (stemEl != null) {
            blockText(stemEl)
        } else if (h3 != null) {
            // 新版：题干在 .Zy_TItle / .Cy_TItle 里；题干正文是那个内层 div（题号 <i class="fl">1</i>
            // 与分值 span 在外面），否则会把题号和「（6.0分）」混进题干。
            // 旧版：题干直接写在 h3 里（题号与题型前缀去掉）。
            val bodyEl = stemBodyElement(h3)
            val raw = when {
                bodyEl != null -> bodyTextWithoutScore(bodyEl)
                h3.hasClass("mark_name") -> blockText(h3)
                else -> {
                    // 没有明确的题干容器：克隆后去掉题号/题型等装饰节点再取正文，
                    // 避免 "1(单选题) 题干" 这种题号前缀混进题干。
                    val clone = h3.clone()
                    clone.select("i, .fl, .num_option, span.colorShallow, .mark_name").remove()
                    blockText(clone)
                }
            }
            cleanOldStem(raw, typeRaw)
        } else {
            ""
        }
        val stem = stripTrailingTypeMarker(rawStem)
        if (stem.isBlank() && q.select(".answerBg").isEmpty() && q.select(".Zy_ulTop li, .Cy_ulTop li, .Zy_ulTk").isEmpty()) return null

        val stemImageUrls = if (stemEl != null) {
            imageUrls(stemEl)
        } else {
            // 旧版题干图片在 h3 内
            h3?.let { imageUrls(it) } ?: emptyList()
        }
        // 既没有文字题干也没有题干配图：不是有效题目（例如页面只返回了残片/改版后的空壳），
        // 不入库，避免生成空题干题或触发增量同步误删旧题。
        if (stem.isBlank() && stemImageUrls.isEmpty()) return null

        val parsedOptions = parseOptions(q)
        val type = normalizeType(typeRaw, parsedOptions, stem)

        val correctEls = correctAnswerElements(q)
        val rawCorrect = correctEls.mapNotNull { el -> correctText(el) }.filter { it.isNotBlank() }
        val answers = normalizeAnswers(type, rawCorrect, parsedOptions)
        val options = if (type == ChaoxingQuestionType.TRUE_FALSE) emptyList() else parsedOptions

        val analysis = parseAnalysis(q)
        val knowledge = q.select(".knowledgePointBx .answerCon li a, .knowledgePointBx .answerCon li")
            .map { normalizeInline(it.text()) }
            .filter { it.isNotEmpty() }
            .distinct()

        val answerImageUrls = correctEls.flatMap { imageUrls(it) } +
            q.select(".analysisDiv, .analysis, .qtAnalysis").flatMap { imageUrls(it) }

        return ChaoxingQuestion(
            qid = qid,
            typeRaw = typeRaw,
            type = type,
            stem = stem,
            options = options,
            answers = answers,
            analysis = analysis,
            knowledgePoints = knowledge,
            stemImageUrls = stemImageUrls.distinct(),
            answerImageUrls = answerImageUrls.distinct(),
            score = score,
        )
    }

    /**
     * 在题目标题节点里找「题干正文」容器。
     *
     * 新工作台 / 考试回顾页常见结构：
     * `<div class="Zy_TItle clearfix"><div class="fl"><i>1</i><span>(单选题)</span></div>
     *  <div class="clearfix font-cxsecret">题干…</div></div>`
     * 早先用 `div.clearfix > div:first-of-type` 直接取第一个 div，选中了题号 div.fl，
     * 题干被清洗成空字符串。这里优先明确的题干容器，再在 clearfix 容器里跳过题号 div。
     *
     * 考试回顾页（reVersionPaperMarkContentNew）还有一种结构：
     * `<div class="Cy_TItle clearfix"><i class="fl">1</i>
     *  <div class="fl clearfix" style="...">题干（2.0分）</div>
     *  <span class="fr col9">2.0 分</span></div>`
     * 题干 div 本身也带 `fl` class，但里面没有题号 `<i>`。
     * 所以判断「题号 div」不能只看 `fl` class，而应看它是否含 `<i>` 题号/题型标记。
     */
    private fun stemBodyElement(h3: Element): Element? {
        h3.selectFirst(".Zy_TItle_p")?.let { return it }
        h3.selectFirst("div.clearfix.font-cxsecret")?.let { return it }
        h3.selectFirst("div.clearfix.fontLabel")?.let { return it }
        // 先找直接子节点里「非题号、非选项、无 i 标记」的 div（覆盖 fl clearfix 题干）
        for (child in h3.children()) {
            if (child.tagName() != "div") continue
            if (child.hasClass("num_option")) continue
            if (child.selectFirst("i") != null) continue
            val text = normalizeInline(child.text())
            // 纯题型标签 div（如 "<div class='fl'><span>(单选题)</span></div>"）文本以括号包题型，跳过
            if (text.isEmpty()) continue
            if (TYPE_ONLY.matches(text)) continue
            return child
        }
        // 再在嵌套的 clearfix 容器里找
        for (wrap in h3.select("div.clearfix, div.Cy_TItle_p")) {
            val body = wrap.children().firstOrNull { child ->
                child.tagName() == "div" &&
                    !child.hasClass("num_option") &&
                    child.selectFirst("i") == null &&
                    normalizeInline(child.text()).isNotEmpty() &&
                    !TYPE_ONLY.matches(normalizeInline(child.text()))
            }
            if (body != null) return body
        }
        return null
    }

    private fun extractTypeRaw(q: Element, headerText: String, sectionType: String? = null): String {
        val shallow = q.selectFirst("span.colorShallow")?.text().orEmpty()
        val fromShallow = TYPE_IN_PAREN.find(shallow)?.groupValues?.get(1)
        if (!fromShallow.isNullOrEmpty()) return fromShallow
        val fromHeader = TYPE_IN_PAREN.find(headerText)?.groupValues?.get(1)
        if (!fromHeader.isNullOrEmpty()) return fromHeader
        val typename = q.attr("typename").trim()
        if (typename.isNotEmpty()) return typename
        // 新工作台（mooc2）详情页：页面题目本身不带题型，靠分节标题 + answertype 隐藏域
        // answertype: 0 单选 / 1 多选 / 3 判断 / 4 填空（主观填空）/ 8 简答（主观题）
        // 分节标题优先（「三.填一填」与「四.简答题」共用 type=4；「一.问答题」的 answertype 也是 4）
        if (!sectionType.isNullOrEmpty()) {
            // 分节是「多选」时 answertype=0 其实是多选题（作答页里多选也用 type=0/1 两种写法）
            val answerType0 = q.selectFirst("input[name^=answertype]")?.attr("value")?.trim()
                ?: q.selectFirst("input[id^=answertype]")?.attr("value")?.trim()
                ?: q.selectFirst("input[name=type]")?.attr("value")?.trim()
            if (sectionType == "多选题" && answerType0 == "0") return "多选题"
            return sectionType
        }
        val answerType = q.selectFirst("input[name^=answertype]")?.attr("value")?.trim()
            ?: q.selectFirst("input[id^=answertype]")?.attr("value")?.trim()
            ?: q.selectFirst("input[name=type]")?.attr("value")?.trim()
        val fromAnswerType = when (answerType) {
            "0" -> "单选题"
            "1" -> "多选题"
            "3" -> "判断题"
            "4" -> "填空题"
            "8" -> "简答题"
            else -> null
        }
        if (fromAnswerType != null) return fromAnswerType
        // 考试回顾页：题型可能写在 .newZy_TItle / .Zy_TItle 的标签里
        val label = q.selectFirst(".newZy_TItle, .Zy_TItle")?.text().orEmpty()
        return TYPE_IN_PAREN.find(label)?.groupValues?.get(1) ?: ""
    }

    private fun normalizeType(typeRaw: String, options: List<ChaoxingOption>, stem: String): String {
        val t = typeRaw.trim()
        return when {
            t.contains("多选") || t.contains("多项") -> ChaoxingQuestionType.MULTIPLE
            t.contains("判断") || t.contains("对错") -> ChaoxingQuestionType.TRUE_FALSE
            t.contains("填空") -> ChaoxingQuestionType.BLANK
            t.contains("单选") || t.contains("单项") -> ChaoxingQuestionType.SINGLE
            t.contains("简答") || t.contains("论述") || t.contains("程序") ||
                t.contains("名词解释") || t.contains("计算") || t.contains("材料") || t.contains("问答") ->
                ChaoxingQuestionType.SHORT_ANSWER
            options.isNotEmpty() -> ChaoxingQuestionType.SINGLE
            stem.contains("____") || stem.contains("（）") || stem.contains("(  )") || stem.contains("( )") -> ChaoxingQuestionType.BLANK
            else -> ChaoxingQuestionType.SHORT_ANSWER
        }
    }

    // ------------------------------------------------------------------
    // 选项
    // ------------------------------------------------------------------

    private fun parseOptions(q: Element): List<ChaoxingOption> {
        val out = mutableListOf<ChaoxingOption>()
        // 新结构：ul.mark_letter > li（"A. 文本"）
        for (li in q.select("ul.mark_letter li, ul.Zy_ulTop li, ul.Cy_ulTop li")) {
            // 新工作台作答页（doHomeWorkNew）：li 里是 <label><input value="A"> A</label><a>文本</a>
            val inputVal = li.selectFirst("input[type=radio], input[type=checkbox]")?.attr("value")?.trim()
            if (!inputVal.isNullOrEmpty() && inputVal.length == 1 && inputVal[0].isLetter()) {
                val label = inputVal.uppercase()
                val text = cleanOptionText(li.selectFirst("a")?.text().orEmpty())
                if (text.isNotEmpty()) {
                    out += ChaoxingOption(label, text)
                    continue
                }
            }
            val text = normalizeInline(li.text())
            if (text.isEmpty()) continue
            val m = OPTION_PREFIX.find(text)
            if (m != null) {
                out += ChaoxingOption(m.groupValues[1].uppercase(), cleanOptionText(m.groupValues[2]))
            } else {
                out += ChaoxingOption(('A' + out.size).toString(), cleanOptionText(text))
            }
        }
        if (out.isNotEmpty()) return out.distinctBy { it.label }

        // 旧结构：div.answerBg（.num_option 字母 + .answer_p 文本）
        for (div in q.select("div.answerBg")) {
            val labelEl = div.selectFirst(".num_option")
            val label = normalizeInline(labelEl?.attr("data")?.ifBlank { labelEl.text() }.orEmpty())
                .ifEmpty { ('A' + out.size).toString() }
                .uppercase()
            val textEl = div.selectFirst(".answer_p") ?: div.selectFirst("p")
            val text = if (textEl != null) {
                blockText(textEl)
            } else {
                normalizeInline(div.text()).replace(Regex("^" + Regex.escape(label) + """\s*[.、．:：)）]?\s*"""), "")
            }
            if (text.isNotBlank()) out += ChaoxingOption(label, cleanOptionText(text))
        }
        return out.distinctBy { it.label }
    }

    private fun cleanOptionText(raw: String): String =
        raw.replace(' ', ' ').replace(Regex("""\s*\n\s*"""), " ").replace(SPACE_RUN, " ").trim()

    // ------------------------------------------------------------------
    // 正确答案（只认「正确答案」区块，绝不拿「我的答案」顶替）
    // ------------------------------------------------------------------

    /**
     * 正确答案节点。
     *
     * 页面里「我的答案」与「正确答案」是并列的两个区块：
     * - 选择题：`span.colorGreen`（内含 `span.rightAnswerContent`）；
     * - 填空/简答/论述/程序题：`dl.mark_fill.colorGreen`（内含 `dd.rightAnswerContent` 或 `.program_answer`）。
     * 没有 `正确答案` 标记时返回空列表 —— 该题答案留空。
     */
    private fun correctAnswerElements(q: Element): List<Element> {
        val out = mutableListOf<Element>()
        // 1) 明确的「正确答案」容器：dl.mark_fill.colorGreen
        for (dl in q.select("dl.mark_fill.colorGreen, dl.colorGreen")) {
            val dd = dl.select("dd.rightAnswerContent")
            if (dd.isNotEmpty()) {
                out += dd
            } else {
                val program = dl.selectFirst(".program_answer")
                if (program != null) out += program else out += dl
            }
        }
        // 2) 选择题：span.colorGreen 里的 span.rightAnswerContent
        for (span in q.select("span.colorGreen span.rightAnswerContent")) {
            if (out.none { it == span || it.select("span.rightAnswerContent").contains(span) }) {
                // 若已在 dl.colorGreen 里处理过就跳过
                if (span.parents().none { it.hasClass("mark_fill") && it.hasClass("colorGreen") }) out += span
            }
        }
        // 3) 考试回顾页常见：.Py_answer / .mark_answer 里带「正确答案」文本的节点
        if (out.isEmpty()) {
            for (el in q.select(".Py_answer, .mark_answer, .rightAnswer")) {
                val text = el.text()
                if (text.contains("正确答案")) out += el
            }
        }
        // 4) 新工作台（mooc2）回顾页：div.Py_tk（不含「我的答案」）里的「正确答案：」
        if (out.isEmpty()) {
            for (el in q.select("div.Py_tk, div.Py_answer")) {
                val text = el.text()
                if (text.contains("正确答案") && !text.contains("我的答案")) out += el
            }
        }
        // 5) 通用退让：任何 class 含 rightAnswerContent 且不在「我的答案」区
        if (out.isEmpty()) {
            for (el in q.select("[class*=rightAnswerContent]")) {
                if (el.parents().none { it.hasClass("stuAnswerContent") }) out += el
            }
        }
        return out.distinct()
    }

    /**
     * 从正确答案节点提取原始文本（程序题取代码块，尽量保留换行）。
     *
     * 新工作台（mooc2）回顾页：
     * - 填空/简答：`div.Py_tk` 里「正确答案」下面是 text/段落；
     * - 只有图片答案的题：节点里只有 `<img>`，文本为空 —— 返回空串，配图由
     *   [answerImageUrls] 收集，界面会把图片当作参考答案展示。
     */
    private fun correctText(el: Element): String {
        // 程序题：优先取代码区
        val code = el.selectFirst("code")
        if (code != null) {
            return normalizeMultiline(code.wholeText())
        }
        val program = el.selectFirst(".program_answer .answerDiv")
        if (program != null) {
            val text = normalizeMultiline(program.text())
            return text.replace(Regex("""^程序语言\s*\S+\s*"""), "").trim()
        }
        if (el.hasClass("Py_answer") || el.hasClass("Py_tk") || el.text().contains("正确答案")) {
            val t = normalizeMultiline(el.text())
            val idx = t.indexOf("正确答案")
            if (idx >= 0) {
                var ans = t.substring(idx).replace(Regex("""^正确答案\s*[：:]?\s*"""), "")
                // 回顾页把「正确答案」与「我的答案」放在同一个节点里：只保留正确答案那段
                val mine = ans.indexOf("我的答案")
                if (mine >= 0) ans = ans.substring(0, mine)
                val score = ans.indexOf("得分")
                if (score >= 0) ans = ans.substring(0, score)
                return ans.trim()
            }
        }
        return normalizeMultiline(el.text())
    }

    private fun normalizeAnswers(type: String, rawCorrect: List<String>, options: List<ChaoxingOption>): List<String> {
        if (rawCorrect.isEmpty()) return emptyList()
        return when (type) {
            ChaoxingQuestionType.SINGLE -> {
                val letters = extractLetters(rawCorrect.first())
                letters.take(1)
            }
            ChaoxingQuestionType.MULTIPLE -> extractLetters(rawCorrect.joinToString(" "))
            ChaoxingQuestionType.TRUE_FALSE -> {
                val raw = rawCorrect.first().trim()
                val mapped = mapTrueFalse(raw, options)
                if (mapped.isNullOrEmpty()) emptyList() else listOf(mapped)
            }
            ChaoxingQuestionType.BLANK -> parseBlankAnswers(rawCorrect)
            else -> {
                val text = rawCorrect.joinToString("\n") { it.trim() }.trim()
                if (text.isEmpty() || isPlaceholderAnswer(text)) emptyList() else listOf(text)
            }
        }
    }

    /** 从 "A" / "AB" / "A、C" / "A; B" 等文本中提取选项字母 */
    private fun extractLetters(raw: String): List<String> {
        val cleaned = raw.replace(' ', ' ').trim()
        if (cleaned.isEmpty()) return emptyList()
        // 纯字母/分隔符形态（"A"、"AB"、"A,B"、"A、C"、"A;B"）
        if (Regex("""^[A-Ha-h\s,，、;；/|]+$""").matches(cleaned)) {
            return cleaned.filter { it in 'A'..'H' || it in 'a'..'h' }
                .map { it.uppercaseChar().toString() }
                .distinct()
                .sorted()
        }
        // 带选项文本："A. 先进先出" 或多行 "A\n文本"
        val byLine = cleaned.split(Regex("""[\n;；]+""")).mapNotNull { part ->
            val m = Regex("""^\s*([A-Ha-h])\s*(?:[.、．:：)）]\s*|$)""").find(part)
            m?.groupValues?.get(1)?.uppercase()
        }.filter { it.isNotEmpty() }.distinct().sorted()
        if (byLine.isNotEmpty()) return byLine
        // 兜底：取开头连续的选项字母
        val head = Regex("""^\s*([A-Ha-h]+)""").find(cleaned)?.groupValues?.get(1).orEmpty()
        return head.map { it.uppercaseChar().toString() }.distinct().sorted()
    }

    private fun mapTrueFalse(raw: String, options: List<ChaoxingOption>): String? {
        val t = raw.trim().trim('。', '.', ' ')
        val lower = t.lowercase()
        if (lower in setOf("t", "true", "对", "正确", "√", "✓", "是", "y", "yes", "1")) return "T"
        if (lower in setOf("f", "false", "错", "错误", "×", "✗", "x", "否", "n", "no", "0")) return "F"
        // 答案是选项字母：结合选项文本判断（A. 正确 / B. 错误）
        val letters = extractLetters(t)
        if (letters.size == 1) {
            val letter = letters.first()
            val optText = options.firstOrNull { it.label.equals(letter, true) }?.text.orEmpty()
            if (optText.isNotEmpty()) {
                mapTrueFalse(optText, emptyList())?.let { return it }
            }
            // 常见约定：A 对 B 错（仅在选项文本无法判断时使用）
            if (letter == "A") return "T"
            if (letter == "B") return "F"
        }
        // 先判否定再判肯定：「不正确」「不对」都含「正确」「对」，反过来会被误判成 T
        if (t.contains("不正确") || t.contains("不对") || t.contains("错误") || t.contains("错")) return "F"
        if (t.contains("正确") || t.contains("对")) return "T"
        return null
    }

    /**
     * 填空题答案：多个空在页面里通常写成 `(1) 溢出 (2) ...` 或每空一个 `dd.rightAnswerContent`。
     * 单空直接返回一个元素；多空按空拆分，每个空一个元素。
     */
    private fun parseBlankAnswers(rawCorrect: List<String>): List<String> {
        val merged = rawCorrect.joinToString("\n").replace(' ', ' ')
        // 新工作台（mooc2）回顾页的填空答案：每空写成「第一空： xxx 第二空： yyy」，
        // 可能在同一行里，也可能每个空各占一段 —— 按「第X空」切段即可。
        if (Regex("""第[一二三四五六七八九十\d]+空""").containsMatchIn(merged)) {
            val parts = merged.split(Regex("""第[一二三四五六七八九十\d]+空\s*[:：]?\s*"""))
            val cleaned = parts.map { it.trim().trimEnd('；', ';', '。').trim() }
                .filter { it.isNotEmpty() && !isPlaceholderAnswer(it) }
            if (cleaned.isNotEmpty()) return cleaned
        }
        val numbered = mutableListOf<Pair<Int, String>>()
        for (line in merged.split(Regex("""[\r\n]+"""))) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val m = BLANK_NUMBER.find(trimmed)
            if (m != null) {
                val idx = m.groupValues[1].toIntOrNull() ?: 0
                numbered += idx to m.groupValues[2].trim()
            } else if (numbered.isNotEmpty()) {
                // 上一空的续行
                val last = numbered.removeAt(numbered.lastIndex)
                numbered += last.first to (last.second + " " + trimmed).trim()
            } else {
                numbered += 1 to trimmed
            }
        }
        val cleaned = numbered
            .sortedBy { it.first }
            .map { it.second.trim().trimEnd('；', ';', '。').trim() }
            .filter { it.isNotEmpty() && !isPlaceholderAnswer(it) }
        if (cleaned.isEmpty()) return emptyList()
        // 去掉空号重复（同号取第一份）
        return cleaned.distinct()
    }

    private fun isPlaceholderAnswer(text: String): Boolean {
        val t = text.trim().trim('（', '）', '(', ')', '。', '.', ' ')
        return t.isEmpty() || t == "无" || t == "略" || t == "暂无" || t == "暂无标准答案" || t == "无答案" || t == "未作答"
    }

    // ------------------------------------------------------------------
    // 解析 / 文本 / 图片
    // ------------------------------------------------------------------

    private fun parseAnalysis(q: Element): String? {
        // 新工作台（mooc2）回顾页：div.Py_tk[content] > div.Py_addpy > .Py_addpyNr .pingyu
        val pyAdd = q.select("div.Py_addpy")
            .firstOrNull { it.text().contains("答案解析") }
            ?.selectFirst(".pingyu")
        if (pyAdd != null) {
            val t = normalizeMultiline(pyAdd.text()).trim()
            if (t.isNotEmpty()) return t
        }
        val el = q.selectFirst(".qtAnalysis")
            ?: q.selectFirst(".analysis .qtAnalysis")
            ?: q.selectFirst(".analysisDiv .analysis")
            ?: q.selectFirst(".analysis")
            ?: return null
        val text = normalizeMultiline(el.text())
            .replace(Regex("""^答案解析\s*[：:]?\s*"""), "")
            .trim()
        return text.takeIf { it.isNotEmpty() }
    }

    private fun imageUrls(root: Element): List<String> {
        val out = mutableListOf<String>()
        for (img in root.select("img")) {
            val raw = img.attr("data-original").ifBlank { img.attr("data-src") }
                .ifBlank { img.attr("src") }.trim()
            if (raw.isEmpty() || raw.startsWith("data:")) continue
            if (DECORATIVE_IMAGE.containsMatchIn(raw)) continue
            val abs = when {
                raw.startsWith("//") -> "https:$raw"
                raw.startsWith("/") -> "https://mooc1.chaoxing.com$raw"
                raw.startsWith("http://", true) || raw.startsWith("https://", true) -> raw
                else -> continue
            }
            if (abs !in out) out += abs
        }
        return out
    }

    /** 块级文本：保留 `<p>` / `<br>` / 代码块的换行，去掉多余空白 */
    private fun blockText(root: Element): String {
        val sb = StringBuilder()
        appendBlock(root, sb)
        return normalizeMultiline(sb.toString())
    }

    private fun appendBlock(node: Node, sb: StringBuilder) {
        when (node) {
            is TextNode -> {
                val text = node.wholeText.replace(' ', ' ')
                if (text.isNotEmpty()) sb.append(text)
            }
            is Element -> {
                val tag = node.tagName().lowercase()
                when (tag) {
                    "br" -> sb.append('\n')
                    "p", "div", "li", "tr", "pre", "h1", "h2", "h3", "h4" -> {
                        if (sb.isNotEmpty() && !sb.endsWith("\n")) sb.append('\n')
                        node.childNodes().forEach { appendBlock(it, sb) }
                        if (sb.isNotEmpty() && !sb.endsWith("\n")) sb.append('\n')
                    }
                    "script", "style" -> Unit
                    else -> node.childNodes().forEach { appendBlock(it, sb) }
                }
            }
            else -> Unit
        }
    }

    /** 新工作台题干区文本：去掉行尾「（6.0分）」/「(6.0分)」分值标记，保留段落换行 */
    private fun bodyTextWithoutScore(el: Element): String {
        val text = blockText(el)
        // 单行结尾的分值，如「循环队列的引入，目的是为了克服假 ____现象。\n（6.0分）」
        val stripped = text.replace(
            Regex("""(?m)\s*[（(]\s*\d+(?:\.\d+)?\s*分\s*[)）]\s*$"""),
            "",
        )
        return stripped.trim()
    }

    private fun cleanOldStem(raw: String, typeRaw: String): String {
        var s = raw.trim()
        s = QUESTION_NUMBER_PREFIX.replace(s, "")
        // 去掉开头的 "(单选题, 5分)"
        s = Regex("""^[（(]\s*[^)）]{1,20}[)）]\s*""").replace(s, "")
        if (typeRaw.isNotEmpty()) {
            s = s.replace(Regex("""[（(]\s*${Regex.escape(typeRaw)}\s*[)）]"""), "")
        }
        return s.trim()
    }

    private fun stripTrailingTypeMarker(stem: String): String {
        var s = stem
        // 页面常在题干末尾重复一行 "(单选题)" 或 "(单选题) (单选题)"
        repeat(3) {
            val next = s.replace(Regex("""(?:\s*[（(]\s*(?:单选题|多选题|判断题|填空题|简答题|论述题|程序题|名词解释题|其他)\s*[)）])+\s*$"""), "").trim()
            if (next == s) return s
            s = next
        }
        return TRAILING_TYPE_LINE.replace(s, "").trim()
    }

    private fun normalizeInline(raw: String): String {
        if (raw.isEmpty()) return ""
        val decoded = decodeEntities(raw)
        return decoded.replace(' ', ' ')
            .replace(Regex("""[\r\n\t]+"""), " ")
            .replace(SPACE_RUN, " ")
            .trim()
    }

    /** 多行文本规范化：每行内压空白，保留换行，最多保留一个空行 */
    private fun normalizeMultiline(raw: String): String {
        if (raw.isBlank()) return ""
        val decoded = decodeEntities(raw).replace("\r\n", "\n").replace('\r', '\n')
        val lines = decoded.split('\n').map { line ->
            line.replace(' ', ' ').replace(SPACE_RUN, " ").trimEnd()
        }
        val out = StringBuilder()
        var blankRun = 0
        for (line in lines) {
            if (line.isBlank()) {
                blankRun++
                if (blankRun <= 1 && out.isNotEmpty()) out.append('\n')
            } else {
                blankRun = 0
                if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                out.append(line.trimStart())
                out.append('\n')
            }
        }
        return out.toString().trim()
    }

    private fun decodeEntities(raw: String): String {
        var s = raw
            .replace("&nbsp;", " ")
            .replace("&ensp;", " ")
            .replace("&emsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&amp;", "&")
        s = NUMERIC_ENTITY.replace(s) { m ->
            val radix = if (m.groupValues[1].isNotEmpty()) 16 else 10
            val code = m.groupValues[2].toIntOrNull(radix)
            if (code == null || code <= 0 || code > 0x10FFFF) m.value
            else runCatching { String(Character.toChars(code)) }.getOrDefault(m.value)
        }
        return s
    }

    private fun cleanId(raw: String): String =
        raw.trim().filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(64)
}
