package com.limpa.a54

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.Process
import android.os.storage.StorageManager
import android.view.View
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/** Gera capturas das telas para revisão visual (não valida nada). Rode com -Dshots=<pasta>. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h900dp-xxhdpi")
class ScreenshotTest {
    private val out = System.getProperty("shots")

    private fun fakeTree(): File {
        val root = File(System.getProperty("java.io.tmpdir"), "limpa-shots-root").apply { deleteRecursively(); mkdirs() }
        fun mk(path: String, size: Int) = File(root, path).apply { parentFile!!.mkdirs(); writeBytes(ByteArray(size) { (it % 251).toByte() }) }
        mk("DCIM/Camera/20231105_221133.mp4", 9_000_000)
        mk("DCIM/Camera/20231105_221502.mp4", 6_500_000)
        mk("DCIM/Camera/20240214_183011.jpg", 900_000)
        mk("DCIM/Camera/20240214_183015.jpg", 850_000)
        mk("DCIM/.thumbnails/1700000000.jpg", 1_200_000)
        mk("Pictures/.trashed-1712345678-IMG_2024.jpg", 2_000_000)
        mk("Download/app-release.apk", 3_000_000)
        mk("Download/documento.pdf", 400_000)
        mk("Download/backup.zip", 2_500_000)
        mk("Music/faixa01.mp3", 4_000_000)
        mk("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/VID-001.mp4", 5_000_000)
        mk("Android/media/com.whatsapp/WhatsApp/Media/.Statuses/abc.mp4", 2_200_000)
        mk(".config/app/cache.bin", 700_000)
        mk("Documents/notas.txt", 2_000)
        File(root, "Download/app.log").writeText((1..400).joinToString("\n") { "2026-11-28 14:%02d:%02d I/App: evento número $it processado".format(it / 60 % 60, it % 60) })
        File(root, "Download/copia.mp4").writeBytes(File(root, "DCIM/Camera/20231105_221502.mp4").readBytes())
        File(root, "Vazia").mkdirs()
        return root
    }

    private fun shot(a: MainActivity, name: String) {
        shadowOf(Looper.getMainLooper()).idle()
        val v: View = a.window.decorView
        val w = v.width; val h = v.height
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        FileOutputStream(File(out, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun call(a: MainActivity, m: String, vararg args: Any) {
        val method = MainActivity::class.java.declaredMethods.first { it.name == m && it.parameterCount == args.size }
        method.isAccessible = true
        method.invoke(a, *args)
    }

    @Test fun screenshots() {
        if (out == null) return
        File(out).mkdirs()
        forceAllFiles = true
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val ops = shadowOf(ctx.getSystemService(AppOpsManager::class.java))
        ops.setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName, AppOpsManager.MODE_ALLOWED)
        ops.setMode("android:manage_external_storage", Process.myUid(), ctx.packageName, AppOpsManager.MODE_ALLOWED)
        shadowOf(ctx.getSystemService(StorageStatsManager::class.java))
            .setStorageDeviceFreeAndTotalBytes(StorageManager.UUID_DEFAULT, 21L * 1_000_000_000, 128L * 1_000_000_000)

        val root = fakeTree()
        fun realImage(path: String, color: Int, w: Int, h: Int) {
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val cv = Canvas(b); cv.drawColor(color)
            val p = android.graphics.Paint().apply { this.color = 0xFFFFFFFF.toInt(); isAntiAlias = true }
            cv.drawCircle(w * 0.5f, h * 0.45f, minOf(w, h) * 0.25f, p)
            p.color = 0xFF222222.toInt(); cv.drawRect(0f, h * 0.75f, w.toFloat(), h.toFloat(), p)
            File(root, path).apply { parentFile!!.mkdirs() }.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        }
        realImage("DCIM/Camera/20240214_183011.jpg", 0xFF3D8BFF.toInt(), 800, 600)
        realImage("DCIM/Camera/20240214_183015.jpg", 0xFFF2685E.toInt(), 600, 800)
        realImage("DCIM/Camera/20240301_101500.jpg", 0xFF5BCB8A.toInt(), 800, 800)
        realImage("Pictures/Screenshots/Screenshot_20240520-120000.jpg", 0xFFB07CF0.toInt(), 540, 1100)
        AppState.scan = ScanResult.scan(listOf("Memória interna" to root)) {}
        AppState.scanTime = System.currentTimeMillis()
        AppState.scanMillis = 1830
        AppState.apps = listOf(
            AppInfo("com.instagram.android", "Instagram", 310_000_000, 2_900_000_000, 1_400_000_000, false, System.currentTimeMillis() - 86_400_000L),
            AppInfo("com.zhiliaoapp.musically", "TikTok", 420_000_000, 2_100_000_000, 900_000_000, false, System.currentTimeMillis() - 3 * 86_400_000L),
            AppInfo("com.whatsapp", "WhatsApp", 160_000_000, 6_400_000_000, 220_000_000, false, System.currentTimeMillis()),
            AppInfo("com.spotify.music", "Spotify", 120_000_000, 3_800_000_000, 600_000_000, false, System.currentTimeMillis() - 40 * 86_400_000L),
            AppInfo("com.game.x", "Jogo esquecido", 1_900_000_000, 3_100_000_000, 80_000_000, false, System.currentTimeMillis() - 210 * 86_400_000L),
        )

        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        call(a, "showTab", 0); shot(a, "1_resumo")
        // rolar o resumo
        val sv = (a.findViewById<View>(android.R.id.content) as android.view.ViewGroup)
        fun findScroll(v: View): android.widget.ScrollView? = if (v is android.widget.ScrollView) v else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { findScroll(g.getChildAt(it)) } }
        findScroll(sv)?.scrollTo(0, 2200); shot(a, "2_resumo_baixo")
        call(a, "showTab", 1); shot(a, "3_arquivos")
        val gm = MainActivity::class.java.getDeclaredMethod("setGridMode", Boolean::class.java); gm.isAccessible = true
        gm.invoke(a, true)
        call(a, "showTab", 1); Thread.sleep(1500); shadowOf(Looper.getMainLooper()).idle(); shot(a, "3b_arquivos_grade")
        // visualizador em tela cheia a partir da grade
        val rowsF0 = MainActivity::class.java.getDeclaredField("currentRows"); rowsF0.isAccessible = true
        @Suppress("UNCHECKED_CAST") val gridRows = rowsF0.get(a) as List<Row>
        val cell = gridRows.flatMap { it.cells ?: emptyList() }.first { it.title == "20240214_183011.jpg" }
        call(a, "openViewerFor", cell)
        Thread.sleep(800); shadowOf(Looper.getMainLooper()).idle()
        val dlg = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        run {
            val v = dlg.window!!.decorView
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(bmp))
            FileOutputStream(File(out, "3c_visualizador.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        dlg.dismiss()
        gm.invoke(a, false)
        call(a, "openSystemDetail"); Thread.sleep(500); shadowOf(Looper.getMainLooper()).idle(); shot(a, "7_sistema")
        call(a, "showTab", 4); shot(a, "5_limpeza")
        val cg = MainActivity::class.java.getDeclaredField("collapsedGroups"); cg.isAccessible = true
        @Suppress("UNCHECKED_CAST") (cg.get(a) as HashSet<String>).addAll(listOf("Lixeiras ocultas", "Miniaturas e cache"))
        call(a, "showTab", 4); shot(a, "5b_limpeza_recolhida")
        AppState.selectedApps.addAll(listOf("com.game.x", "com.spotify.music"))
        call(a, "showTab", 3); shot(a, "6_apps")
        AppState.selectedApps.clear()
        // pasta Download + visualizador do log
        AppState.selected[File(root, "Download/app-release.apk").path] = 3_000_000
        val f = MainActivity::class.java.getDeclaredField("folderNode"); f.isAccessible = true
        f.set(a, AppState.scan!!.dirIndex[File(root, "Download").path])
        call(a, "showTab", 2)
        val rowsF = MainActivity::class.java.getDeclaredField("currentRows"); rowsF.isAccessible = true
        @Suppress("UNCHECKED_CAST") val rows = rowsF.get(a) as List<Row>
        call(a, "toggleExpand", rows.first { it.title == "app.log" })
        Thread.sleep(500); shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(300)
        shot(a, "4_pastas_visualizador")
    }
}
