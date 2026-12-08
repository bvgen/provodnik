package ru.vladimir.reader.convert

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset

/** RTF (часто встречается под видом .doc): только текст и абзацы, жирный и курсив. */
object RtfConverter {

    private val skipDestinations = setOf(
        "fonttbl", "colortbl", "stylesheet", "info", "pict", "header", "footer", "headerl", "headerr",
        "headerf", "footerl", "footerr", "footerf", "listtable", "listoverridetable", "rsidtbl", "generator",
        "xmlnstbl", "themedata", "colorschememapping", "latentstyles", "datastore", "object", "fldinst",
        "filetbl", "revtbl", "pgdsctbl", "mmathPr", "footnote", "annotation", "bkmkstart", "bkmkend",
        "nonshppict", "shp", "shpinst", "sp", "wgrffmtfilter", "defchp", "defpap", "xe", "tc",
    )

    private class State(var skip: Boolean, var uc: Int, var bold: Boolean, var italic: Boolean)

    fun toHtml(data: ByteArray): String {
        var charset: Charset = Charset.forName("windows-1251")
        val out = StringBuilder()
        val para = StringBuilder()
        val pending = ByteArrayOutputStream() // байты \'hh, которые надо раскодировать вместе
        val stack = ArrayList<State>()
        var st = State(skip = false, uc = 1, bold = false, italic = false)
        var skipChars = 0
        var curBold = false
        var curItalic = false

        fun flushBytes() {
            if (pending.size() > 0) {
                appendText(para, String(pending.toByteArray(), charset), st, curBold, curItalic).also {
                    curBold = it.first; curItalic = it.second
                }
                pending.reset()
            }
        }
        fun emit(s: String) {
            flushBytes()
            if (st.skip) return
            val r = appendText(para, s, st, curBold, curItalic)
            curBold = r.first; curItalic = r.second
        }
        fun endPara() {
            flushBytes()
            if (curItalic) para.append("</i>")
            if (curBold) para.append("</b>")
            curBold = false; curItalic = false
            out.append("<div class=\"p\">").append(para).append("</div>")
            para.setLength(0)
        }

        var i = 0
        val n = data.size
        while (i < n) {
            val c = data[i].toInt() and 0xFF
            when {
                c == '{'.code -> {
                    flushBytes()
                    stack.add(State(st.skip, st.uc, st.bold, st.italic))
                    i++
                    // {\* ...} — необязательная часть, которую можно пропустить
                    if (i + 1 < n && data[i].toInt() == '\\'.code && data[i + 1].toInt() == '*'.code) {
                        st.skip = true
                    }
                }
                c == '}'.code -> {
                    flushBytes()
                    if (stack.isNotEmpty()) st = stack.removeAt(stack.size - 1)
                    i++
                }
                c == '\\'.code -> {
                    i++
                    if (i >= n) break
                    val ch = data[i].toInt() and 0xFF
                    if (ch.toChar().isLetter()) {
                        val ws = i
                        while (i < n && (data[i].toInt() and 0xFF).toChar().let { it in 'a'..'z' || it in 'A'..'Z' }) i++
                        val word = String(data, ws, i - ws, Charsets.US_ASCII)
                        var param: Int? = null
                        if (i < n && (data[i].toInt() == '-'.code || data[i].toInt().toChar().isDigit())) {
                            val ps = i
                            i++
                            while (i < n && data[i].toInt().toChar().isDigit()) i++
                            param = String(data, ps, i - ps, Charsets.US_ASCII).toIntOrNull()
                        }
                        if (i < n && data[i].toInt() == ' '.code) i++
                        if (skipChars > 0 && word != "u") { skipChars--; continue }
                        when (word) {
                            in skipDestinations -> { flushBytes(); st.skip = true }
                            "ansicpg" -> param?.let { cp ->
                                runCatching { Charset.forName("windows-$cp") }.getOrNull()?.let { charset = it }
                            }
                            "par", "sect", "row" -> if (!st.skip) endPara()
                            "cell" -> if (!st.skip) endPara()
                            "line" -> emit("\n")
                            "tab" -> emit("\t")
                            "page" -> if (!st.skip) { endPara(); out.append("<hr class=\"pb\">") }
                            "emdash" -> emit("—")
                            "endash" -> emit("–")
                            "bullet" -> emit("•")
                            "lquote" -> emit("‘")
                            "rquote" -> emit("’")
                            "ldblquote" -> emit("«")
                            "rdblquote" -> emit("»")
                            "uc" -> st.uc = param ?: 1
                            "u" -> {
                                var code = param ?: 0
                                if (code < 0) code += 65536
                                emit(code.toChar().toString())
                                skipChars = st.uc
                            }
                            "b" -> { flushBytes(); st.bold = param != 0 }
                            "i" -> { flushBytes(); st.italic = param != 0 }
                            "plain" -> { flushBytes(); st.bold = false; st.italic = false }
                        }
                    } else {
                        i++
                        when (ch.toChar()) {
                            '\'' -> {
                                if (i + 1 < n) {
                                    val hex = String(data, i, 2, Charsets.US_ASCII).toIntOrNull(16)
                                    i += 2
                                    if (skipChars > 0) { skipChars-- } else if (hex != null && !st.skip) pending.write(hex)
                                }
                            }
                            '\\', '{', '}' -> emit(ch.toChar().toString())
                            '~' -> emit(" ")
                            '-' -> {}
                            '_' -> emit("‑")
                            '\n', '\r' -> if (!st.skip) endPara()
                            '*' -> st.skip = true
                        }
                    }
                }
                c == '\r'.code || c == '\n'.code -> i++
                else -> {
                    if (skipChars > 0) { skipChars--; i++; continue }
                    if (!st.skip) {
                        if (c < 0x80) emit(c.toChar().toString()) else pending.write(c)
                    }
                    i++
                }
            }
        }
        flushBytes()
        if (para.isNotEmpty()) endPara()
        return Html.page(out.toString())
    }

    private fun appendText(
        sb: StringBuilder, s: String, st: State, curBold: Boolean, curItalic: Boolean,
    ): Pair<Boolean, Boolean> {
        if (st.skip || s.isEmpty()) return curBold to curItalic
        var b = curBold
        var it = curItalic
        if (b != st.bold || it != st.italic) {
            if (it) sb.append("</i>")
            if (b) sb.append("</b>")
            b = st.bold; it = st.italic
            if (b) sb.append("<b>")
            if (it) sb.append("<i>")
        }
        sb.append(Html.escape(s))
        return b to it
    }
}
