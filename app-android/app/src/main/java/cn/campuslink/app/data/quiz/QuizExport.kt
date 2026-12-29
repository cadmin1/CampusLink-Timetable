package cn.campuslink.app.data.quiz

import cn.campuslink.app.data.local.QuizQuestion

/**
 * 题库导出。
 *
 * 支持两种格式：
 * - CSV（结构化表头：题型,题干,选项A..H,答案,解析,标签,难度），与 [QuizImport] 的表头完全对齐，
 *   导出后再导入不会丢题、不会改答案（有空值、逗号、引号、换行时按 RFC4180 双引号包裹转义）。
 * - TXT（按「1. 【题型】题干 / A. 选项 / 答案：… / 解析：…」排版），方便打印、阅读和用文本编辑器批改后重新导入。
 */
object QuizExport {

    private val HEADER = listOf(
        "题型", "题干",
        "选项A", "选项B", "选项C", "选项D", "选项E", "选项F", "选项G", "选项H",
        "答案", "解析", "标签", "难度",
    )

    private fun typeLabelOf(type: String): String = when (type) {
        QuizQuestion.SINGLE -> "单选题"
        QuizQuestion.MULTIPLE -> "多选题"
        QuizQuestion.TRUE_FALSE -> "判断题"
        QuizQuestion.BLANK -> "填空题"
        QuizQuestion.SHORT_ANSWER -> "简答题"
        else -> type
    }

    /**
     * 把题目转成一行 CSV 所需的字段。
     *
     * 注意：选项在内存里可能按 id 存成 "A"/"1"/"a"，导出统一放到选项A..H 列中，
     * 答案也映射到对应的字母列序号（按选项原顺序），保证回导时字母与选项对齐。
     */
    private fun rowFields(
        type: String,
        stem: String,
        options: List<QuizOption>,
        answers: List<String>,
        analysis: String?,
        tags: List<String>,
        difficulty: Int,
    ): List<String> {
        val optionCells = MutableList(8) { "" }
        val orderedOpts = options.take(8)
        orderedOpts.forEachIndexed { i, opt -> optionCells[i] = opt.text }

        val answerText: String = when (type) {
            QuizQuestion.SINGLE, QuizQuestion.MULTIPLE -> {
                val letters = mutableListOf<String>()
                for (ans in answers) {
                    val a = ans.trim()
                    if (a.isEmpty()) continue
                    val byId = orderedOpts.indexOfFirst { it.id.equals(a, ignoreCase = true) }
                    val letter = if (byId >= 0) {
                        ('A' + byId).toString()
                    } else if (a.length == 1 && a[0].uppercaseChar() in 'A'..'H') {
                        a.uppercase()
                    } else {
                        // 存的直接是选项文本：找到匹配列换成字母
                        val byText = orderedOpts.indexOfFirst { it.text.trim().equals(a, ignoreCase = true) }
                        if (byText >= 0) ('A' + byText).toString() else a
                    }
                    if (letter.isNotBlank() && letter !in letters) letters.add(letter)
                }
                letters.joinToString("")
            }
            QuizQuestion.TRUE_FALSE -> when (answers.firstOrNull()?.trim()) {
                "T", "对", "正确", "√" -> "对"
                "F", "错", "错误", "×" -> "错"
                else -> answers.firstOrNull().orEmpty()
            }
            QuizQuestion.BLANK -> {
                // answers 可能是 ["a||b", "c"] 或 ["a || b"]，统一把多空展开为 || 分隔
                val parts = answers.flatMap { it.split("||") }.map { it.trim() }.filter { it.isNotEmpty() }
                parts.joinToString("||")
            }
            else -> answers.firstOrNull().orEmpty()
        }

        return buildList {
            add(typeLabelOf(type))
            add(stem)
            addAll(optionCells)
            add(answerText)
            add(analysis.orEmpty())
            add(tags.joinToString(","))
            add(difficulty.toString())
        }
    }

    private fun csvEscape(cell: String): String {
        // 去除换行里的 \r，保留可读换行；含逗号/双引号/换行/前后空格时用双引号包裹并转义内部引号
        val v = cell.replace("\r", "")
        return if (v.any { it == ',' || it == '"' || it == '\n' } || v != v.trim()) {
            "\"${v.replace("\"", "\"\"")}\""
        } else {
            v
        }
    }

    fun toCsv(
        questions: List<QuizQuestionModel>,
    ): String {
        val sb = StringBuilder()
        sb.append('﻿') // UTF-8 BOM，保证 Excel 直接打开中文不乱码（CsvReader 也会自动剥 BOM）
        sb.append(HEADER.joinToString(",")).append('\n')
        for (q in questions) {
            val row = rowFields(q.type, q.stem, q.options, q.answers, q.analysis, q.tags, q.difficulty)
            sb.append(row.joinToString(",") { csvEscape(it) }).append('\n')
        }
        return sb.toString()
    }

    fun toTxt(
        questions: List<QuizQuestionModel>,
    ): String {
        val sb = StringBuilder()
        questions.forEachIndexed { i, q ->
            sb.append("${i + 1}. 【${typeLabelOf(q.type)}】${q.stem.replace("\n", " ")}").append('\n')
            q.options.take(8).forEachIndexed { idx, opt ->
                val letter = if (opt.id.length == 1 && opt.id[0].uppercaseChar() in 'A'..'H') opt.id.uppercase() else ('A' + idx).toString()
                sb.append("$letter. ${opt.text.replace("\n", " ")}").append('\n')
            }
            val row = rowFields(q.type, q.stem, q.options, q.answers, q.analysis, q.tags, q.difficulty)
            val ans = row[10]
            // 没有标准答案时省略答案行，避免回导时把占位文字当成答案；
            // 多空保留 ||（QuizImport 支持 || 分隔解析，QuizJudge 同样按 || 分包）
            if (ans.isNotBlank()) {
                sb.append("【标准答案】$ans").append('\n')
            }
            if (!q.analysis.isNullOrBlank()) {
                sb.append("【答案解析】${q.analysis.replace("\n", " ")}").append('\n')
            }
            sb.append('\n')
        }
        return sb.toString().trimEnd() + "\n"
    }

    fun safeFileName(name: String, ext: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), "_").trim().ifBlank { "题库" }
        return "$cleaned.$ext"
    }
}
