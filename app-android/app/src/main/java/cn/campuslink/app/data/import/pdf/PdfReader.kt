package cn.campuslink.app.data.import.pdf

/**
 * PDF 课表导入 —— 底层读取器。
 *
 * 只做一件事：从 PDF 字节里取出**带坐标的文本**。
 * 表格重建与字段识别在 [PdfTimetable]。
 *
 * ## 为什么自己写而不引 PDFBox
 *
 * PDFBox-Android 的 AAR 有 8MB 以上，dex 方法数增量上万。
 * 对一款"课表 App"来说这个代价过大 —— 尤其是国内教务系统导出的 PDF
 * 往往就是同一套极简结构（单页、老式间接对象、无加密、iText 生成）。
 *
 * 代价是**不支持的情况必须明确报错**，而不是静默解析出半份错数据。
 * 目前明确拒绝：加密 PDF。对象流（ObjStm）与交叉引用流已支持。
 */

/** 一个文本片段。坐标取 PDF 用户空间原点（左下角），与页面 Rotate 无关。 */
class TextRun(
    val text: String,
    val x: Float,
    val y: Float,
    val fontSize: Float,
)

/** 表格线画出的矩形（`x y w h re`），用于反推行/列边界 */
class Rect(val x: Float, val y: Float, val w: Float, val h: Float)

class PdfPage(
    /** 页面 MediaBox 宽度，用于自适应推断列边界 */
    val width: Float,
    val height: Float,
    val runs: List<TextRun>,
    /** `re` 操作符画出的矩形。无线框表格时为空。 */
    val rects: List<Rect> = emptyList(),
) {
    companion object {
        val EMPTY = PdfPage(0f, 0f, emptyList())
    }
}

class PdfFormatException(message: String) : Exception(message)

/** 四个浮点数的小容器，仅为让解构可读 */
private data class Quad(val a: Float, val b: Float, val c: Float, val d: Float)

/** 内容流里的一个操作数：数字或字符串 */
private sealed interface Operand {
    @JvmInline value class Num(val v: Float) : Operand
    @JvmInline value class Str(val v: String) : Operand
}

internal object PdfReader {

    /** 解析第一页的文本（保留给只关心单页的调用方） */
    fun firstPage(bytes: ByteArray): PdfPage =
        pages(bytes).firstOrNull() ?: throw PdfFormatException("PDF 没有页面")

    /**
     * 解析**所有**页面的文本。
     *
     * 为什么必须支持多页：教务系统导出课表时，节次多的会把表格拆到
     * 第二页，而且第二页**不带表头**（延续上一页的列）。
     * 只读第一页会静默丢课 —— 实测中文排版课表 14 门课里丢 3 门。
     */
    fun pages(bytes: ByteArray): List<PdfPage> {
        val objects = parseObjects(bytes)
        if (objects.isEmpty()) throw PdfFormatException("无法识别的 PDF：找不到任何对象")

        val catalog = objects.values.firstOrNull { it.contains("/Type/Catalog") }
            ?: throw PdfFormatException("找不到 PDF 目录（Catalog）")
        val pagesRef = Regex("/Pages\\s+(\\d+)\\s+\\d+\\s+R").find(catalog)?.groupValues?.get(1)
            ?: throw PdfFormatException("目录缺少页面树引用")
        val pages = objects[pagesRef.toInt()]
            ?: throw PdfFormatException("页面树缺失：对象 $pagesRef")

        // 加密 PDF 的字符串全部加密过，正确解码需要密钥派生，明确拒绝
        if (objects.values.any { it.contains("/Encrypt") }) {
            throw PdfFormatException("该 PDF 已加密，请先在阅读器里另存为未加密副本")
        }

        // /Kids [ 3 0 R 7 0 R ... ]，逐个取页面对象
        val kidsBlock = Regex("/Kids\\s*\\[([^\\]]*)]").find(pages)?.groupValues?.get(1)
            ?: throw PdfFormatException("页面树没有子页面")
        val refs = Regex("(\\d+)\\s+\\d+\\s+R").findAll(kidsBlock)
            .mapNotNull { m -> objects[m.groupValues[1].toIntOrNull() ?: return@mapNotNull null] }
            .toList()
        if (refs.isEmpty()) throw PdfFormatException("页面树没有子页面")

        return refs.map { parsePage(objects, it) }
    }

