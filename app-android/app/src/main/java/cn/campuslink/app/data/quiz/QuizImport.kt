package cn.campuslink.app.data.quiz

import cn.campuslink.app.data.import.CsvReader
import cn.campuslink.app.data.import.XlsxReader
import cn.campuslink.app.data.import.pdf.PdfFormatException
import cn.campuslink.app.data.import.pdf.PdfReader
import cn.campuslink.app.data.import.pdf.TextRun
import cn.campuslink.app.data.local.QuizQuestion
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * 题库导入解析。
 *
 * 支持：
 *  - CSV / TSV / XLSX：结构化列映射（题型/题干/选项A-H/答案/解析/标签/难度）；
 *  - PDF：复用现有 PdfReader 的文本块，按常见「题号 + 题干 + 选项 + 答案」排版解析；
 *  - DOCX：解析 word/document.xml 的段落，与 PDF 共用文本题目解析器。
 *
 * 所有解析都在本地完成，文件不上传。无法识别的文件明确报错，
 * 不静默产出半份错数据。
 */
object QuizImport {

    const val MAX_BYTES = 10 * 1024 * 1024
    const val MAX_ROWS = 5000

    private val OPTION_LINE = Regex("^([A-Ha-h])(?:[\\.、．:：\\)）]\\s*|\\s+(?=[\\(\\[（]))(.+)$")
    private val QUESTION_LINE = Regex(
        "^\\s*(\\d{1,4})[\\.、．\\)）]\\s*(?:【(单选题|多选题|判断题|填一填|填空题|简答题)】\\s*)?" +
            "(?:[\\d.]+\\s*分)?[\\s\\u3000]*(.+)$",
    )
    private val ANSWER_LINE = Regex(
        "^\\s*(?:【(?:标准答案|正确答案|参考答案|答案)】|(?:答案|正确答案|参考答案|Answer|ANS)\\s*[:：]?)\\s*(.+)$",
        RegexOption.IGNORE_CASE,
    )
    private val ANALYSIS_LINE = Regex(
        "^\\s*(?:【(?:答案解析|解析|分析|详解)】|(?:解析|分析|详解|Explanation)\\s*[:：]?)\\s*(.*)$",
        RegexOption.IGNORE_CASE,
    )
    private val TYPE_LINE = Regex(
        "^\\s*(?:题型|类型|Type)\\s*[:：]?\\s*(.+)$",
        RegexOption.IGNORE_CASE,
    )
    private val BLANK_IN_STEM = Regex("_{2,}|（\\s*）|\\(\\s*\\)|待填空")
    private val PLACEHOLDER_BLANK = Regex("[（(]待填空[）)]")
    private val SECTION_HEADER = Regex("^第\\s*\\d+\\s*章.*(?:测验|练习|习题)")
    private val SECTION_SUBHEADER = Regex("^(?:单选题|多选题|判断题|填一填|填空题|简答题)\\s*[（(]")

    data class ParseResult(
        val questions: List<QuizQuestionDraft>,
        val errors: List<QuizImportError>,
        val fileType: String,
    )

    data class QuizImportError(
        val row: Int,
        val message: String,
    )

    /** 统一入口：根据扩展名/魔数选择解析器 */
    fun parse(fileName: String, bytes: ByteArray): ParseResult {
        if (bytes.isEmpty()) throw QuizImportException("文件是空的")
        if (bytes.size > MAX_BYTES) throw QuizImportException("文件超过 10MB，请拆分后再导入")
        val lower = fileName.lowercase()
        val isZip = bytes.size > 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
        return when {
            lower.endsWith(".xlsx") || (isZip && lower.contains("xlsx")) -> parseXlsx(bytes)
            lower.endsWith(".docx") || (isZip && lower.contains("docx")) -> parseDocx(bytes)
            lower.endsWith(".pdf") -> parsePdf(bytes)
            lower.endsWith(".doc") ->
                throw QuizImportException("不支持老式 .doc，请另存为 .docx 后再导入")
            lower.endsWith(".csv") || lower.endsWith(".tsv") || lower.endsWith(".txt") -> parseCsv(bytes)
            else -> throw QuizImportException("不支持的文件类型：请使用 CSV / XLSX / PDF / DOCX")
        }
    }

