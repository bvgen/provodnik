package ru.vladimir.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ru.vladimir.reader.convert.DocConverter
import ru.vladimir.reader.convert.DocxConverter
import ru.vladimir.reader.convert.RtfConverter
import ru.vladimir.reader.convert.TxtConverter
import java.io.Closeable
import java.io.File
import java.io.IOException

enum class Kind { PDF, DOCX, DOC, RTF, TXT, UNKNOWN }

/** Что открыто: ссылка на файл и его имя. */
data class Target(val uri: Uri, val name: String, val mime: String?)

sealed interface Loaded {
    class Pdf(val doc: PdfDoc) : Loaded
    /** [edit] — из чего можно начать правку (null, если этот формат не редактируется). */
    class Html(val html: String, val edit: EditSource? = null) : Loaded
}

sealed interface EditSource {
    class Txt(val decoded: TxtConverter.Decoded) : EditSource
    class Docx(val bytes: ByteArray) : EditSource
}

object Documents {

    fun displayName(ctx: Context, uri: Uri): String {
        if (uri.scheme == "content") {
            runCatching {
                ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (i >= 0) c.getString(i)?.let { return it }
                    }
                }
            }
        }
        return Uri.decode(uri.lastPathSegment ?: "").substringAfterLast('/').ifEmpty { "Документ" }
    }

    /** Тип определяем по первым байтам файла, а если не вышло — по расширению и MIME. */
    fun detect(ctx: Context, t: Target): Kind {
        val head = ByteArray(8)
        val n = runCatching {
            ctx.contentResolver.openInputStream(t.uri)?.use { s ->
                var read = 0
                while (read < head.size) {
                    val r = s.read(head, read, head.size - read)
                    if (r < 0) break
                    read += r
                }
                read
            } ?: 0
        }.getOrDefault(0)
        if (n >= 4) {
            fun b(i: Int) = head[i].toInt() and 0xFF
            if (b(0) == '%'.code && b(1) == 'P'.code && b(2) == 'D'.code && b(3) == 'F'.code) return Kind.PDF
            if (b(0) == 'P'.code && b(1) == 'K'.code && b(2) == 3 && b(3) == 4) return Kind.DOCX
            if (b(0) == 0xD0 && b(1) == 0xCF && b(2) == 0x11 && b(3) == 0xE0) return Kind.DOC
            if (b(0) == '{'.code && b(1) == '\\'.code && b(2) == 'r'.code && b(3) == 't'.code) return Kind.RTF
        }
        val ext = t.name.substringAfterLast('.', "").lowercase()
        return when {
            ext == "pdf" || t.mime == "application/pdf" -> Kind.PDF
            ext == "docx" || t.mime?.contains("wordprocessingml") == true -> Kind.DOCX
            ext == "doc" || t.mime == "application/msword" -> Kind.DOC
            ext == "rtf" || t.mime?.contains("rtf") == true -> Kind.RTF
            ext in TEXT_EXT || t.mime?.startsWith("text/") == true -> Kind.TXT
            else -> Kind.UNKNOWN
        }
    }

    suspend fun load(ctx: Context, t: Target): Loaded = withContext(Dispatchers.IO) {
        when (detect(ctx, t)) {
            Kind.PDF -> Loaded.Pdf(PdfDoc.open(ctx, t.uri))
            Kind.DOCX -> {
                val bytes = open(ctx, t.uri).use { it.readBytes() }
                Loaded.Html(DocxConverter.toHtml(bytes.inputStream()), EditSource.Docx(bytes))
            }
            Kind.DOC -> Loaded.Html(DocConverter.toHtml(open(ctx, t.uri).use { it.readBytes() }))
            Kind.RTF -> Loaded.Html(RtfConverter.toHtml(open(ctx, t.uri).use { it.readBytes() }))
            Kind.TXT -> {
                val bytes = open(ctx, t.uri).use { readUpTo(it, TxtConverter.MAX_BYTES + 1) }
                val truncated = bytes.size > TxtConverter.MAX_BYTES
                if (truncated) {
                    Loaded.Html(TxtConverter.toHtml(bytes.copyOf(TxtConverter.MAX_BYTES), true))
                } else {
                    Loaded.Html(TxtConverter.toHtml(bytes, false), EditSource.Txt(TxtConverter.decodeDetailed(bytes)))
                }
            }
            Kind.UNKNOWN -> throw IllegalArgumentException("Этот тип файла не поддерживается. Открываются PDF, DOCX, DOC, RTF и TXT.")
        }
    }

    /** Записывает файл целиком (с обрезкой старого содержимого). */
    suspend fun write(ctx: Context, uri: Uri, bytes: ByteArray) = withContext(Dispatchers.IO) {
        val truncating: java.io.OutputStream? = try {
            ctx.contentResolver.openOutputStream(uri, "wt")
        } catch (e: IllegalArgumentException) {
            null // источник не понимает режим "wt"
        }
        val out = truncating
            ?: ctx.contentResolver.openOutputStream(uri, "w")
            ?: throw IOException("Не удалось открыть файл для записи")
        out.use { it.write(bytes); it.flush() }
    }

    private val TEXT_EXT = setOf("txt", "text", "log", "md", "csv", "ini", "conf", "cfg", "json", "xml", "srt", "nfo")

    private fun readUpTo(input: java.io.InputStream, limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (out.size() < limit) {
            val r = input.read(buf, 0, minOf(buf.size, limit - out.size()))
            if (r < 0) break
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }

    private fun open(ctx: Context, uri: Uri) =
        ctx.contentResolver.openInputStream(uri) ?: throw IOException("Не удалось открыть файл")
}