    /** 解析单个页面对象 → PdfPage */
    private fun parsePage(objects: Map<Int, String>, page: String): PdfPage {
        val box = Regex("/MediaBox\\s*\\[\\s*([-\\d.]+)\\s+([-\\d.]+)\\s+([-\\d.]+)\\s+([-\\d.]+)\\s*]")
            .find(page)?.groupValues
        val width = box?.get(3)?.toFloatOrNull()?.minus(box[1].toFloatOrNull() ?: 0f) ?: 0f
        val height = box?.get(4)?.toFloatOrNull()?.minus(box?.get(2)?.toFloatOrNull() ?: 0f) ?: 0f

        val contentRef = Regex("/Contents\\s+(\\d+)\\s+\\d+\\s+R").find(page)?.groupValues?.get(1)
            ?: throw PdfFormatException("页面缺少内容流引用")
        val contentObj = objects[contentRef.toInt()]
            ?: throw PdfFormatException("内容流缺失：对象 $contentRef")
        val stream = streamBytes(contentObj)
            ?: throw PdfFormatException("内容流解压失败（可能是不支持的过滤器，如 LZW/DCT）")

        return PdfPage(
            width = width,
            height = height,
            runs = extractText(stream, textEncodingOf(page, objects)),
            rects = extractRects(stream),
        )
    }

    /**
     * 判断页面文本的字节编码。
     *
     * **不能靠字节猜。** 曾经的想法是"含 0x00 就是 UTF-16BE"——
     * 纯中文串（`6570 636E 5E93 …`）一个 0x00 都没有，而含 ASCII 的串
     * （`0032 0030 …`）一定有。结果纯中文全解成乱码、中英混排反而正常，
     * 错的还是课程名这种最关键的内容。
     *
     * 正确来源是字体的 `/Encoding`。国内教务系统（iText）用的是
     * `UniGB-UCS2-H` 这类预定义的双字节编码，写入的就是 UTF-16BE。
     */
    private enum class TextEncoding { UTF16BE, LATIN1 }

    private fun textEncodingOf(page: String, objects: Map<Int, String>): TextEncoding {
        // /Resources<</Font<</F1 1 0 R>>> → 字体对象 → /Encoding
        val fontRef = Regex("/Font\\s*<<\\s*/\\w+\\s+(\\d+)\\s+\\d+\\s+R").find(page)
            ?: return TextEncoding.LATIN1
        val font = objects[fontRef.groupValues[1].toIntOrNull() ?: return TextEncoding.LATIN1]
            ?: return TextEncoding.LATIN1

        val enc = Regex("/Encoding\\s*/(\\w+)").find(font)?.groupValues?.get(1)
            ?: return TextEncoding.LATIN1
        // Uni* 系列是 PDF 规范的预定义双字节 CMap
        return if (enc.startsWith("Uni") || enc.startsWith("Identity")) {
            TextEncoding.UTF16BE
        } else {
            TextEncoding.LATIN1
        }
    }

    // ---------------------------------------------------------------- 对象解析