    // ------------------------------------------------------------------
    // CSV / XLSX：结构化导入
    // ------------------------------------------------------------------

    private fun parseCsv(bytes: ByteArray): ParseResult {
        val (text, _) = CsvReader.decode(bytes)
        // 纯文本题目模板（.txt / 按题号排版的 .csv）不走 CSV 列切分：
        // 题干里的逗号会被误当成分隔符，选项「A (-1, 1)」也会被拆开。
        val firstLine = text.lineSequence().firstOrNull { it.isNotBlank() }?.lowercase().orEmpty()
        val looksStructured = listOf("题型", "题干", "题目", "stem", "question", "答案", "answer")
            .any { firstLine.contains(it) }
        if (!looksStructured) {
            return parsePlainText(text.lines(), "CSV")
        }
        val grid = CsvReader.parse(text)
        return parseGrid(grid, "CSV")
    }

    private fun parseXlsx(bytes: ByteArray): ParseResult {
        val grid = XlsxReader.read(bytes)
        return parseGrid(grid, "XLSX")
    }

    private fun headerIndex(header: List<String>, names: List<String>): Int {
        for (name in names) {
            val exact = header.indexOfFirst { it == name }
            if (exact >= 0) return exact
        }
        for (name in names) {
            if (name.length < 2) continue
            val fuzzy = header.indexOfFirst { it.contains(name) }
            if (fuzzy >= 0) return fuzzy
        }
        return -1
    }

    /** 结构化列：题型/题干/选项A-H/答案/解析/标签/难度 */
    private val DRAFT_A = QuizOption("A", "")
    private val DRAFT_B = QuizOption("B", "")

    private fun parseGrid(grid: List<List<String>>, fileType: String): ParseResult {
        if (grid.isEmpty()) throw QuizImportException("文件里没有可读内容")
        if (grid.size > MAX_ROWS + 1) throw QuizImportException("题目超过 $MAX_ROWS 行，请拆分后再导入")

        val header = grid.first().map { it.trim().lowercase() }
        val stemIdx = headerIndex(header, listOf("题干", "题目", "stem", "question", "问题"))
        // 没有题干列时，判断是否像纯文本题目（1. 题干 / A. 选项），而不是硬报缺列
        if (stemIdx < 0) {
            val textLines = grid.map { row -> row.joinToString(" ") { it.trim() }.trim() }
            if (textLines.any { line -> QUESTION_LINE.matches(line) }) {
                return parsePlainText(textLines, fileType)
            }
            throw QuizImportException(
                "表头缺少「题干」列。请使用模板列：题型,题干,选项A,选项B,选项C,选项D,答案,解析,标签,难度",
            )
        }
        val typeIdx = headerIndex(header, listOf("题型", "类型", "type"))
        val answerIdx = headerIndex(header, listOf("答案", "正确答案", "answer"))
        val analysisIdx = headerIndex(header, listOf("解析", "分析", "analysis", "explanation"))
        val tagsIdx = headerIndex(header, listOf("标签", "tags"))
        val difficultyIdx = headerIndex(header, listOf("难度", "difficulty"))
        val optionIdxs = ('A'..'H').associateWith { ch ->
            val lower = ch.lowercaseChar()
            headerIndex(
                header,
                listOf("选项$lower", "option $lower", "option$lower", "选项${ch}", "option ${ch}"),
            )
        }

        val questions = mutableListOf<QuizQuestionDraft>()
        val errors = mutableListOf<QuizImportError>()

        grid.drop(1).forEachIndexed { i, row ->
            val rowNo = i + 2
            val stem = row.getOrNull(stemIdx)?.trim().orEmpty()
            if (stem.isEmpty()) {
                errors += QuizImportError(rowNo, "题干为空，已跳过")
                return@forEachIndexed
            }
            val options = optionIdxs.mapNotNull { (letter, idx) ->
                val text = idx.takeIf { it >= 0 }?.let { row.getOrNull(it)?.trim() }.orEmpty()
                if (text.isEmpty()) null else QuizOption(letter.toString(), text)
            }
            val rawAnswer = answerIdx.takeIf { it >= 0 }?.let { row.getOrNull(it)?.trim() }.orEmpty()
            val rawType = typeIdx.takeIf { it >= 0 }?.let { row.getOrNull(it)?.trim() }.orEmpty()
            val type = inferType(rawType, options, rawAnswer)
            val answers = parseAnswers(type, rawAnswer, options)

            if (answers.isEmpty() && type != QuizQuestion.SHORT_ANSWER) {
                errors += QuizImportError(rowNo, "缺少答案，已跳过")
                return@forEachIndexed
            }
            if ((type == QuizQuestion.SINGLE || type == QuizQuestion.MULTIPLE) && options.isEmpty()) {
                errors += QuizImportError(rowNo, "选择题缺少选项，已跳过")
                return@forEachIndexed
            }
            questions += QuizQuestionDraft(
                type = type,
                stem = stem,
                options = options,
                answers = answers,
                analysis = analysisIdx.takeIf { it >= 0 }
                    ?.let { row.getOrNull(it)?.trim() }?.takeIf { it.isNotEmpty() },
                tags = tagsIdx.takeIf { it >= 0 }
                    ?.let { row.getOrNull(it) }
                    ?.split(',', '，')
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    ?: emptyList(),
                difficulty = difficultyIdx.takeIf { it >= 0 }
                    ?.let { row.getOrNull(it)?.trim() }?.let(::parseDifficulty) ?: 2,
                sourceRow = rowNo,
            )
        }
        return ParseResult(questions, errors, fileType)
    }

