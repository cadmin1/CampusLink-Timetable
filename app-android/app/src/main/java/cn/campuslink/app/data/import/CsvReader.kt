package cn.campuslink.app.data.import

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * CSV / TSV 读取。
 *
 * 三件在国内教务系统导出的文件上必然会遇到的事：
 *
 * 1. **编码不是 UTF-8**。Excel 在中文 Windows 上"另存为 CSV"默认是 GBK，
 *    直接按 UTF-8 解会得到一堆 `锟斤拷`。所以要先探测。
 * 2. **分隔符不一定是逗号**。不少系统导出的是制表符分隔，扩展名却还是 `.csv`。
 * 3. **字段里有换行**。带引号的备注列可以跨行，按行 split 会错位。
 */
internal object CsvReader {

    /**
     * 解码字节流并返回 `(文本, 编码名)`。
     *
     * 探测顺序：BOM → 严格 UTF-8 → GB18030。
     * 用**严格模式**解 UTF-8 是关键：`String(bytes, UTF_8)` 遇到非法字节会
     * 静默替换成 U+FFFD，永远不报错，于是 GBK 文件会被"成功"解成乱码。
     */
    fun decode(bytes: ByteArray): Pair<String, String> {
        // UTF-8 BOM
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8) to "UTF-8 (BOM)"
        }
        // UTF-16 BOM
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE) to "UTF-16LE"
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE) to "UTF-16BE"
        }

        if (isStrictUtf8(bytes)) {
            return String(bytes, Charsets.UTF_8) to "UTF-8"
        }

        // GB18030 是 GBK/GB2312 的超集，用它兜底能覆盖绝大多数中文导出文件
        return runCatching { String(bytes, Charset.forName("GB18030")) }
            .map { it to "GB18030" }
            .getOrElse { String(bytes, Charsets.UTF_8) to "UTF-8 (fallback)" }
    }

    private fun isStrictUtf8(bytes: ByteArray): Boolean {
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
            true
        } catch (_: CharacterCodingException) {
            false
        }
    }

    /** 按 RFC4180 解析，自动判断分隔符（逗号 / 制表符 / 分号） */
    fun parse(text: String): List<List<String>> {
        val delimiter = detectDelimiter(text)
        val rows = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0

        fun endField() {
            row.add(field.toString())
            field.setLength(0)
        }

        fun endRow() {
            endField()
            // 完全空的行丢掉：Excel 常在末尾留一堆空行
            if (row.any { it.isNotBlank() }) rows.add(row.toList())
            row.clear()
        }

        while (i < text.length) {
            val c = text[i]
            when {
                inQuotes -> when {
                    c == '"' && i + 1 < text.length && text[i + 1] == '"' -> {
                        field.append('"'); i += 2
                    }
                    c == '"' -> {
                        inQuotes = false; i++
                    }
                    else -> {
                        field.append(c); i++
                    }
                }

                c == '"' -> {
                    inQuotes = true; i++
                }

                c == delimiter -> {
                    endField(); i++
                }

                c == '\r' -> {
                    endRow()
                    i += if (i + 1 < text.length && text[i + 1] == '\n') 2 else 1
                }

                c == '\n' -> {
                    endRow(); i++
                }

                else -> {
                    field.append(c); i++
                }
            }
        }
        // 最后一行没有换行符结尾
        if (field.isNotEmpty() || row.isNotEmpty()) endRow()

        return rows
    }

    /** 用前几行里出现次数最多的候选分隔符 */
    private fun detectDelimiter(text: String): Char {
        val sample = text.take(4096)
        val candidates = listOf(',', '\t', ';')
        val counts = candidates.associateWith { d -> sample.count { it == d } }
        val best = counts.maxByOrNull { it.value }
        // 一个都没有时按逗号处理（单列文件）
        return if (best == null || best.value == 0) ',' else best.key
    }
}