/** PDF через встроенный в Android PdfRenderer. Страницы рисуются по одной, под замком. */
class PdfDoc private constructor(
    private val pfd: ParcelFileDescriptor,
    private val tempFile: File?,
) : Closeable {

    private val renderer = PdfRenderer(pfd)
    private val lock = Mutex()
    @Volatile private var closed = false

    val pageCount: Int = renderer.pageCount

    /** Пропорции страниц (ширина / высота), чтобы место под страницу было известно заранее. */
    val ratios: FloatArray = FloatArray(pageCount) { i ->
        renderer.openPage(i).use { p -> if (p.height > 0) p.width.toFloat() / p.height else 0.707f }
    }

    suspend fun render(index: Int, widthPx: Int): Bitmap? = lock.withLock {
        withContext(Dispatchers.IO) {
            if (closed || index !in 0 until pageCount) return@withContext null
            renderer.openPage(index).use { page ->
                val w = widthPx.coerceIn(16, 4096)
                val h = (w.toFloat() * page.height / page.width.coerceAtLeast(1)).toInt().coerceIn(16, 8192)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp
            }
        }
    }

    override fun close() {
        closed = true
        // Закрываем, когда закончится текущая отрисовка
        Thread {
            kotlinx.coroutines.runBlocking {
                lock.withLock {
                    runCatching { renderer.close() }
                    runCatching { pfd.close() }
                    tempFile?.delete()
                }
            }
        }.start()
    }

    companion object {
        fun open(ctx: Context, uri: Uri): PdfDoc {
            // Сначала пробуем открыть напрямую; если источник не даёт произвольный доступ — копируем во временный файл
            val direct = runCatching { ctx.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
            if (direct != null) {
                try {
                    return PdfDoc(direct, null)
                } catch (e: SecurityException) {
                    runCatching { direct.close() }
                    throw IllegalArgumentException("PDF защищён паролем, такой файл открыть не получится")
                } catch (e: Exception) {
                    runCatching { direct.close() }
                }
            }
            val tmp = File(ctx.cacheDir, "open-${System.nanoTime()}.pdf")
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { input.copyTo(it) }
            } ?: throw IOException("Не удалось открыть файл")
            val pfd = ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
            try {
                return PdfDoc(pfd, tmp)
            } catch (e: SecurityException) {
                pfd.close(); tmp.delete()
                throw IllegalArgumentException("PDF защищён паролем, такой файл открыть не получится")
            } catch (e: Exception) {
                pfd.close(); tmp.delete()
                throw IllegalArgumentException("Файл PDF повреждён или имеет неподдерживаемый формат")
            }
        }
    }
}