    private fun parseDifficulty(raw: String): Int = when (raw.trim().lowercase()) {
        "1", "简单", "易", "easy" -> 1
        "3", "困难", "难", "hard" -> 3
        else -> 2
    }

    private fun inferType(raw: String, options: List<QuizOption>, answer: String): String {
        val t = raw.trim()
        if (t.isNotEmpty()) {
            when {
                t.contains("多选") || t.equals("multiple", true) -> return QuizQuestion.MULTIPLE
                t.contains("判断") || t.equals("true_false", true) || t.equals("tf", true) ->
                    return QuizQuestion.TRUE_FALSE
                t.contains("填空") || t.contains("填一填") || t.equals("blank", true) -> return QuizQuestion.BLANK
                t.contains("简答") || t.contains("问答") || t.equals("short", true) ->
                    return QuizQuestion.SHORT_ANSWER
                t.contains("单选") || t.equals("single", true) -> return QuizQuestion.SINGLE
            }
        }
        if (options.isEmpty()) return QuizQuestion.SHORT_ANSWER
        // 没有题型列时，答案包含多个字母按多选处理
        val letters = answer.filter { it in 'A'..'H' || it in 'a'..'h' }.uppercase().toSet()
        if (letters.size > 1) return QuizQuestion.MULTIPLE
        return QuizQuestion.SINGLE
    }

    private fun parseAnswers(type: String, raw: String, options: List<QuizOption>): List<String> {
        val answer = raw.trim()
        if (answer.isEmpty()) return emptyList()
        return when (type) {
            QuizQuestion.SINGLE, QuizQuestion.MULTIPLE -> {
                // 允许答案写成选项文本
                val letters = answer.filter { it in 'A'..'H' || it in 'a'..'h' }
                    .uppercase().map { it.toString() }.distinct()
                if (letters.isEmpty()) {
                    options.firstOrNull { it.text.trim().equals(answer, true) }?.let { listOf(it.id) }
                        ?: emptyList()
                } else {
                    letters
                }
            }
            QuizQuestion.TRUE_FALSE -> listOf(normalizeTrueFalse(answer))
            QuizQuestion.BLANK -> listOf(answer) // 交给 QuizJudge 按 || 分包
            else -> listOf(answer)
        }
    }

    private fun normalizeTrueFalse(raw: String): String = when (raw.trim().lowercase()) {
        "对", "正确", "是", "t", "true", "yes", "√" -> "T"
        "错", "错误", "否", "f", "false", "no", "×", "x" -> "F"
        else -> raw.trim().uppercase()
    }

    private fun isTrueFalseAnswer(raw: String): Boolean = when (raw.trim().lowercase()) {
        "对", "正确", "是", "t", "true", "yes", "√", "错", "错误", "否", "f", "false", "no", "×", "x" -> true
        else -> false
    }

    // ------------------------------------------------------------------
    // DOCX
    // ------------------------------------------------------------------