    /**
     * 收集所有**直接可读**的间接对象，并展开对象流。
     *
     * 不做 xref 定位而是全量扫描：xref 只影响取对象的快慢，
     * 不影响能否取到。代价是扫全文件，但课表 PDF 只有几 KB。
     * 封面换成 ObjStm/XRef stream 的现代 PDF 也能靠展开后处理。
     */
    private fun parseObjects(data: ByteArray): Map<Int, String> {
        val text = data.toString(Charsets.ISO_8859_1)
        val out = HashMap<Int, String>()
        val objRe = Regex("(\\d+)\\s+\\d+\\s+obj")

        for (m in objRe.findAll(text)) {
            val num = m.groupValues[1].toIntOrNull() ?: continue
            val start = m.range.last + 1
            val end = text.indexOf("endobj", start)
            if (end == -1) continue
            out[num] = text.substring(start, end)
        }

        // 对象流里的对象再补进来（不覆盖已有的直接对象）
        for (body in out.values.toList()) {
            if (!body.contains("/ObjStm")) continue
            val raw = streamBytes(body) ?: continue
            val n = Regex("/N\\s+(\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val first = Regex("/First\\s+(\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val rawText = raw.toString(Charsets.ISO_8859_1)
            val header = rawText.take(first).trim().split(Regex("\\s+"))
            if (header.size < n * 2) continue
            repeat(n) { i ->
                val objNum = header[i * 2].toIntOrNull() ?: return@repeat
                val off = header[i * 2 + 1].toIntOrNull() ?: return@repeat
                val from = first + off
                if (from >= rawText.length) return@repeat
                val end = rawText.indexOf("endobj", from).let { if (it == -1) rawText.length else it }
                out.putIfAbsent(objNum, rawText.substring(from, end))
            }
        }
        return out
    }

    /** 取出 `stream ... endstream` 的**解码后**字节。只支持 FlateDecode。 */
    private fun streamBytes(objBody: String): ByteArray? {
        val idx = objBody.indexOf("stream")
        if (idx == -1) return null
        // 跳过 EOL：可能是 \r\n、\n 或 \r
        var start = idx + "stream".length
        if (start < objBody.length && objBody[start] == '\r') start++
        if (start < objBody.length && objBody[start] == '\n') start++
        val end = objBody.lastIndexOf("endstream")
        if (end <= start) return null
        val raw = objBody.substring(start, end).toByteArray(Charsets.ISO_8859_1)

        if (!objBody.contains("/FlateDecode")) return raw

        return try {
            // 用 InflaterInputStream 而不是手写循环：手写时若流尾声损坏，
            // inflate() 会一直返回 0 而 needsInput() 为 false，**死循环**。
            val bis = java.io.ByteArrayInputStream(raw)
            java.util.zip.InflaterInputStream(bis).use { it.readBytes() }
        } catch (_: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------- 矩形

    /**
     * 收集 `x y w h re` 画出的矩形。
     *
     * 这些矩形就是**表格线**。为什么非要它们：课程名与节次在 PDF 里的 y
     * 坐标最多能差出 11pt（iText 对同单元格内不同文本的定位基准不一致），
     * 靠"y 相差多少算同一行"的固定容差一定会错配。
     * 而内容列的矩形边界与数据行严格一一对应，是唯一可靠的行划分依据。
     */
    private fun extractRects(content: ByteArray): List<Rect> {
        val src = content.toString(Charsets.ISO_8859_1)
        val out = mutableListOf<Rect>()
        val re = Regex("([-\\d.]+)\\s+([-\\d.]+)\\s+([-\\d.]+)\\s+([-\\d.]+)\\s+re\\b")
        for (m in re.findAll(src)) {
            val nums = m.groupValues.drop(1).map { it.toFloatOrNull() }
            if (nums.any { it == null }) continue
            val (x, y, w, h) = nums.filterNotNull().let { Quad(it[0], it[1], it[2], it[3]) }
            // 退化成线段的矩形（w 或 h 接近 0）对分区无用
            if (w <= 0.5f || h <= 0.5f) continue
            out.add(Rect(x, y, w, h))
        }
        return out
    }

    // ---------------------------------------------------------------- 文本执行

    /**
     * 执行内容流，收集文本位置。
     *
     * 只实现课表 PDF 会用到的最小算子集合：
     * `BT/ET`、`Tm/Td/TD/T*`、`Tf`、`Tj/TJ`、`'/`。
     * 图形状态与路径略过 —— 本读取器的产物是文本，不是画面。
     */
    private fun extractText(content: ByteArray, encoding: TextEncoding): List<TextRun> {
        val src = content.toString(Charsets.ISO_8859_1)
        val out = mutableListOf<TextRun>()
        var tmE = 0f
        var tmF = 0f
        var lineStartX = 0f
        var lineStartY = 0f
        var leading = 0f
        var fontSize = 0f
        var inText = false

        val stack = ArrayDeque<Operand>()

        fun flush(str: String) {
            if (str.isNotEmpty() && inText) {
                out.add(TextRun(str, tmE, tmF, fontSize))
            }
        }

        val tokens = tokenize(src, encoding)
        for (raw in tokens) {
            when (raw) {
                "BT" -> {
                    inText = true
                    tmE = 0f; tmF = 0f; lineStartX = 0f; lineStartY = 0f
                }
                "ET" -> inText = false
                "Tm" -> {
                    val nums = stack.takeLastNumbers(6)
                    if (nums.size == 6) {
                        tmE = nums[4]; tmF = nums[5]
                        lineStartX = tmE; lineStartY = tmF
                    }
                    stack.clear()
                }
                "Td" -> {
                    val nums = stack.takeLastNumbers(2)
                    if (nums.size == 2) {
                        tmE = lineStartX + nums[0]
                        tmF = lineStartY + nums[1]
                        lineStartX = tmE; lineStartY = tmF
                    }
                    stack.clear()
                }
                "TD" -> {
                    val nums = stack.takeLastNumbers(2)
                    if (nums.size == 2) {
                        leading = nums[1]
                        tmE = lineStartX + nums[0]
                        tmF = lineStartY + nums[1]
                        lineStartX = tmE; lineStartY = tmF
                    }
                    stack.clear()
                }
                "T*" -> {
                    tmE = lineStartX
                    tmF = lineStartY - leading
                    lineStartY = tmF
                }
                "Tf" -> {
                    fontSize = stack.takeLastNumbers(1).firstOrNull() ?: fontSize
                    stack.clear()
                }
                "Tj" -> {
                    flush(stack.takeLastString() ?: "")
                    stack.clear()
                }
                "'" -> {
                    tmE = lineStartX
                    tmF = lineStartY - leading
                    lineStartY = tmF
                    flush(stack.takeLastString() ?: "")
                    stack.clear()
                }
                "\"" -> {
                    val strs = stack.filterIsInstance<Operand.Str>()
                    val nums = stack.filterIsInstance<Operand.Num>()
                    tmE = lineStartX
                    tmF = lineStartY - leading
                    lineStartY = tmF
                    flush(strs.lastOrNull()?.v ?: "")
                    stack.clear()
                    if (nums.isEmpty()) { /* aw ac 缺失时忽略 */ }
                }
                "TJ" -> {
                    // 数组里交替是字符串与数字；把所有字符串按序拼起来
                    val joined = stack.filterIsInstance<Operand.Str>().joinToString("") { it.v }
                    flush(joined)
                    stack.clear()
                }
                else -> stack.addLast(parseOperand(raw))
            }
        }
        return out
    }

    /** 取栈尾 n 个数字（跳过混在中间的字符串，容错） */
    private fun ArrayDeque<Operand>.takeLastNumbers(n: Int): List<Float> =
        filterIsInstance<Operand.Num>().takeLast(n).map { it.v }

    private fun ArrayDeque<Operand>.takeLastString(): String? =
        filterIsInstance<Operand.Str>().lastOrNull()?.v

    private fun parseOperand(tok: String): Operand =
        if (tok.startsWith("STR:")) Operand.Str(tok.removePrefix("STR:"))
        else tok.toFloatOrNull()?.let { Operand.Num(it) } ?: Operand.Str("")

    // ---------------------------------------------------------------- tokenizer

    /** 字符串 token 用 `STR:` 前缀标记，避免与操作符/数字混淆 */
    private fun tokenize(src: String, encoding: TextEncoding): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < src.length) {
            val c = src[i]
            when {
                c.isWhitespace() -> i++
                c == '(' -> {
                    val sb = StringBuilder()
                    i++
                    var depth = 1
                    while (i < src.length && depth > 0) {
                        val ch = src[i]
                        if (ch == '\\' && i + 1 < src.length) {
                            sb.append(ch).append(src[i + 1])
                            i += 2
                            continue
                        }
                        if (ch == '(') depth++
                        if (ch == ')') {
                            depth--
                            if (depth == 0) {
                                i++
                                break
                            }
                        }
                        sb.append(ch)
                        i++
                    }
                    out.add("STR:" + decodeLiteral(sb.toString(), encoding))
                }
                c == '<' && i + 1 < src.length && src[i + 1] == '<' -> i += 2
                c == '<' -> {
                    val end = src.indexOf('>', i)
                    if (end == -1) {
                        i++
                    } else {
                        out.add("STR:" + decodeHex(src.substring(i + 1, end), encoding))
                        i = end + 1
                    }
                }
                c == '[' || c == ']' -> i++
                c == ')' || c == '>' || c == '{' || c == '}' || c == '%' -> i++
                else -> {
                    val sb = StringBuilder()
                    while (i < src.length && !src[i].isWhitespace() && src[i] !in "()<>[]{}/%") {
                        sb.append(src[i]); i++
                    }
                    if (sb.isNotEmpty()) {
                        out.add(sb.toString())
                    } else {
                        // 兜底：单个定界符。**必须推进 i**，否则外层循环
                        // 永远停在这儿（曾经真的把测试挂死）。
                        i++
                    }
                }
            }
        }
        return out
    }

    /** 字面字符串 → 可读文本。处理转义与 UTF-16BE。 */
    private fun decodeLiteral(s: String, encoding: TextEncoding): String {
        val bytes = ArrayList<Byte>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    'n' -> { bytes.add(10); i += 2 }
                    'r' -> { bytes.add(13); i += 2 }
                    't' -> { bytes.add(9); i += 2 }
                    'b' -> { bytes.add(8); i += 2 }
                    'f' -> { bytes.add(12); i += 2 }
                    '\n' -> i += 2 // 续行反斜杠：直接吃掉
                    '(', ')', '\\' -> { bytes.add(n.code.toByte()); i += 2 }
                    in '0'..'7' -> {
                        var oct = ""
                        var j = i + 1
                        while (j < s.length && s[j] in '0'..'7' && oct.length < 3) {
                            oct += s[j]; j++
                        }
                        bytes.add(oct.toInt(8).coerceIn(0, 255).toByte())
                        i = j
                    }
                    else -> { bytes.add(n.code.toByte()); i += 2 }
                }
            } else {
                bytes.add(c.code.toByte())
                i++
            }
        }
        return decodeBytes(bytes.toByteArray(), encoding)
    }

    private fun decodeHex(hex: String, encoding: TextEncoding): String {
        val clean = hex.filter { it.isHexDigit() }
        if (clean.length < 2) return ""
        val padded = if (clean.length % 2 == 1) clean.dropLast(1) else clean
        val bytes = ByteArray(padded.length / 2) {
            padded.substring(it * 2, it * 2 + 2).toInt(16).toByte()
        }
        return decodeBytes(bytes, encoding)
    }

    private fun Char.isHexDigit() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    /**
     * 字节 → 文本。
     *
     * 优先级：BOM → UTF-16BE → Latin1。
     *
     * 教务系统 PDF（iText + `UniGB-UCS2-H` 等预定义双字节编码）写入的就是
     * UTF-16BE 且**不带 BOM**，只能靠"存在 0x00 字节且长度为偶数"判定。
     * 纯 ASCII 在 UTF-16BE 下是 `00 32 00 30 …`，高位一律为 0，判据稳定。
     */
    private fun decodeBytes(b: ByteArray, encoding: TextEncoding): String {
        if (b.isEmpty()) return ""
        // BOM 优先：显式声明大端 UTF-16
        if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) {
            return String(b, 2, b.size - 2, Charsets.UTF_16BE)
        }
        return when (encoding) {
            TextEncoding.UTF16BE -> String(b, Charsets.UTF_16BE)
            TextEncoding.LATIN1 -> String(b, Charsets.ISO_8859_1)
        }
    }
}
