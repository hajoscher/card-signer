package dev.cardsigner.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.File

/**
 * The pages as Android's own PDF renderer draws them (mock F3), from a private copy of the very
 * bytes that will be signed. One renderer, one page at a time; call [image] off the main thread.
 */
class PdfPages private constructor(private val file: File, private val fd: ParcelFileDescriptor, private val renderer: PdfRenderer) : Closeable {
    val count: Int get() = renderer.pageCount
    private val cache = object : android.util.LruCache<Int, Bitmap>(4) {}

    /** [page] as a picture [width] pixels wide, white behind; null if it can't be drawn. */
    @Synchronized
    fun image(page: Int, width: Int): Bitmap? {
        cache.get(page)?.takeIf { it.width == width }?.let { return it }
        if (page !in 0 until renderer.pageCount) return null
        return runCatching {
            renderer.openPage(page).use { p ->
                val h = (width * p.height.toFloat() / p.width).toInt().coerceIn(1, width * 4)
                Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.WHITE)
                    p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }.getOrNull()?.also { cache.put(page, it) }
    }

    @Synchronized
    override fun close() {
        cache.evictAll()
        runCatching { renderer.close() }
        runCatching { fd.close() }
        file.delete()
    }

    companion object {
        /** Opens [bytes] from a file in [cacheDir]; null if Android can't draw them (e.g. a password). */
        fun open(cacheDir: File, bytes: ByteArray): PdfPages? {
            val file = File.createTempFile("pages", ".pdf", cacheDir)
            return try {
                file.writeBytes(bytes)
                val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                try {
                    PdfPages(file, fd, PdfRenderer(fd))
                } catch (e: Exception) {
                    fd.close(); throw e
                }
            } catch (e: Exception) {
                file.delete()
                null
            }
        }

        /** Left behind by a process that ended while a PDF was open. */
        fun clearLeftovers(cacheDir: File) {
            cacheDir.listFiles { f -> f.name.startsWith("pages") && f.name.endsWith(".pdf") }?.forEach { it.delete() }
        }
    }
}
