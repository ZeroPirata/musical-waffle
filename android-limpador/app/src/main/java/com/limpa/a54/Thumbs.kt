package com.limpa.a54

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.pdf.PdfRenderer
import android.media.ThumbnailUtils
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import java.io.File
import java.util.concurrent.Executors

/** Miniaturas com cache em memória, geradas em segundo plano. */
object Thumbs {
    const val PX = 320
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 6).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val failed = HashSet<String>()
    private val pool = Executors.newFixedThreadPool(3)
    private val ui = Handler(Looper.getMainLooper())

    fun supports(path: String): Boolean {
        val name = path.substringAfterLast('/')
        val c = Cat.of(name)
        return c == Cat.IMAGE || c == Cat.VIDEO || c == Cat.AUDIO || c == Cat.APK || extOf(name) == "pdf"
    }

    /** Coloca a miniatura de [path] em [iv] assim que estiver pronta (se a view ainda for desse arquivo). */
    fun bind(ctx: Context, iv: ImageView, path: String) {
        iv.tag = path
        cache.get(path)?.let { iv.setImageBitmap(it); return }
        iv.setImageDrawable(null)
        if (synchronized(failed) { path in failed }) return
        val app = ctx.applicationContext
        pool.execute {
            if (iv.tag != path) return@execute // a célula já mostra outro arquivo
            val b = cache.get(path) ?: make(app, path)
            ui.post {
                if (b == null) synchronized(failed) { failed.add(path) } else cache.put(path, b)
                if (b != null && iv.tag == path) iv.setImageBitmap(b)
            }
        }
    }

    fun forget(path: String) {
        cache.remove(path)
        synchronized(failed) { failed.remove(path) }
    }

    private fun make(ctx: Context, path: String): Bitmap? = try {
        val f = File(path)
        val size = Size(PX, PX)
        val name = f.name
        when {
            Cat.of(name) == Cat.IMAGE -> ThumbnailUtils.createImageThumbnail(f, size, null)
            Cat.of(name) == Cat.VIDEO -> ThumbnailUtils.createVideoThumbnail(f, size, null)
            Cat.of(name) == Cat.AUDIO -> ThumbnailUtils.createAudioThumbnail(f, size, null)
            Cat.of(name) == Cat.APK -> apkIcon(ctx, f)
            extOf(name) == "pdf" -> pdfPage(f)
            else -> null
        }
    } catch (e: Throwable) { null }

    @Suppress("DEPRECATION")
    private fun apkIcon(ctx: Context, f: File): Bitmap? {
        val pm = ctx.packageManager
        val ai = pm.getPackageArchiveInfo(f.path, 0)?.applicationInfo ?: return null
        ai.sourceDir = f.path
        ai.publicSourceDir = f.path
        val d = ai.loadIcon(pm) ?: return null
        val b = Bitmap.createBitmap(PX / 2, PX / 2, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, b.width, b.height)
        d.draw(Canvas(b))
        return b
    }

    private fun pdfPage(f: File): Bitmap? {
        val r = PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY))
        try {
            val pg = r.openPage(0)
            val w = PX
            val h = (w * pg.height / pg.width.toFloat()).toInt().coerceIn(1, PX * 2)
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            b.eraseColor(0xFFFFFFFF.toInt())
            pg.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            pg.close()
            return b
        } finally { r.close() }
    }
}
