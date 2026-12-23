package cn.campuslink.app.data.import

import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 最小 XLSX 读取器。
 *
 * 为什么不用 Apache POI：poi-ooxml 光依赖就有十几 MB，还要为 Java 8 时间 API
 * 开 desugaring，而我们要的只是"把第一张工作表读成字符串网格"。
 *
 * xlsx 本质是一个 zip，里面是 XML：
 *   xl/sharedStrings.xml        共享字符串池（单元格 `t="s"` 时按索引引用）
 *   xl/worksheets/sheet1.xml    第一张表
 *
 * 覆盖 `t="s"`（共享串）/ `t="inlineStr"`（内联串）/ `t="str"`（公式结果）/
 * 数值 / 布尔。这已经覆盖教务系统导出的全部实际形态。
 *
 * 解析用 `javax.xml.parsers`（Android 与 JVM 都有），所以这套逻辑
 * 可以在纯 JVM 单元测试里跑，不需要模拟器。
 */
internal object XlsxReader {

    fun read(bytes: ByteArray): List<List<String>> {
        val entries = unzip(bytes)

        val sheetBytes = pickSheet(entries)
            ?: throw ImportException(
                "COURSE_IMPORT_FORMAT_INVALID",
                "这个 xlsx 里找不到工作表，可能不是有效的 Excel 文件",
            )

        val shared = entries["xl/sharedStrings.xml"]
            ?.let { parseSharedStrings(it) }
            ?: emptyList()

        return parseSheet(sheetBytes, shared)
    }

    /** 只保留需要的条目，避免把整个 zip 解到内存 */
    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val wanted = mutableMapOf<String, ByteArray>()
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val name = entry.name
                    if (name == "xl/sharedStrings.xml" ||
                        name.startsWith("xl/worksheets/sheet")
                    ) {
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = zip.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                        }
                        wanted[name] = out.toByteArray()
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        } catch (e: Exception) {
            throw ImportException(
                "COURSE_IMPORT_FORMAT_INVALID",
                "无法读取该 xlsx（文件可能已损坏）：${e.message}",
            )
        }
        return wanted
    }

    /** sheet1 优先，否则取名字序最靠前的一张表 */
    private fun pickSheet(entries: Map<String, ByteArray>): ByteArray? =
        entries["xl/worksheets/sheet1.xml"]
            ?: entries.entries
                .filter { it.key.startsWith("xl/worksheets/sheet") }
                .minByOrNull { it.key }
                ?.value

    private fun parseSharedStrings(xml: ByteArray): List<String> {
        val doc = parse(xml)
        val out = mutableListOf<String>()
        val siNodes = doc.getElementsByTagName("si")
        for (i in 0 until siNodes.length) {
            val si = siNodes.item(i) as? Element ?: continue
            // 一个 <si> 里可能有多个 <r><t>（富文本分段），要拼起来
            val texts = si.getElementsByTagName("t")
            val sb = StringBuilder()
            for (j in 0 until texts.length) {
                sb.append(texts.item(j).textContent ?: "")
            }
            out.add(sb.toString())
        }
        return out
    }

    private fun parseSheet(xml: ByteArray, shared: List<String>): List<List<String>> {
        val doc = parse(xml)
        val rows = doc.getElementsByTagName("row")
        val grid = mutableListOf<List<String>>()

        for (i in 0 until rows.length) {
            val rowEl = rows.item(i) as? Element ?: continue
            val cells = mutableListOf<String>()
            var cursor = 0

            for (n in 0 until rowEl.childNodes.length) {
                val c = rowEl.childNodes.item(n) as? Element ?: continue
                if (localName(c) != "c") continue

                // 单元格引用（A1、B7…）决定列号；缺失时按出现顺序排
                val colIndex = refToColumn(c.getAttribute("r")) ?: cursor
                while (cells.size < colIndex) cells.add("")
                cells.add(cellValue(c, shared))
                cursor = colIndex + 1
            }

            if (cells.any { it.isNotBlank() }) grid.add(cells)
        }
        return grid
    }

    private fun cellValue(c: Element, shared: List<String>): String {
        val type = c.getAttribute("t")
        return when (type) {
            "s" -> {
                // 共享字符串：<v> 里是索引
                val v = firstChildText(c, "v") ?: return ""
                val idx = v.trim().toDoubleOrNull()?.toInt() ?: return ""
                shared.getOrElse(idx) { "" }
            }

            "inlineStr" -> {
                val isNode = firstChildElement(c, "is") ?: return ""
                val texts = isNode.getElementsByTagName("t")
                buildString {
                    for (j in 0 until texts.length) append(texts.item(j).textContent ?: "")
                }
            }

            "b" -> if (firstChildText(c, "v")?.trim() == "1") "是" else "否"

            else -> {
                // 数值与公式结果（t="str" 也在 <v> 里）
                val raw = firstChildText(c, "v") ?: ""
                trimNumber(raw)
            }
        }
    }

    /**
     * 去掉数值的 `.0` 尾巴。
     * Excel 里"第 1 节"存成 1 但读出来是 `1.0`，不处理会让节次解析全部失败。
     */
    private fun trimNumber(raw: String): String {
        val t = raw.trim()
        if (!t.contains('.')) return t
        val d = t.toDoubleOrNull() ?: return t
        return if (d == d.toLong().toDouble()) d.toLong().toString() else t
    }

    private fun refToColumn(ref: String): Int? {
        if (ref.isEmpty()) return null
        var col = 0
        var seen = false
        for (ch in ref) {
            if (ch in 'A'..'Z') {
                col = col * 26 + (ch - 'A' + 1)
                seen = true
            } else if (ch in 'a'..'z') {
                col = col * 26 + (ch - 'a' + 1)
                seen = true
            } else {
                break
            }
        }
        return if (seen) col - 1 else null
    }

    private fun localName(e: Element): String =
        e.localName ?: e.tagName.substringAfterLast(':')

    private fun firstChildElement(parent: Element, name: String): Element? {
        for (n in 0 until parent.childNodes.length) {
            val child = parent.childNodes.item(n)
            if (child is Element && localName(child) == name) return child
        }
        return null
    }

    private fun firstChildText(parent: Element, name: String): String? =
        firstChildElement(parent, name)?.textContent

    private fun parse(xml: ByteArray) = try {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            // 关闭外部实体：xlsx 来自用户，不能让解析器去取外部资源
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            isExpandEntityReferences = false
        }
        factory.newDocumentBuilder().parse(ByteArrayInputStream(xml))
    } catch (e: Exception) {
        throw ImportException(
            "COURSE_IMPORT_FORMAT_INVALID",
            "无法解析工作表内容：${e.message}",
        )
    }
}
