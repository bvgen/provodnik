package ru.vladimir.reader.convert

import java.nio.charset.Charset

/**
 * Старый формат Word 97–2003 (.doc). Достаём текст документа по таблице фрагментов (piece table):
 * абзацы и таблицы (каждая ячейка с новой строки) без оформления и картинок.
 */
object DocConverter {

    fun toHtml(data: ByteArray): String {
        val cfb = Cfb(data)
        val word = cfb.stream("WordDocument") ?: throw IllegalArgumentException("Это не документ Word (.doc)")
        if (word.size < 0x200 || u16(word, 0) != 0xA5EC) throw IllegalArgumentException("Это не документ Word (.doc)")
        val nFib = u16(word, 2)
        if (nFib < 101) throw IllegalArgumentException("Документ Word 6.0/95 — слишком старый формат, его открыть не получится")
        val flags = u16(word, 0x0A)
        if (flags and 0x0100 != 0) throw IllegalArgumentException("Документ защищён паролем")
        val table = cfb.stream(if (flags and 0x0200 != 0) "1Table" else "0Table")
            ?: throw IllegalArgumentException("Повреждённый документ: нет таблицы")

        // FIB: base(32) | csw | fibRgW | cslw | fibRgLw | cbRgFcLcb | fibRgFcLcb
        var pos = 32
        val csw = u16(word, pos); pos += 2 + csw * 2
        val cslw = u16(word, pos); pos += 2
        val rgLw = pos
        pos += cslw * 4
        pos += 2
        val rgFcLcb = pos
        val ccpText = i32(word, rgLw + 12)
        val fcClx = i32(word, rgFcLcb + 33 * 8)
        val lcbClx = i32(word, rgFcLcb + 33 * 8 + 4)
        if (fcClx < 0 || lcbClx <= 0 || fcClx + lcbClx > table.size) throw IllegalArgumentException("Повреждённый документ")

        val text = readPieces(word, table, fcClx, lcbClx, ccpText)
        return Html.page(textToHtml(text))
    }

    private val cp1252: Charset = Charset.forName("windows-1252")

    private fun readPieces(word: ByteArray, table: ByteArray, fcClx: Int, lcbClx: Int, ccpText: Int): String {
        var p = fcClx
        val end = fcClx + lcbClx
        while (p < end && table[p].toInt() == 0x01) {
            val cb = u16(table, p + 1)
            p += 3 + cb
        }
        if (p >= end || table[p].toInt() != 0x02) throw IllegalArgumentException("Повреждённый документ")
        val lcb = i32(table, p + 1)
        val plc = p + 5
        val n = (lcb - 4) / 12
        val sb = StringBuilder()
        val limit = if (ccpText > 0) ccpText else Int.MAX_VALUE
        for (i in 0 until n) {
            val cpStart = i32(table, plc + i * 4)
            val cpEnd = i32(table, plc + (i + 1) * 4)
            if (cpStart >= limit) break
            val count = (minOf(cpEnd, limit) - cpStart).coerceAtLeast(0)
            val pcd = plc + (n + 1) * 4 + i * 8
            val fcRaw = i32(table, pcd + 2)
            val compressed = fcRaw and 0x40000000 != 0
            val fc = fcRaw and 0x3FFFFFFF
            if (compressed) {
                val off = fc / 2
                val len = count.coerceAtMost(word.size - off).coerceAtLeast(0)
                // «Сжатый» фрагмент: один байт на символ в кодировке Windows-1252
                sb.append(String(word, off, len, cp1252))
            } else {
                val len = (count * 2).coerceAtMost(word.size - fc).coerceAtLeast(0)
                sb.append(String(word, fc, len, Charsets.UTF_16LE))
            }
        }
        return sb.toString()
    }

    private fun textToHtml(text: String): String {
        val out = StringBuilder()
        val para = StringBuilder()
        // Поля: 0x13 начало, 0x14 разделитель, 0x15 конец. Код поля пропускаем, результат показываем.
        val fieldInCode = ArrayList<Boolean>()
        fun flush() {
            out.append("<div class=\"p\">").append(Html.escape(para.toString())).append("</div>")
            para.setLength(0)
        }
        for (c in text) {
            when (c.code) {
                0x13 -> { fieldInCode.add(true); continue }
                0x14 -> { if (fieldInCode.isNotEmpty()) fieldInCode[fieldInCode.size - 1] = false; continue }
                0x15 -> { if (fieldInCode.isNotEmpty()) fieldInCode.removeAt(fieldInCode.size - 1); continue }
            }
            if (fieldInCode.any { it }) continue
            when (c.code) {
                0x0D, 0x07 -> flush()
                0x0B -> para.append('\n')
                0x0C -> { flush(); out.append("<hr class=\"pb\">") }
                0x09 -> para.append('\t')
                0x1E -> para.append('-')
                0x1F -> {}
                0xA0 -> para.append(' ')
                else -> if (c.code >= 0x20) para.append(c)
            }
        }
        if (para.isNotEmpty()) flush()
        return out.toString()
    }

