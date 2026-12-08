package ru.vladimir.reader.convert

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.Base64
import java.util.zip.ZipInputStream

/**
 * Превращает .docx в простой HTML: абзацы, заголовки, жирный/курсив/подчёркивание,
 * размер и цвет шрифта, выравнивание, списки, таблицы и картинки.
 */
object DocxConverter {

    private const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"

    fun toHtml(input: InputStream): String {
        val files = HashMap<String, ByteArray>()
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (!e.isDirectory) files[e.name.trimStart('/')] = zip.readBytes()
            }
        }
        val main = findMainPart(files) ?: throw IllegalArgumentException("Это не документ Word (.docx)")
        val dir = main.substringBeforeLast('/', "")
        val relsPath = (if (dir.isEmpty()) "" else "$dir/") + "_rels/" + main.substringAfterLast('/') + ".rels"
        val ctx = Ctx(
            files = files,
            rels = files[relsPath]?.let { parseRels(it, dir) } ?: emptyMap(),
            styles = files[(if (dir.isEmpty()) "" else "$dir/") + "styles.xml"]?.let { parseStyles(it) } ?: Styles(),
            numbering = files[(if (dir.isEmpty()) "" else "$dir/") + "numbering.xml"]?.let { parseNumbering(it) } ?: Numbering(),
        )
        val body = StringBuilder()
        Converter(ctx).convert(files.getValue(main), body)
        return Html.page(body.toString())
    }

    private fun findMainPart(files: Map<String, ByteArray>): String? {
        if (files.containsKey("word/document.xml")) return "word/document.xml"
        // Нестандартное имя: ищем по [Content_Types].xml
        val ct = files["[Content_Types].xml"] ?: return null
        val p = parser(ct)
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.START_TAG && p.name == "Override") {
                val type = p.getAttributeValue(null, "ContentType") ?: continue
                if (type.contains("wordprocessingml.document.main")) {
                    return p.getAttributeValue(null, "PartName")?.trimStart('/')
                }
            }
        }
        return null
    }

    private fun parser(bytes: ByteArray): XmlPullParser {
        val f = XmlPullParserFactory.newInstance()
        f.isNamespaceAware = true
        val p = f.newPullParser()
        p.setInput(ByteArrayInputStream(bytes), null)
        return p
    }

    private fun XmlPullParser.w(name: String): String? = getAttributeValue(W, name)

    private fun XmlPullParser.skipSubtree() {
        var depth = 1
        while (depth > 0) {
            when (next()) {
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> return
            }
        }
    }

    private fun isOn(v: String?): Boolean = v == null || (v != "0" && v != "false" && v != "off" && v != "none")

    // ---------- связи, стили, нумерация ----------

    private fun parseRels(bytes: ByteArray, dir: String): Map<String, String> {
        val map = HashMap<String, String>()
        val p = parser(bytes)
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.START_TAG && p.name == "Relationship") {
                val id = p.getAttributeValue(null, "Id") ?: continue
                val target = p.getAttributeValue(null, "Target") ?: continue
                if (p.getAttributeValue(null, "TargetMode") == "External") continue
                map[id] = resolvePath(dir, target)
            }
        }
        return map
    }

    private fun resolvePath(dir: String, target: String): String {
        if (target.startsWith("/")) return target.trimStart('/')
        val parts = ArrayList<String>()
        if (dir.isNotEmpty()) parts.addAll(dir.split('/'))
        for (seg in target.split('/')) {
            when (seg) {
                "", "." -> {}
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts.add(seg)
            }
        }
        return parts.joinToString("/")
    }

    class Styles(
        val headingLevels: Map<String, Int> = emptyMap(),
        /** styleId → (numId, ilvl) для списков, заданных стилем */
        val numbering: Map<String, Pair<String, Int>> = emptyMap(),
    )

    private fun parseStyles(bytes: ByteArray): Styles {
        val names = HashMap<String, String>()
        val numIds = HashMap<String, String>()
        val ilvls = HashMap<String, Int>()
        val based = HashMap<String, String>()
        val outline = HashMap<String, Int>()
        val p = parser(bytes)
        var cur: String? = null
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType != XmlPullParser.START_TAG) continue
            when (p.name) {
                "style" -> cur = if (p.w("type") == "paragraph") p.w("styleId") else null
                "name" -> cur?.let { id -> p.w("val")?.let { names[id] = it.lowercase() } }
                "basedOn" -> cur?.let { id -> p.w("val")?.let { based[id] = it } }
                "outlineLvl" -> cur?.let { id -> p.w("val")?.toIntOrNull()?.let { outline[id] = it + 1 } }
                "numId" -> cur?.let { id -> p.w("val")?.let { numIds[id] = it } }
                "ilvl" -> cur?.let { id -> p.w("val")?.toIntOrNull()?.let { ilvls[id] = it } }
            }
        }
        val styleNum = HashMap<String, Pair<String, Int>>()
        for (id in names.keys) {
            var s: String? = id
            var guard = 0
            while (s != null && guard++ < 10) {
                val num = numIds[s]
                if (num != null) {
                    if (num != "0") styleNum[id] = num to (ilvls[s] ?: ilvls[id] ?: 0)
                    break
                }
                s = based[s]
            }
        }
        val result = HashMap<String, Int>()
        for (id in names.keys + outline.keys) {
            var s: String? = id
            var level = 0
            var guard = 0
            while (s != null && level == 0 && guard++ < 10) {
                val n = names[s]
                level = when {
                    n == "title" -> 1
                    n == "subtitle" -> 2
                    n != null && n.startsWith("heading ") -> n.removePrefix("heading ").trim().toIntOrNull() ?: 0
                    else -> outline[s] ?: 0
                }
                s = based[s]
            }
            if (level in 1..9) result[id] = level.coerceAtMost(6)
        }
        return Styles(result, styleNum)
    }

    class Level(val fmt: String, val text: String, val start: Int)

    class Numbering(
        val numToAbstract: Map<String, String> = emptyMap(),
        val abstractLevels: Map<String, Map<Int, Level>> = emptyMap(),
        val overrides: Map<String, Map<Int, Int>> = emptyMap(),
    ) {
        fun level(numId: String, ilvl: Int): Level? =
            numToAbstract[numId]?.let { abstractLevels[it] }?.get(ilvl)
    }

    private fun parseNumbering(bytes: ByteArray): Numbering {
        val numToAbs = HashMap<String, String>()
        val absLevels = HashMap<String, HashMap<Int, Level>>()
        val overrides = HashMap<String, HashMap<Int, Int>>()
        val p = parser(bytes)
        var absId: String? = null
        var numId: String? = null
        var lvl = -1
        var fmt = "decimal"
        var text = "%1."
        var start = 1
        var overrideLvl = -1
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.START_TAG) {
                when (p.name) {
                    "abstractNum" -> { absId = p.w("abstractNumId"); numId = null }
                    "num" -> { numId = p.w("numId"); absId = null }
                    "abstractNumId" -> numId?.let { n -> p.w("val")?.let { numToAbs[n] = it } }
                    "lvlOverride" -> overrideLvl = p.w("ilvl")?.toIntOrNull() ?: -1
                    "startOverride" -> if (numId != null && overrideLvl >= 0) {
                        p.w("val")?.toIntOrNull()?.let { overrides.getOrPut(numId!!) { HashMap() }[overrideLvl] = it }
                    }
                    "lvl" -> if (absId != null) {
                        lvl = p.w("ilvl")?.toIntOrNull() ?: 0
                        fmt = "decimal"; text = "%${lvl + 1}."; start = 1
                    }
                    "numFmt" -> if (lvl >= 0) fmt = p.w("val") ?: fmt
                    "lvlText" -> if (lvl >= 0) text = p.w("val") ?: text
                    "start" -> if (lvl >= 0) start = p.w("val")?.toIntOrNull() ?: 1
                }
            } else if (p.eventType == XmlPullParser.END_TAG) {
                when (p.name) {
                    "lvl" -> if (absId != null && lvl >= 0) {
                        absLevels.getOrPut(absId!!) { HashMap() }[lvl] = Level(fmt, text, start)
                        lvl = -1
                    }
                    "abstractNum" -> absId = null
                    "num" -> numId = null
                    "lvlOverride" -> overrideLvl = -1
                }
            }
        }
        return Numbering(numToAbs, absLevels, overrides)
    }

    private class Ctx(
        val files: Map<String, ByteArray>,
        val rels: Map<String, String>,
        val styles: Styles,
        val numbering: Numbering,
    )

    // ---------- основной разбор ----------

    private class Para {
        val sb = StringBuilder()
        var style: String? = null
        var align: String? = null
        var indentPt = 0f
        var firstLinePt = 0f
        var numId: String? = null
        var ilvl = 0
        var ilvlSet = false
        var pageBreakBefore = false
    }

    private class Run {
        var bold = false
        var italic = false
        var underline = false
        var strike = false
        var sizePt = 0f
        var color: String? = null
        var highlight: String? = null
        var vert: String? = null
        var hidden = false
        var caps = false
    }

    private class Converter(val ctx: Ctx) {
        private val outs = ArrayList<StringBuilder>()
        private val paras = ArrayList<Para>()
        private var run: Run? = null
        private var cellSpan = 1
        private val counters = HashMap<String, IntArray>()
        private var lastImageWidth = 0

        private val top get() = outs[outs.size - 1]

        fun convert(xml: ByteArray, root: StringBuilder) {
            outs.add(root)
            val p = parser(xml)
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                when (p.eventType) {
                    XmlPullParser.START_TAG -> start(p)
                    XmlPullParser.END_TAG -> end(p)
                }
            }
        }

        private fun start(p: XmlPullParser) {
            val ns = p.namespace
            val name = p.name
            if (ns == "http://schemas.openxmlformats.org/markup-compatibility/2006" && name == "Fallback") {
                p.skipSubtree(); return
            }
            if (ns == "urn:schemas-microsoft-com:vml" && name == "imagedata") {
                val id = p.getAttributeValue("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id")
                image(id); return
            }
            if (name == "extent" && ns?.contains("wordprocessingDrawing") == true) {
                lastImageWidth = ((p.getAttributeValue(null, "cx")?.toLongOrNull() ?: 0L) / 9525L).toInt()
                return
            }
            if (name == "blip" && ns?.contains("drawingml") == true) {
                image(p.getAttributeValue("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "embed"))
                return
            }
            if (ns != W) return
            when (name) {
                "p" -> {
                    val para = Para()
                    paras.add(para)
                    outs.add(para.sb)
                }
                "pPr" -> parsePPr(p)
                "r" -> run = Run()
                "rPr" -> {
                    val r = run
                    if (r != null) parseRPr(p, r) else p.skipSubtree()
                }
                "t" -> {
                    val text = p.nextText() ?: ""
                    text(text)
                }
                "tab", "ptab" -> if (run != null) text("\t")
                "br", "cr" -> if (run != null) {
                    if (p.w("type") == "page") top.append("<hr class=\"pb\">") else top.append("<br>")
                }
                "noBreakHyphen" -> text("‑")
                "softHyphen" -> text("­")
                "sym" -> text("•")
                "del", "delText", "instrText", "delInstrText", "fldData", "footnoteReference",
                "endnoteReference", "commentReference", "sectPr", "rPrChange", "pPrChange", "tblPr", "tblGrid" ->
                    p.skipSubtree()
                "tbl" -> top.append("<div class=\"tw\"><table>")
                "tr" -> top.append("<tr>")
                "tc" -> {
                    cellSpan = 1
                    outs.add(StringBuilder())
                }
                "gridSpan" -> cellSpan = p.w("val")?.toIntOrNull() ?: 1
                "tcPr" -> parseTcPr(p)
            }
        }

        private fun end(p: XmlPullParser) {
            if (p.namespace != W) return
            when (p.name) {
                "p" -> {
                    val para = paras.removeAt(paras.size - 1)
                    outs.removeAt(outs.size - 1)
                    writePara(para)
                }
                "r" -> run = null
                "tbl" -> top.append("</table></div>")
                "tr" -> top.append("</tr>")
                "tc" -> {
                    val content = outs.removeAt(outs.size - 1)
                    top.append(if (cellSpan > 1) "<td colspan=\"$cellSpan\">" else "<td>")
                    top.append(content).append("</td>")
                    cellSpan = 1
                }
            }
        }

        private fun parseTcPr(p: XmlPullParser) {
            var depth = 1
            while (depth > 0) {
                when (p.next()) {
                    XmlPullParser.START_TAG -> {
                        depth++
                        if (p.name == "gridSpan") cellSpan = p.w("val")?.toIntOrNull() ?: 1
                    }
                    XmlPullParser.END_TAG -> depth--
                    XmlPullParser.END_DOCUMENT -> return
                }
            }
        }

        private fun parsePPr(p: XmlPullParser) {
            val para = paras.lastOrNull()
            var depth = 1
            while (depth > 0) {
                when (p.next()) {
                    XmlPullParser.START_TAG -> {
                        depth++
                        if (para == null) continue
                        when (p.name) {
                            "pStyle" -> para.style = p.w("val")
                            "jc" -> para.align = when (p.w("val")) {
                                "center" -> "center"
                                "right", "end" -> "right"
                                "both", "distribute" -> "justify"
                                else -> null
                            }
                            "ind" -> {
                                val left = (p.w("left") ?: p.w("start"))?.toFloatOrNull() ?: 0f
                                para.indentPt = left / 20f
                                val first = p.w("firstLine")?.toFloatOrNull()
                                val hanging = p.w("hanging")?.toFloatOrNull()
                                para.firstLinePt = when {
                                    first != null -> first / 20f
                                    hanging != null -> -hanging / 20f
                                    else -> 0f
                                }
                            }
                            "numId" -> para.numId = p.w("val")
                            "ilvl" -> { para.ilvl = p.w("val")?.toIntOrNull() ?: 0; para.ilvlSet = true }
                            "pageBreakBefore" -> para.pageBreakBefore = isOn(p.w("val"))
                            "rPr", "sectPr", "pPrChange" -> { p.skipSubtree(); depth-- }
                        }
                    }
                    XmlPullParser.END_TAG -> depth--
                    XmlPullParser.END_DOCUMENT -> return
                }
            }
        }

        private fun parseRPr(p: XmlPullParser, r: Run) {
            var depth = 1
            while (depth > 0) {
                when (p.next()) {
                    XmlPullParser.START_TAG -> {
                        depth++
                        val v = p.w("val")
                        when (p.name) {
                            "b" -> r.bold = isOn(v)
                            "i" -> r.italic = isOn(v)
                            "u" -> r.underline = isOn(v)
                            "strike", "dstrike" -> r.strike = isOn(v)
                            "sz" -> v?.toFloatOrNull()?.let { r.sizePt = it / 2f }
                            "color" -> r.color = v?.takeIf { it.length == 6 && it != "auto" }
                            "highlight" -> r.highlight = v?.takeIf { it != "none" }
                            "shd" -> p.w("fill")?.takeIf { it.length == 6 && it != "auto" && it != "FFFFFF" }
                                ?.let { r.highlight = "#$it" }
                            "vertAlign" -> r.vert = v
                            "vanish" -> r.hidden = isOn(v)
                            "caps" -> r.caps = isOn(v)
                            "rPrChange" -> { p.skipSubtree(); depth-- }
                        }
                    }
                    XmlPullParser.END_TAG -> depth--
                    XmlPullParser.END_DOCUMENT -> return
                }
            }
        }

        private fun text(s: String) {
            if (s.isEmpty()) return
            val r = run ?: Run()
            if (r.hidden) return
            val body = Html.escape(if (r.caps) s.uppercase() else s)
            val css = StringBuilder()
            if (r.sizePt > 0f) css.append("font-size:").append(fmt(r.sizePt)).append("pt;")
            r.color?.let { if (it != "000000") css.append("color:#").append(it).append(';') }
            r.highlight?.let { css.append("background:").append(it).append(';') }
            val sb = top
            val open = ArrayList<String>()
            fun tag(t: String) { sb.append('<').append(t).append('>'); open.add(t) }
            if (css.isNotEmpty()) { sb.append("<span style=\"").append(css).append("\">"); open.add("span") }
            if (r.bold) tag("b")
            if (r.italic) tag("i")
            if (r.underline) tag("u")
            if (r.strike) tag("s")
            when (r.vert) {
                "superscript" -> tag("sup")
                "subscript" -> tag("sub")
            }
            sb.append(body)
            for (t in open.asReversed()) sb.append("</").append(t).append('>')
        }

        private fun image(relId: String?) {
            val path = relId?.let { ctx.rels[it] } ?: return
            val bytes = ctx.files[path] ?: return
            val mime = when (path.substringAfterLast('.').lowercase()) {
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                "gif" -> "image/gif"
                "bmp" -> "image/bmp"
                "webp" -> "image/webp"
                "svg" -> "image/svg+xml"
                else -> return // EMF/WMF браузер показать не умеет
            }
            val w = lastImageWidth
            lastImageWidth = 0
            top.append("<img src=\"data:").append(mime).append(";base64,")
                .append(Base64.getEncoder().encodeToString(bytes)).append('"')
            if (w in 1..5000) top.append(" style=\"width:").append(w).append("px\"")
            top.append('>')
        }

        private fun writePara(para: Para) {
            val sb = top
            if (para.pageBreakBefore) sb.append("<hr class=\"pb\">")
            val level = para.style?.let { ctx.styles.headingLevels[it] } ?: 0
            val styleNum = para.style?.let { ctx.styles.numbering[it] }
            if (para.numId == null && styleNum != null) {
                para.numId = styleNum.first
                if (!para.ilvlSet) para.ilvl = styleNum.second
            }
            val tag = if (level > 0) "h$level" else "div"
            val css = StringBuilder()
            para.align?.let { css.append("text-align:").append(it).append(';') }
            val prefix = para.numId?.let { listPrefix(it, para.ilvl) }
            var indent = para.indentPt
            if (prefix != null && indent == 0f) indent = 18f * (para.ilvl + 1)
            if (indent > 0f) css.append("margin-left:").append(fmt(indent.coerceAtMost(200f))).append("pt;")
            if (para.firstLinePt != 0f && prefix == null) {
                css.append("text-indent:").append(fmt(para.firstLinePt.coerceIn(-200f, 200f))).append("pt;")
            }
            sb.append('<').append(tag)
            if (tag == "div") sb.append(" class=\"p\"")
            if (css.isNotEmpty()) sb.append(" style=\"").append(css).append('"')
            sb.append('>')
            if (prefix != null) sb.append(Html.escape(prefix)).append(' ')
            sb.append(para.sb)
            sb.append("</").append(tag).append('>')
        }

        private fun listPrefix(numId: String, ilvl: Int): String? {
            if (numId == "0") return null
            val lvl = ctx.numbering.level(numId, ilvl) ?: return "•"
            if (lvl.fmt == "bullet") {
                val t = lvl.text
                return if (t.isEmpty() || t[0].code in 0xF000..0xF0FF) "•" else t
            }
            if (lvl.fmt == "none") return null
            val c = counters.getOrPut(numId) {
                IntArray(9) { i ->
                    (ctx.numbering.overrides[numId]?.get(i) ?: ctx.numbering.level(numId, i)?.start ?: 1) - 1
                }
            }
            val i = ilvl.coerceIn(0, 8)
            c[i]++
            for (j in i + 1 until 9) {
                c[j] = (ctx.numbering.overrides[numId]?.get(j) ?: ctx.numbering.level(numId, j)?.start ?: 1) - 1
            }
            var text = lvl.text
            for (k in 0..i) {
                val f = ctx.numbering.level(numId, k)?.fmt ?: "decimal"
                text = text.replace("%${k + 1}", formatNumber(c[k].coerceAtLeast(1), f))
            }
            return text
        }

        private fun fmt(v: Float): String =
            if (v == v.toInt().toFloat()) v.toInt().toString() else String.format(java.util.Locale.US, "%.1f", v)
    }

    fun formatNumber(n: Int, fmt: String): String = when (fmt) {
        "lowerLetter" -> letters(n).lowercase()
        "upperLetter" -> letters(n)
        "lowerRoman" -> roman(n).lowercase()
        "upperRoman" -> roman(n)
        "russianLower" -> cyr(n)
        "russianUpper" -> cyr(n).uppercase()
        else -> n.toString()
    }

    private fun letters(n: Int): String {
        val ch = 'A' + (n - 1) % 26
        return ch.toString().repeat((n - 1) / 26 + 1)
    }

    private fun cyr(n: Int): String {
        val abc = "абвгдежзиклмнопрстуфхцчшщэюя"
        return abc[(n - 1) % abc.length].toString().repeat((n - 1) / abc.length + 1)
    }

    private fun roman(n: Int): String {
        if (n <= 0 || n >= 4000) return n.toString()
        val vals = intArrayOf(1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1)
        val syms = arrayOf("M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I")
        var x = n
        val sb = StringBuilder()
        for (i in vals.indices) while (x >= vals[i]) { sb.append(syms[i]); x -= vals[i] }
        return sb.toString()
    }
}