    private fun parseDocx(bytes: ByteArray): ParseResult {
        val lines = mutableListOf<String>()
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (entry.name == "word/document.xml") {
                        val xml = zip.readBytes().toString(Charsets.UTF_8)
                        lines += extractDocxLines(xml)
                        break
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        } catch (e: Exception) {
            throw QuizImportException("无法读取该 Word 文件（可能已损坏）：${e.message}")
        }
        if (lines.isEmpty()) throw QuizImportException("没能在该 Word 文档里找到可读文本")
        return parsePlainText(lines, "DOCX")
    }

    /**
     * 从 word/document.xml 提取段落文本。
     * 只用正则处理 OOXML 的扁平结构，不引入额外 XML 依赖。
     */
    private fun extractDocxLines(xml: String): List<String> {
        val lines = mutableListOf<String>()
        val paraRe = Regex("<w:p(?:\\s[^>]*)?>(.*?)</w:p>", RegexOption.DOT_MATCHES_ALL)
        val textRe = Regex("<w:t(?:\\s[^>]*)?>(.*?)</w:t>", RegexOption.DOT_MATCHES_ALL)
        paraRe.findAll(xml).forEach { pm ->
            val paraXml = pm.groupValues[1]
            val text = textRe.findAll(paraXml).joinToString("") { it.groupValues[1] }
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
            if (text.isNotBlank()) lines += text.trim()
        }
        return lines
    }

    // ------------------------------------------------------------------
    // PDF
    // ------------------------------------------------------------------

    private fun parsePdf(bytes: ByteArray): ParseResult {
        val pages = try {
            PdfReader.pages(bytes)
        } catch (e: PdfFormatException) {
            throw QuizImportException(e.message ?: "无法解析该 PDF")
        }
        val lines = pages.flatMap { page ->
            // 同页文本块按 y 聚类成行，再按 x 排序拼接
            val runs = page.runs.sortedWith(
                compareByDescending<TextRun> { it.y }.thenBy { it.x },
            )
            val rows = mutableListOf<MutableList<TextRun>>()
            for (r in runs) {
                val last = rows.lastOrNull()
                if (last != null && kotlin.math.abs(last.first().y - r.y) <= 3f) {
                    last.add(r)
                } else {
                    rows.add(mutableListOf(r))
                }
            }
            rows.map { row -> row.sortedBy { it.x }.joinToString(" ") { it.text } }
        }
        if (lines.isEmpty()) {
            throw QuizImportException("没能在该 PDF 里找到可读文本（可能是扫描件）")
        }
        return parsePlainText(lines, "PDF")
    }

    // ------------------------------------------------------------------
    // 纯文本题目解析（PDF / DOCX 共用）
    // ------------------------------------------------------------------