    private fun u16(b: ByteArray, o: Int): Int =
        if (o + 1 >= b.size || o < 0) 0 else (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun i32(b: ByteArray, o: Int): Int =
        if (o + 3 >= b.size || o < 0) 0 else (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)

    /** Минимальное чтение составного файла OLE2 (Compound File Binary). */
    private class Cfb(private val d: ByteArray) {
        private val sectorSize: Int
        private val miniSectorSize: Int
        private val miniCutoff: Int
        private val fat: IntArray
        private val miniFat: IntArray
        private val entries = ArrayList<Entry>()
        private var miniStream: ByteArray = ByteArray(0)

        class Entry(val name: String, val type: Int, val start: Int, val size: Long)

        init {
            val magic = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
            for (i in magic.indices) if (d.size < 512 || d[i] != magic[i]) throw IllegalArgumentException("Это не документ Word (.doc)")
            sectorSize = 1 shl u16(d, 0x1E)
            miniSectorSize = 1 shl u16(d, 0x20)
            miniCutoff = i32(d, 0x38).let { if (it <= 0) 4096 else it }
            val firstDir = i32(d, 0x30)
            val firstMiniFat = i32(d, 0x3C)
            var difatSector = i32(d, 0x44)

            // Список секторов FAT (DIFAT)
            val fatSectors = ArrayList<Int>()
            for (i in 0 until 109) {
                val s = i32(d, 0x4C + i * 4)
                if (s >= 0) fatSectors.add(s)
            }
            var guard = 0
            while (difatSector >= 0 && guard++ < 10000) {
                val off = offset(difatSector)
                val per = sectorSize / 4 - 1
                for (i in 0 until per) {
                    val s = i32(d, off + i * 4)
                    if (s >= 0) fatSectors.add(s)
                }
                difatSector = i32(d, off + per * 4)
            }
            val perSector = sectorSize / 4
            fat = IntArray(fatSectors.size * perSector)
            for ((k, s) in fatSectors.withIndex()) {
                val off = offset(s)
                for (i in 0 until perSector) fat[k * perSector + i] = i32(d, off + i * 4)
            }
            miniFat = if (firstMiniFat >= 0) {
                val bytes = readChain(firstMiniFat, Long.MAX_VALUE)
                IntArray(bytes.size / 4) { i32(bytes, it * 4) }
            } else IntArray(0)

            val dir = readChain(firstDir, Long.MAX_VALUE)
            var i = 0
            while (i + 128 <= dir.size) {
                val nameLen = u16(dir, i + 0x40)
                val name = if (nameLen >= 2) String(dir, i, (nameLen - 2).coerceAtMost(64), Charsets.UTF_16LE) else ""
                val type = dir[i + 0x42].toInt()
                val start = i32(dir, i + 0x74)
                val size = i32(dir, i + 0x78).toLong() and 0xFFFFFFFFL
                entries.add(Entry(name, type, start, size))
                i += 128
            }
            val root = entries.firstOrNull { it.type == 5 }
            if (root != null && root.start >= 0) miniStream = readChain(root.start, root.size)
        }

        private fun offset(sector: Int): Int = (sector + 1) * sectorSize

        private fun readChain(start: Int, size: Long): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            var s = start
            var guard = 0
            while (s >= 0 && guard++ < 1_000_000) {
                val off = offset(s)
                if (off >= d.size) break
                out.write(d, off, minOf(sectorSize, d.size - off))
                if (out.size() >= size) break
                s = if (s < fat.size) fat[s] else -2
            }
            val bytes = out.toByteArray()
            return if (size < bytes.size) bytes.copyOf(size.toInt()) else bytes
        }

        private fun readMiniChain(start: Int, size: Long): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            var s = start
            var guard = 0
            while (s >= 0 && guard++ < 1_000_000) {
                val off = s * miniSectorSize
                if (off >= miniStream.size) break
                out.write(miniStream, off, minOf(miniSectorSize, miniStream.size - off))
                if (out.size() >= size) break
                s = if (s < miniFat.size) miniFat[s] else -2
            }
            val bytes = out.toByteArray()
            return if (size < bytes.size) bytes.copyOf(size.toInt()) else bytes
        }

        fun stream(name: String): ByteArray? {
            val e = entries.firstOrNull { it.type == 2 && it.name == name } ?: return null
            return if (e.size < miniCutoff) readMiniChain(e.start, e.size) else readChain(e.start, e.size)
        }
    }
}
