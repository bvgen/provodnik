package ru.vladimir.reader.convert

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Обычный текст. Кодировку угадываем: метка BOM, затем UTF-8, иначе Windows-1251 или KOI8-R. */
object TxtConverter {

    /** Больше этого показываем только начало: WebView с огромным текстом работает медленно. */
    const val MAX_BYTES = 8 * 1024 * 1024

    fun toHtml(data: ByteArray, truncated: Boolean): String {
        val text = decode(data)
        val sb = StringBuilder(text.length + 256)
        if (truncated) {
            sb.append("<div class=\"p note\">Файл очень большой, показано начало (")
                .append(MAX_BYTES / 1024 / 1024).append(" МБ).</div>")
        }
        sb.append("<div class=\"txt\">").append(Html.escapeText(text)).append("</div>")
        return Html.page(sb.toString())
    }

    fun decode(data: ByteArray): String = decodeDetailed(data).text

    /** Текст и то, как его записать обратно точно так же. */
    class Decoded(val text: String, val charset: Charset, val bom: ByteArray) {
        val crlf: Boolean = text.contains("\r\n")

        /** Текст для редактора: переводы строк — \n. */
        val editText: String get() = text.replace("\r\n", "\n")

        /** Кодирует обратно. Если символ не помещается в старую кодировку — сохраняет в UTF-8. */
        fun encode(edited: String): Pair<ByteArray, Boolean> {
            val body = if (crlf) edited.replace("\r\n", "\n").replace("\n", "\r\n") else edited
            val encoder = charset.newEncoder()
            return if (encoder.canEncode(body)) {
                (bom + body.toByteArray(charset)) to false
            } else {
                (byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + body.toByteArray(Charsets.UTF_8)) to true
            }
        }
    }

    fun decodeDetailed(data: ByteArray): Decoded {
        fun b(i: Int) = if (i < data.size) data[i].toInt() and 0xFF else -1
        if (b(0) == 0xEF && b(1) == 0xBB && b(2) == 0xBF) {
            return Decoded(String(data, 3, data.size - 3, Charsets.UTF_8), Charsets.UTF_8, data.copyOf(3))
        }
        if (b(0) == 0xFF && b(1) == 0xFE) return Decoded(String(data, 2, data.size - 2, Charsets.UTF_16LE), Charsets.UTF_16LE, data.copyOf(2))
        if (b(0) == 0xFE && b(1) == 0xFF) return Decoded(String(data, 2, data.size - 2, Charsets.UTF_16BE), Charsets.UTF_16BE, data.copyOf(2))
        val none = ByteArray(0)
        // UTF-16 без метки: старшие байты почти всегда 0x00 (латиница) или 0x04 (кириллица)
        if (data.size >= 4) {
            val n = minOf(data.size, 4000) and 1.inv()
            var evenHigh = 0
            var oddHigh = 0
            for (i in 0 until n) {
                val v = data[i].toInt() and 0xFF
                if (v == 0 || v == 4) { if (i % 2 == 0) evenHigh++ else oddHigh++ }
            }
            val half = n / 2
            if (oddHigh > half * 7 / 10 && evenHigh < half / 10) return Decoded(String(data, Charsets.UTF_16LE), Charsets.UTF_16LE, none)
            if (evenHigh > half * 7 / 10 && oddHigh < half / 10) return Decoded(String(data, Charsets.UTF_16BE), Charsets.UTF_16BE, none)
        }
        strictUtf8(data)?.let { return Decoded(it, Charsets.UTF_8, none) }
        val w1251 = Charset.forName("windows-1251")
        val koi = Charset.forName("KOI8-R")
        val cp1251 = String(data, w1251)
        val koi8 = String(data, koi)
        return if (russianScore(koi8) > russianScore(cp1251)) Decoded(koi8, koi, none) else Decoded(cp1251, w1251, none)
    }

    private fun strictUtf8(data: ByteArray): String? {
        // Файл мог быть обрезан посреди символа — отбрасываем до 3 последних байтов
        for (cut in 0..3) {
            if (cut > data.size) break
            try {
                return Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data, 0, data.size - cut)).toString()
            } catch (e: CharacterCodingException) {
                if (data.size < MAX_BYTES) return null // целый файл — значит, точно не UTF-8
            }
        }
        return null
    }

    /** Чем чаще встречаются частые строчные русские буквы, тем вероятнее кодировка верная. */
    private fun russianScore(s: String): Int {
        var score = 0
        val n = minOf(s.length, 20000)
        for (i in 0 until n) {
            when (s[i]) {
                'о', 'е', 'а', 'и', 'н', 'т', 'с', 'р', 'в', 'л' -> score += 2
                in 'а'..'я' -> score += 1
                in 'А'..'Я' -> score -= 1
            }
        }
        return score
    }
}