    private fun parsePlainText(lines: List<String>, fileType: String): ParseResult {
        val questions = mutableListOf<QuizQuestionDraft>()
        val errors = mutableListOf<QuizImportError>()

        // 带【题型】标记的文档：从第一道带题型标记的题开始，跳过前面的封面/使用说明，
        // 避免「1. 每章按…」这类编号说明被误认成题目
        val firstTyped = lines.indexOfFirst { line ->
            val m = QUESTION_LINE.find(line.trim())
            m != null && m.groupValues[2].isNotEmpty()
        }
        var index = if (firstTyped >= 0) firstTyped else 0
        while (index < lines.size) {
            val line = lines[index].trim()
            val qm = QUESTION_LINE.find(line)
            if (qm == null) {
                index++
                continue
            }
            val rowNo = qm.groupValues[1].toIntOrNull() ?: (index + 1)
            val inlineType = qm.groupValues[2].trim()
            val stem = StringBuilder(qm.groupValues[3].trim())
            val options = mutableListOf<QuizOption>()
            var answer = ""
            val analysis = StringBuilder()
            var typeHint = inlineType
            var inAnalysis = false
            index++

            while (index < lines.size) {
                val cur = lines[index].trim()
                // 下一题开始：数字编号行且不是选项/答案行
                if (QUESTION_LINE.matches(cur) && !OPTION_LINE.matches(cur)) break
                // 章节/题型小标题（如「第2章测验」「判断题（30 题）」）不是题干内容
                if (SECTION_HEADER.containsMatchIn(cur) || SECTION_SUBHEADER.containsMatchIn(cur)) break
                val ans = ANSWER_LINE.find(cur)
                val ana = ANALYSIS_LINE.find(cur)
                val typ = TYPE_LINE.find(cur)
                val opt = OPTION_LINE.find(cur)
                when {
                    ans != null -> {
                        answer = ans.groupValues[1].trim()
                        inAnalysis = false
                    }
                    ana != null -> {
                        inAnalysis = true
                        val body = ana.groupValues[1].trim()
                        if (body.isNotEmpty()) analysis.append(body)
                    }
                    typ != null -> {
                        typeHint = typ.groupValues[1].trim()
                    }
                    opt != null -> {
                        inAnalysis = false
                        val letter = opt.groupValues[1].uppercase()
                        val text = opt.groupValues.getOrNull(2)?.trim().orEmpty()
                        val normalized = text.ifEmpty {
                            // 兼容「A. 选项」被前一个捕获组整体吞掉的情况
                            val raw = opt.groupValues.getOrNull(1).orEmpty()
                            if (raw.length > 1 && raw.first().isLetter()) raw.drop(1).trimStart('.', '、', '．', ':', '：', ')', ' ').trim() else ""
                        }
                        options += QuizOption(letter, normalized)
                    }
                    inAnalysis -> {
                        if (cur.isNotEmpty()) analysis.append("\n").append(cur)
                    }
                    else -> {
                        if (stem.isNotEmpty()) stem.append("\n")
                        stem.append(cur)
                    }
                }
                index++
            }

            val stemRaw = stem.toString().trim()
            if (stemRaw.isEmpty()) {
                errors += QuizImportError(rowNo, "题干为空，已跳过")
                continue
            }
            val blankCount = PLACEHOLDER_BLANK.findAll(stemRaw).count()
            val stemText = PLACEHOLDER_BLANK.replace(stemRaw, "______")
            val type = when {
                typeHint.isNotEmpty() -> inferType(typeHint, options, answer)
                options.isNotEmpty() -> {
                    val letters = answer.filter { it in 'A'..'H' || it in 'a'..'h' }
                        .uppercase().toSet()
                    if (letters.size > 1) QuizQuestion.MULTIPLE else QuizQuestion.SINGLE
                }
                answer.isNotBlank() && isTrueFalseAnswer(answer) -> QuizQuestion.TRUE_FALSE
                BLANK_IN_STEM.containsMatchIn(stemText) -> QuizQuestion.BLANK
                answer.isNotEmpty() -> QuizQuestion.BLANK
                else -> QuizQuestion.SHORT_ANSWER
            }
            val answers = when {
                answer.isBlank() -> emptyList()
                type == QuizQuestion.TRUE_FALSE -> listOf(normalizeTrueFalse(answer))
                type == QuizQuestion.SINGLE || type == QuizQuestion.MULTIPLE ->
                    answer.filter { it in 'A'..'H' || it in 'a'..'h' }
                        .uppercase().map { it.toString() }.distinct()
                type == QuizQuestion.BLANK && blankCount > 1 &&
                    (answer.contains(';') || answer.contains('；') || answer.contains("||")) -> {
                    val parts = answer.replace('；', ';').replace("||", ";")
                        .split(';').map { it.trim() }.filter { it.isNotEmpty() }
                    listOf(parts.joinToString("||"))
                }
                else -> listOf(answer)
            }
            if (answers.isEmpty() && type != QuizQuestion.SHORT_ANSWER) {
                errors += QuizImportError(rowNo, "缺少答案，已跳过")
                continue
            }
            questions += QuizQuestionDraft(
                type = type,
                stem = stemText,
                // 判断题统一用界面内置的 T/F 选项，不保留文档里的「A. 对 / B. 错」
                options = if (type == QuizQuestion.TRUE_FALSE) emptyList() else options,
                answers = answers,
                analysis = analysis.toString().trim().takeIf { it.isNotEmpty() },
                tags = emptyList(),
                difficulty = 2,
                sourceRow = rowNo,
            )
        }

        if (questions.isEmpty() && errors.isEmpty()) {
            throw QuizImportException(
                "没有识别到题目。请确认题目以「1. 题干」开头，选项为「A. ...」，答案为「答案：...」",
            )
        }
        return ParseResult(questions, errors, fileType)
    }
}

class QuizImportException(message: String) : Exception(message)
