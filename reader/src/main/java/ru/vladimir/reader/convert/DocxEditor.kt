package ru.vladimir.reader.convert

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/**
 * Правка текста .docx с сохранением оформления.
 * Документ показывается как текст: один абзац — одна строка. При сохранении меняются только
 * те абзацы, чей текст изменился; их оформление берётся из первого фрагмента абзаца.
 * Новые строки становятся новыми абзацами с оформлением соседнего абзаца.
 */
class DocxEditor private constructor(
    private val entries: List<Pair<ZipEntry, ByteArray>>,
    private val mainPath: String,
    private val dom: Document,
    private val paras: List<Element>,
) {
    /** Текст для редактора: абзацы через перевод строки. */
    val text: String = paras.joinToString("\n") { paraText(it) }

    /** Собирает новый .docx. Бросает исключение, если результат не прошёл проверку. */
    fun save(newText: String): ByteArray {
        val oldLines = paras.map { paraText(it) }
        val newLines = newText.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        apply(oldLines, newLines)
        // Что должно получиться (абзацы с картинками и т.п. не удаляются, а очищаются)
        val expected = topLevelParas(dom).joinToString("\n") { paraText(it) }
        val xml = serialize(dom)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((e, data) in entries) {
                val bytes = if (e.name.trimStart('/') == mainPath) xml else data
                val ne = ZipEntry(e.name)
                if (e.method == ZipEntry.STORED) {
                    ne.method = ZipEntry.STORED
                    ne.size = bytes.size.toLong()
                    ne.compressedSize = bytes.size.toLong()
                    ne.crc = CRC32().also { it.update(bytes) }.value
                }
                zip.putNextEntry(ne)
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        val result = out.toByteArray()
        // Проверка: новый файл открывается и в нём ровно тот текст, что ввели
        val check = open(result).text
        if (normalize(check) != normalize(expected)) {
            throw IllegalStateException("Не удалось сохранить без искажений, файл не изменён")
        }
        DocxConverter.toHtml(ByteArrayInputStream(result))
        return result
    }

    private fun normalize(s: String) = s.replace(' ', ' ').trimEnd('\n')

    // ---------- применение изменений ----------

    private fun apply(old: List<String>, new: List<String>) {
        // Общее начало и конец отбрасываем, середину сравниваем построчно
        var start = 0
        while (start < old.size && start < new.size && old[start] == new[start]) start++
        var endOld = old.size
        var endNew = new.size
        while (endOld > start && endNew > start && old[endOld - 1] == new[endNew - 1]) { endOld--; endNew-- }

        val ops = diff(old.subList(start, endOld), new.subList(start, endNew))
        var oi = start
        var ni = start
        var lastPara: Element? = if (start > 0) paras[start - 1] else null
        var i = 0
        while (i < ops.size) {
            if (ops[i] == Op.KEEP) {
                lastPara = paras[oi]; oi++; ni++; i++; continue
            }
            // Группа изменений: сколько удалено старых и сколько добавлено новых строк
            var dels = 0
            var adds = 0
            while (i < ops.size && ops[i] != Op.KEEP) {
                if (ops[i] == Op.DEL) dels++ else adds++
                i++
            }
            val pairs = minOf(dels, adds)
            for (k in 0 until pairs) {
                setParaText(paras[oi + k], new[ni + k])
                lastPara = paras[oi + k]
            }
            for (k in pairs until dels) deletePara(paras[oi + k])
            for (k in pairs until adds) {
                val ref = lastPara ?: paras.getOrNull(oi + dels) ?: paras.firstOrNull()
                lastPara = insertPara(ref, lastPara, new[ni + k])
            }
            oi += dels
            ni += adds
        }
    }

    private enum class Op { KEEP, DEL, ADD }

    private fun diff(a: List<String>, b: List<String>): List<Op> {
        val n = a.size
        val m = b.size
        if (n == 0) return List(m) { Op.ADD }
        if (m == 0) return List(n) { Op.DEL }
        if (n.toLong() * m > 4_000_000L) {
            // Слишком много изменений сразу — сопоставляем по порядку
            return List(n) { Op.DEL } + List(m) { Op.ADD }
        }
        val lcs = Array(n + 1) { IntArray(m + 1) }
        for (x in n - 1 downTo 0) for (y in m - 1 downTo 0) {
            lcs[x][y] = if (a[x] == b[y]) lcs[x + 1][y + 1] + 1 else maxOf(lcs[x + 1][y], lcs[x][y + 1])
        }
        val ops = ArrayList<Op>()
        var x = 0
        var y = 0
        while (x < n && y < m) {
            when {
                a[x] == b[y] -> { ops.add(Op.KEEP); x++; y++ }
                lcs[x + 1][y] >= lcs[x][y + 1] -> { ops.add(Op.DEL); x++ }
                else -> { ops.add(Op.ADD); y++ }
            }
        }
        while (x < n) { ops.add(Op.DEL); x++ }
        while (y < m) { ops.add(Op.ADD); y++ }
        return ops
    }

    private fun setParaText(p: Element, text: String) {
        val runs = textRuns(p)
        val target: Element = runs.firstOrNull() ?: run {
            val r = dom.createElementNS(W, "w:r")
            child(p, "pPr")?.let { pPr ->
                child(pPr, "rPr")?.let { r.appendChild(cleanRPr(it.cloneNode(true) as Element)) }
            }
            p.appendChild(r)
            r
        }
        // Убираем старый текст из всех фрагментов
        for (r in runs) {
            for (c in childElements(r)) {
                if (c.namespaceURI == W && c.localName in TEXT_PARTS) r.removeChild(c)
            }
        }
        // Пишем новый текст в первый фрагмент
        val pieces = text.split('\t')
        for ((idx, piece) in pieces.withIndex()) {
            if (idx > 0) target.appendChild(dom.createElementNS(W, "w:tab"))
            if (piece.isNotEmpty()) {
                val t = dom.createElementNS(W, "w:t")
                t.setAttributeNS(XML_NS, "xml:space", "preserve")
                t.textContent = piece
                target.appendChild(t)
            }
        }
    }

    private fun deletePara(p: Element) {
        val parent = p.parentNode ?: return
        val protectedPara = hasAny(p, PROTECTED) ||
            (child(p, "pPr")?.let { child(it, "sectPr") } != null) ||
            (parent is Element && parent.localName == "tc" && childElements(parent).count { it.localName == "p" } <= 1) ||
            (parent is Element && parent.localName == "body" && childElements(parent).count { it.localName == "p" } <= 1)
        if (protectedPara) setParaText(p, "") else parent.removeChild(p)
    }

    /** Новый абзац после [after] (или перед первым абзацем), оформление — как у [ref]. */
    private fun insertPara(ref: Element?, after: Element?, text: String): Element {
        val p = dom.createElementNS(W, "w:p")
        if (ref != null) {
            child(ref, "pPr")?.let { pPr ->
                val copy = pPr.cloneNode(true) as Element
                for (c in childElements(copy)) {
                    if (c.localName == "sectPr" || c.localName == "pPrChange") copy.removeChild(c)
                }
                child(copy, "rPr")?.let { cleanRPr(it) }
                p.appendChild(copy)
            }
            val r = dom.createElementNS(W, "w:r")
            textRuns(ref).firstOrNull()?.let { child(it, "rPr") }?.let { r.appendChild(cleanRPr(it.cloneNode(true) as Element)) }
            r.appendChild(dom.createElementNS(W, "w:t")) // чтобы текст попал именно в этот фрагмент
            p.appendChild(r)
        }
        when {
            after != null -> after.parentNode.insertBefore(p, after.nextSibling)
            ref != null -> ref.parentNode.insertBefore(p, ref)
            else -> body().let { b ->
                val sect = childElements(b).lastOrNull { it.localName == "sectPr" }
                b.insertBefore(p, sect)
            }
        }
        setParaText(p, text)
        return p
    }

    private fun cleanRPr(rPr: Element): Element {
        for (c in childElements(rPr)) {
            if (c.localName in setOf("ins", "del", "rPrChange", "moveFrom", "moveTo")) rPr.removeChild(c)
        }
        return rPr
    }

    private fun body(): Element =
        dom.getElementsByTagNameNS(W, "body").item(0) as? Element ?: dom.documentElement

    /** Фрагменты (w:r) абзаца, в которых есть видимый текст или которые могут его содержать. */
    private fun textRuns(p: Element): List<Element> {
        val result = ArrayList<Element>()
        fun walk(n: Element) {
            for (c in childElements(n)) {
                if (isSkipped(c)) continue
                if (c.namespaceURI == W && c.localName == "r") {
                    if (childElements(c).any { it.namespaceURI == W && it.localName in TEXT_PARTS }) result.add(c)
                    continue
                }
                walk(c)
            }
        }
        walk(p)
        return result
    }

    companion object {
        private const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        private const val MC = "http://schemas.openxmlformats.org/markup-compatibility/2006"
        private const val XML_NS = "http://www.w3.org/XML/1998/namespace"
        private val TEXT_PARTS = setOf("t", "tab", "br", "cr", "noBreakHyphen", "softHyphen")
        private val PROTECTED = setOf("drawing", "pict", "object", "fldChar", "fldSimple", "txbxContent")

        fun open(zipBytes: ByteArray): DocxEditor {
            val entries = ArrayList<Pair<ZipEntry, ByteArray>>()
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    entries.add(e to (if (e.isDirectory) ByteArray(0) else zip.readBytes()))
                }
            }
            val names = entries.map { it.first.name.trimStart('/') }
            val main = if ("word/document.xml" in names) "word/document.xml"
            else throw IllegalArgumentException("Это не документ Word (.docx)")
            val xml = entries.first { it.first.name.trimStart('/') == main }.second
            val f = DocumentBuilderFactory.newInstance()
            f.isNamespaceAware = true
            val dom = f.newDocumentBuilder().parse(ByteArrayInputStream(xml))
            return DocxEditor(entries, main, dom, topLevelParas(dom))
        }

        private fun topLevelParas(dom: Document): List<Element> {
            val all = dom.getElementsByTagNameNS(W, "p")
            val paras = ArrayList<Element>()
            for (i in 0 until all.length) {
                val p = all.item(i) as Element
                if (isTopLevel(p)) paras.add(p)
            }
            return paras
        }

        private fun isTopLevel(p: Element): Boolean {
            var n: Node? = p.parentNode
            while (n != null && n is Element) {
                if (n.namespaceURI == W && (n.localName == "p" || n.localName == "del")) return false
                if (n.namespaceURI == MC && n.localName == "Fallback") return false
                if (n.namespaceURI == W && n.localName == "body") return true
                n = n.parentNode
            }
            return false
        }

        private fun isSkipped(e: Element): Boolean =
            (e.namespaceURI == W && e.localName in setOf("del", "pPr", "rPr", "instrText", "delText", "p", "moveFrom")) ||
                (e.namespaceURI == MC && e.localName == "Fallback")

        fun paraText(p: Element): String {
            val sb = StringBuilder()
            fun walk(n: Element) {
                for (c in childElements(n)) {
                    if (isSkipped(c)) continue
                    if (c.namespaceURI == W) {
                        when (c.localName) {
                            "t" -> { sb.append(c.textContent); continue }
                            "tab" -> { if ((c.parentNode as? Element)?.localName == "r") sb.append('\t'); continue }
                            "br", "cr" -> { sb.append(' '); continue }
                            "noBreakHyphen" -> { sb.append('-'); continue }
                            "txbxContent" -> continue
                        }
                    }
                    walk(c)
                }
            }
            walk(p)
            return sb.toString().replace('\n', ' ')
        }

        private fun hasAny(e: Element, names: Set<String>): Boolean {
            for (c in childElements(e)) {
                if (c.localName in names) return true
                if (hasAny(c, names)) return true
            }
            return false
        }

        private fun child(e: Element, name: String): Element? =
            childElements(e).firstOrNull { it.namespaceURI == W && it.localName == name }

        private fun childElements(e: Node): List<Element> {
            val list = ArrayList<Element>()
            val nodes = e.childNodes
            for (i in 0 until nodes.length) (nodes.item(i) as? Element)?.let { list.add(it) }
            return list
        }

        private fun serialize(dom: Document): ByteArray {
            val t = TransformerFactory.newInstance().newTransformer()
            t.setOutputProperty(OutputKeys.ENCODING, "UTF-8")
            t.setOutputProperty(OutputKeys.INDENT, "no")
            val out = ByteArrayOutputStream()
            t.transform(DOMSource(dom), StreamResult(out))
            return out.toByteArray()
        }
    }
}
