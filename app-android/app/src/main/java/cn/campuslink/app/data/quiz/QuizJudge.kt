package cn.campuslink.app.data.quiz

import cn.campuslink.app.data.local.QuizAnswer
import cn.campuslink.app.data.local.QuizQuestion
import kotlinx.serialization.Serializable

/**
 * 判题结果。
 *
 * `needsSelfRating = true` 表示简答题不能自动判对错：
 * 界面应展示参考答案，让用户选择「掌握 / 半掌握 / 未掌握」。
 */
@Serializable
data class JudgeResult(
    val correct: Boolean?,
    val normalizedUser: List<String>,
    val normalizedCorrect: List<String>,
    val message: String,
    val needsSelfRating: Boolean = false,
) {
    /** 是否计入错题本：自动判错，或简答自评为半掌握/未掌握 */
    fun isWrong(selfRating: String?): Boolean =
        correct == false ||
            (needsSelfRating && selfRating != null && selfRating != QuizAnswer.SELF_CORRECT)
}

/**
 * 判题引擎。
 *
 * - 单选 / 多选 / 判断：精确比较选项 id 集合；
 * - 填空：标准化后精确匹配多个标准答案（不做同义词推断）；
 * - 简答：返回参考答案，由用户自评。
 */
object QuizJudge {

    /** 填空标准化规则：全半角、大小写、空白、中文标点统一 */
    fun normalizeText(raw: String): String {
        if (raw.isBlank()) return ""
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            val mapped = when (ch) {
                in '！'..'～' -> (ch.code - 0xFEE0).toChar()
                '　' -> ' '
                else -> ch
            }
            sb.append(mapped)
        }
        var s = sb.toString()
        // 中文标点统一为英文
        s = s.replace('，', ',')
            .replace('。', '.')
            .replace('；', ';')
            .replace('：', ':')
            .replace('？', '?')
            .replace('！', '!')
            .replace('（', '(')
            .replace('）', ')')
            .replace('“', '"')
            .replace('”', '"')
            .replace('‘', '\'')
            .replace('’', '\'')
        // 去首尾空白并把连续空白压成一个空格
        s = s.trim().replace(Regex("\\s+"), " ")
        return s.lowercase()
    }

    fun judge(question: QuizQuestionModel, userAnswer: List<String>): JudgeResult {
        return when (question.type) {
            QuizQuestion.SINGLE, QuizQuestion.TRUE_FALSE -> {
                val user = userAnswer.firstOrNull()?.trim().orEmpty()
                val correct = question.answers.firstOrNull()?.trim().orEmpty()
                JudgeResult(
                    correct = user.isNotEmpty() && user.equals(correct, ignoreCase = true),
                    normalizedUser = listOf(user).filter { it.isNotEmpty() },
                    normalizedCorrect = listOf(correct).filter { it.isNotEmpty() },
                    message = if (user.isNotEmpty() && user.equals(correct, ignoreCase = true)) {
                        "回答正确"
                    } else {
                        "回答错误，正确答案：${listCorrect(question.answers)}"
                    },
                )
            }

            QuizQuestion.MULTIPLE -> {
                // 多选题既不能漏选也不能错选
                val user = userAnswer.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.toSet()
                val correct = question.answers.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.toSet()
                val isRight = user.isNotEmpty() && user == correct
                JudgeResult(
                    correct = isRight,
                    normalizedUser = user.sorted(),
                    normalizedCorrect = correct.sorted(),
                    message = if (isRight) "回答正确" else "回答错误，正确答案：${listCorrect(question.answers)}",
                )
            }

            QuizQuestion.BLANK -> {
                // 若题目有多个空，用 `||` 或分号分隔多个空的答案；这里按用户提交列表逐空比较
                val blanks = splitBlanks(question)
                val user = userAnswer.map(::normalizeText)
                val isRight = blanks.isNotEmpty() &&
                    user.size == blanks.size &&
                    blanks.indices.all { i -> blanks[i].any { it == user[i] } }
                JudgeResult(
                    correct = isRight,
                    normalizedUser = user,
                    normalizedCorrect = blanks.flatten().distinct(),
                    message = if (isRight) "回答正确" else "回答错误，参考答案：${blanks.joinToString(" / ") { it.joinToString(" 或 ") }}",
                )
            }

            QuizQuestion.SHORT_ANSWER -> JudgeResult(
                correct = null,
                normalizedUser = userAnswer.map { it.trim() }.filter { it.isNotEmpty() },
                normalizedCorrect = question.answers.map { it.trim() }.filter { it.isNotEmpty() },
                message = "简答题请对照参考答案自评",
                needsSelfRating = true,
            )

            else -> JudgeResult(
                correct = false,
                normalizedUser = userAnswer,
                normalizedCorrect = question.answers,
                message = "不支持的题型：${question.type}",
            )
        }
    }

    /**
     * 填空题的每个空允许多个标准答案。
     *
     * 约定：答案列表里每个元素代表一个空；单个空内的多个可接受答案用 `|` 分隔。
     * 导入 CSV 时，若答案列用 `||` 分隔多个空，则先按 `||` 拆成多个空。
     */
    fun splitBlanks(question: QuizQuestionModel): List<List<String>> {
        if (question.answers.size > 1) {
            return question.answers.map { raw ->
                raw.split('|').map(::normalizeText).filter { it.isNotEmpty() }
            }
        }
        val single = question.answers.firstOrNull().orEmpty()
        if (single.contains("||")) {
            return single.split("||").map { raw ->
                raw.split('|').map(::normalizeText).filter { it.isNotEmpty() }
            }
        }
        return listOf(single.split('|').map(::normalizeText).filter { it.isNotEmpty() })
    }

    private fun listCorrect(values: List<String>): String =
        values.joinToString("、").ifBlank { "（未设置）" }
}
