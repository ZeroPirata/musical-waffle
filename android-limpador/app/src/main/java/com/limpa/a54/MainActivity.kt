package com.limpa.a54

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.view.GestureDetector
import android.view.MotionEvent
import android.widget.NumberPicker
import android.os.StatFs
import android.os.Process
import java.util.Calendar
import android.app.usage.StorageStatsManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.media.MediaScannerConnection
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.os.storage.StorageManager
import android.provider.Settings
import android.text.TextUtils
import android.util.Size
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.zip.ZipFile
import kotlin.concurrent.thread

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

/** Permissão "acesso a todos os arquivos". [forceAllFiles] só é usado nos testes de captura de tela. */
var forceAllFiles: Boolean? = null
fun hasAllFiles(): Boolean = forceAllFiles ?: try { Environment.isExternalStorageManager() } catch (e: Exception) { false }

/** Estado que sobrevive a recriações da tela. */
object AppState {
    var scan: ScanResult? = null
    var scanning = false
    var scanStatus = "Iniciando…"
    var scanTime = 0L
    var scanMillis = 0L
    var apps: List<AppInfo>? = null
    var appsLoading = false
    val selected = LinkedHashMap<String, Long>()
    /** apps marcados para desinstalar em lote (nomes de pacote) */
    val selectedApps = LinkedHashSet<String>()
    /** carregando a análise salva no armazenamento do app */
    var loadingSaved = false
    var triedLoad = false
    val saver: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor()
}

class Row(
    val title: String,
    val subtitle: String = "",
    val size: Long = -1,
    val key: String? = null,
    val icon: Int = 0,
    val iconColor: Int = SUB,
    val appIcon: (() -> Drawable?)? = null,
    val fraction: Float = -1f,
    val barColor: Int = ACCENT,
    val header: Boolean = false,
    /** cabeçalho de grupo: texto de ação à direita (ex.: SELECIONAR TUDO) */
    val headerAction: (() -> String)? = null,
    val chevron: Boolean = false,
    val monoSub: Boolean = true,
    val onClick: (() -> Unit)? = null,
    val onLong: (() -> Unit)? = null,
    /** Caminho que abre o visualizador ao tocar (ou segurar, se longExpands). */
    val expand: String? = null,
    val expandDir: Boolean = false,
    val longExpands: Boolean = false,
    /** cabeçalho de grupo: caixa que seleciona o grupo inteiro */
    val groupChecked: (() -> Boolean)? = null,
    val onGroupCheck: (() -> Unit)? = null,
    /** ícone à direita (ex.: seta de recolher/expandir) */
    val trailingIcon: Int = 0,
    /** modo grade: esta linha da lista contém várias células */
    val cells: List<Row>? = null,
)

private class Entry(val label: String, val icon: Int, val color: Int, val size: Long, val onClick: (() -> Unit)?)

enum class Btn { PRIMARY, SECONDARY, DANGER, GHOST }

class MainActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var content: FrameLayout
    private lateinit var headerSub: TextView
    private lateinit var headerUsed: TextView
    private lateinit var headerFree: TextView
    private val collapsedGroups = HashSet<String>()
    private val prefs by lazy { getSharedPreferences("limpa", MODE_PRIVATE) }
    private var gridMode: Boolean
        get() = prefs.getBoolean("grade", false)
        set(v) { prefs.edit().putBoolean("grade", v).apply() }
    private val COLS = 3
    private var viewerToken = 0
    private var showingSystemDetail = false
    private var summaryScroll: ScrollView? = null
    // filtros da aba Arquivos
    private var dateFrom: Long? = null
    private var dateTo: Long? = null
    private var dateLabel = "Qualquer data"
    private var fileSort = 0
    private val sortNames = listOf("Maiores", "Menores", "Mais recentes", "Mais antigos", "Nome (A–Z)")
    private val FILE_LIMIT = 2000
    private lateinit var fileSelBtns: LinearLayout
    private lateinit var appSelBtns: LinearLayout

    // Fila de desinstalação em lote
    private val uninstallQueue = ArrayDeque<AppInfo>()
    private var uninstallCurrent: AppInfo? = null
    private var uninstallTotal = 0
    private val uninstallDone = ArrayList<AppInfo>()
    private val uninstallSkipped = ArrayList<AppInfo>()
    private val REQ_UNINSTALL = 4242
    private lateinit var headerBar: SegmentBar
    private lateinit var selBar: LinearLayout
    private lateinit var selText: TextView
    private val navItems = ArrayList<Triple<FrameLayout, ImageView, TextView>>()
    private var currentTab = 0
    private var currentAdapter: BaseAdapter? = null
    private var statusView: TextView? = null
    private var fileFilter: Cat? = null
    private var folderNode: DirNode? = null
    private var showSystemApps = false
    private var appSortByUse = false
    private var reloadAppsOnResume = false
    private var lastPerms: Pair<Boolean, Boolean>? = null
    private val iconCache = HashMap<String, Drawable?>()

    // Visualizador (só 1 aberto por vez)
    private var expandedRow: Row? = null
    private var expandedView: View? = null
    private var expandedCb: CheckBox? = null
    private var expandedSelBtn: TextView? = null
    private var currentList: ListView? = null
    private var currentRows: List<Row> = emptyList()
    private var mediaPlayer: MediaPlayer? = null
    private var videoView: VideoView? = null
    private var mediaTick: (() -> Unit)? = null
    private val ticker = object : Runnable {
        override fun run() {
            val t = mediaTick ?: return
            t()
            ui.postDelayed(this, 250)
        }
    }

    // ================= Ciclo de vida =================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG) }
        root.setOnApplyWindowInsetsListener { v, ins ->
            val s = ins.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(s.left, s.top, s.right, s.bottom)
            ins
        }

        // Barra superior
        val appBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(8), dp(8))
        }
        appBar.addView(iconBox(R.drawable.ic_data_usage, ACCENT, 38, 22), LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(12) })
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(tv("LimpaA54", 17f, TXT, true))
        headerSub = mono("", 10.5f, DIM)
        titles.addView(headerSub)
        appBar.addView(titles, LinearLayout.LayoutParams(0, WRAP, 1f))
        appBar.addView(iconButton(R.drawable.ic_refresh, "Analisar") { startScan() })
        root.addView(appBar)
        headerBar = SegmentBar(this)
        root.addView(headerBar, LinearLayout.LayoutParams(MATCH, dp(6)).apply { setMargins(dp(16), dp(4), dp(16), 0) })
        val legend = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(6), dp(16), dp(10)) }
        headerUsed = mono("", 11f, SUB)
        legend.addView(headerUsed, LinearLayout.LayoutParams(0, WRAP, 1f))
        legend.addView(tv("LIVRE ", 10f, SUB, true).apply { letterSpacing = 0.1f })
        headerFree = mono("", 13f, OK, true)
        legend.addView(headerFree)
        root.addView(legend)
        root.addView(hairline())

        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))

        // Barra de seleção
        selBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SURFACE2)
            visibility = View.GONE
        }
        selBar.addView(hairline())
        val selRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(10), dp(8), dp(10)) }
        val selCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        selCol.addView(label("Selecionados"))
        selText = mono("", 14f, TXT, true)
        selCol.addView(selText)
        selRow.addView(selCol, LinearLayout.LayoutParams(0, WRAP, 1f))
        selRow.addView(iconButton(R.drawable.ic_close, "Limpar seleção") {
            if (currentTab == 3) AppState.selectedApps.clear() else AppState.selected.clear()
            updateSelBar(); currentAdapter?.notifyDataSetChanged()
        })
        selBar.addView(selRow)
        fun weighted(v: TextView) = v.apply { layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply { setMargins(dp(4), 0, dp(4), 0) } }
        fileSelBtns = LinearLayout(this).apply { setPadding(dp(12), 0, dp(12), dp(10)) }
        fileSelBtns.addView(weighted(button("Mover", R.drawable.ic_move, Btn.SECONDARY) { moveSelected() }))
        fileSelBtns.addView(weighted(button("Organizar", R.drawable.ic_label, Btn.SECONDARY) { organizeDialog() }))
        fileSelBtns.addView(weighted(button("Excluir", R.drawable.ic_delete, Btn.DANGER) { confirmDelete() }))
        selBar.addView(fileSelBtns)
        appSelBtns = LinearLayout(this).apply { setPadding(dp(12), 0, dp(12), dp(10)) }
        appSelBtns.addView(weighted(button("Desinstalar selecionados", R.drawable.ic_delete, Btn.DANGER) { confirmBatchUninstall() }))
        selBar.addView(appSelBtns)
        root.addView(selBar)

        // Navegação inferior
        root.addView(hairline())
        val nav = LinearLayout(this).apply { setBackgroundColor(SURFACE); setPadding(0, dp(6), 0, dp(6)) }
        listOf(
            R.drawable.ic_pie to "Resumo",
            R.drawable.ic_list to "Arquivos",
            R.drawable.ic_folder to "Pastas",
            R.drawable.ic_apps to "Apps",
            R.drawable.ic_broom to "Limpeza",
        ).forEachIndexed { i, (ic, name) ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setOnClickListener { showTab(i) }
                background = ripple()
            }
            val pill = FrameLayout(this)
            val iv = icon(ic, SUB, 22)
            pill.addView(iv, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            item.addView(pill, LinearLayout.LayoutParams(dp(56), dp(30)).apply { gravity = Gravity.CENTER_HORIZONTAL })
            val t = tv(name, 11f, SUB).apply { setPadding(0, dp(2), 0, 0); gravity = Gravity.CENTER }
            item.addView(t, LinearLayout.LayoutParams(MATCH, WRAP))
            navItems.add(Triple(pill, iv, t))
            nav.addView(item, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        root.addView(nav)

        setContentView(root)
        if (AppState.apps == null) AppScanner.loadCache(appsCacheFile())?.let { AppState.apps = it }
        restoreSaved()
        loadApps(force = true)
    }

    override fun onResume() {
        super.onResume()
        val perms = hasAllFiles() to AppScanner.hasUsageAccess(this)
        var rebuild = perms != lastPerms
        lastPerms = perms
        if (reloadAppsOnResume) {
            // mantém os números antigos na tela enquanto mede de novo (antes o gráfico "sumia")
            reloadAppsOnResume = false
            loadApps(force = true)
        }
        if (rebuild) showTab(currentTab) else updateHeader()
    }

    override fun onPause() {
        super.onPause()
        if (mediaPlayer != null || videoView != null) {
            collapse()
            currentAdapter?.notifyDataSetChanged()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val node = folderNode
        when {
            showingSystemDetail -> showTab(0)
            currentTab == 2 && node != null -> { folderNode = node.parent; showTab(2) }
            currentTab != 0 -> showTab(0)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    // ================= Navegação =================

    private fun showTab(i: Int) {
        currentTab = i
        showingSystemDetail = false
        navItems.forEachIndexed { idx, (pill, iv, t) ->
            val active = idx == i
            pill.background = if (active) rounded(withAlpha(ACCENT, 0x2E), 15) else null
            iv.setColorFilter(if (active) ACCENT else SUB)
            t.setTextColor(if (active) TXT else SUB)
            t.typeface = if (active) MEDIUM else Typeface.DEFAULT
        }
        collapse()
        content.removeAllViews()
        currentAdapter = null
        currentList = null
        currentRows = emptyList()
        statusView = null
        when (i) {
            0 -> showSummary()
            1 -> showFiles()
            2 -> showFolders()
            3 -> showApps()
            4 -> showJunk()
        }
        updateSelBar()
        updateHeader()
    }

    private fun totalBytes(): Long = try {
        getSystemService(StorageStatsManager::class.java).getTotalBytes(StorageManager.UUID_DEFAULT)
    } catch (e: Exception) { 0L }

    private fun freeBytes(): Long = try {
        getSystemService(StorageStatsManager::class.java).getFreeBytes(StorageManager.UUID_DEFAULT)
    } catch (e: Exception) { 0L }

    private fun updateHeader() {
        val total = totalBytes()
        val free = freeBytes()
        headerSub.text = when {
            AppState.scanning -> "ANALISANDO…"
            AppState.loadingSaved -> "CARREGANDO ÚLTIMA ANÁLISE…"
            AppState.scan != null -> "ANÁLISE DE " + SimpleDateFormat("dd/MM 'ÀS' HH:mm", PT_BR).format(Date(AppState.scanTime))
            else -> "ANALISADOR DE ARMAZENAMENTO"
        }
        if (total <= 0) { headerUsed.text = "ARMAZENAMENTO INDISPONÍVEL"; headerFree.text = "—"; return }
        val used = total - free
        headerUsed.text = "${fmt(used)} / ${fmt(total)}  ·  ${used * 100 / total}%"
        headerFree.text = fmt(free)
        headerFree.setTextColor(if (free < total / 10) DANGER else OK)
        val dist = distribution()
        headerBar.segments = if (dist != null) dist.map { it.size.toFloat() / total to it.color }
        else listOf(used.toFloat() / total to ACCENT)
    }

    /** Fatias do espaço usado (apps, tipos de arquivo, sistema). null se ainda não escaneou. */
    private fun distribution(): List<Entry>? {
        val scan = AppState.scan ?: return null
        if (AppState.scanning) return null
        val byCat = HashMap<Cat, Long>()
        for (f in scan.live()) if (f.path.startsWith(scan.roots.first().path + "/")) byCat[f.cat] = (byCat[f.cat] ?: 0L) + f.size
        val out = ArrayList<Entry>()
        val apps = AppState.apps
        val appsTotal = apps?.sumOf { it.total } ?: 0L
        // arquivos em Android/media e Android/data também entram nos "dados" dos apps: desconta para não contar 2x
        val appScoped = scan.dirIndex[scan.roots.first().path + "/Android"]?.takeIf { !it.deleted }?.size ?: 0L
        val appsAdj = (appsTotal - appScoped).coerceAtLeast(0)
        if (apps != null) out.add(Entry("Apps e dados", R.drawable.ic_apps, APPS_COLOR, appsAdj) { showTab(3) })
        for (c in Cat.values()) out.add(Entry(c.label, c.icon, c.color, byCat[c] ?: 0L) { fileFilter = c; showTab(1) })
        if (apps != null) {
            val used = totalBytes() - freeBytes()
            val files = scan.roots.first().size
            out.add(Entry("Sistema e outros", R.drawable.ic_chip, SYSTEM_COLOR, (used - appsAdj - files).coerceAtLeast(0)) { openSystemDetail() })
        }
        return out.sortedByDescending { it.size }
    }

    // ================= Detalhe: Sistema e outros =================

    private class SysInfo(
        val total: Long, val used: Long, val dataPart: Long,
        val userApps: Long?, val sharedFiles: Long?, val appsListed: Long, val filesScanned: Long, val category: Long,
    )

    private fun openSystemDetail() {
        showTab(0)
        showingSystemDetail = true
        content.removeAllViews()
        val col = vcol(dp(16))
        content.addView(ScrollView(this).apply { addView(col) })
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(button("Voltar", R.drawable.ic_back, Btn.GHOST) { showTab(0) })
        col.addView(bar)
        col.addView(card {
            it.addView(label("Sistema e outros"))
            it.addView(tv("Calculando…", 13f, SUB), lpTop(8))
        })
        val category = distribution()?.firstOrNull { e -> e.label == "Sistema e outros" }?.size ?: 0L
        val scan = AppState.scan
        thread {
            val ssm = getSystemService(StorageStatsManager::class.java)
            val total = totalBytes()
            val used = total - freeBytes()
            val dataPart = (try { StatFs(Environment.getDataDirectory().path).totalBytes } catch (e: Exception) { 0L })
                .let { if (it <= 0 || it > total) total else it } // sem leitura confiável: não inventa número
            val user = Process.myUserHandle()
            val userApps = try { ssm.queryStatsForUser(StorageManager.UUID_DEFAULT, user).let { it.appBytes + it.dataBytes } } catch (e: Exception) { null }
            val shared = try { ssm.queryExternalStatsForUser(StorageManager.UUID_DEFAULT, user).let { it.totalBytes - it.appBytes } } catch (e: Exception) { null }
            val appsListed = AppState.apps?.sumOf { it.total } ?: 0L
            val root = scan?.roots?.firstOrNull()
            val scanned = (root?.size ?: 0L) - (scan?.dirIndex?.get((root?.path ?: "") + "/Android")?.takeIf { !it.deleted }?.size ?: 0L)
            val info = SysInfo(total, used, dataPart, userApps, shared, appsListed, scanned, category)
            ui.post { if (showingSystemDetail) renderSystemDetail(col, info) }
        }
    }

    private fun renderSystemDetail(col: LinearLayout, i: SysInfo) {
        while (col.childCount > 1) col.removeViewAt(1)
        val os = (i.total - i.dataPart).coerceIn(0, i.category.coerceAtLeast(0))
        val dataUsed = (i.used - os).coerceAtLeast(0)
        val appsHidden = if (i.userApps != null) (i.userApps - i.appsListed).coerceAtLeast(0) else 0L
        val outside = if (i.sharedFiles != null) (i.sharedFiles - i.filesScanned).coerceAtLeast(0) else 0L
        val others = if (i.userApps != null && i.sharedFiles != null) (dataUsed - i.userApps - i.sharedFiles).coerceAtLeast(0) else (i.category - os).coerceAtLeast(0)
        val parts = listOf(
            Triple(Triple(R.drawable.ic_chip, 0xFF6B7385.toInt(), "Android e One UI"), os,
                "Partições do próprio sistema (sistema, fornecedor, recuperação). Já vêm de fábrica e não podem ser apagadas. É normal ficar entre 15 e 25 GB." to null),
            Triple(Triple(R.drawable.ic_storage, 0xFFB07CF0.toInt(), "Dados do sistema e outros perfis"), others,
                "Pasta Segura e Dual Messenger (são outros perfis; nenhum app consegue ver dentro), atualizações de sistema baixadas, arquivos temporários, logs e cache do próprio Android. Reiniciar o celular costuma liberar parte disso." to "sys"),
            Triple(Triple(R.drawable.ic_apps, APPS_COLOR, "Apps não medidos individualmente"), appsHidden,
                "Apps do sistema ou de outros perfis que não aparecem um a um na aba Apps." to "apps"),
            Triple(Triple(R.drawable.ic_search, ACCENT, "Arquivos fora da última análise"), outside,
                "Arquivos criados depois da análise ou em pastas que ela não leu. Analise de novo para incluí-los." to "scan"),
        )
        val sum = parts.sumOf { it.second }.coerceAtLeast(1)
        col.addView(card { c ->
            c.addView(label("Sistema e outros"))
            c.addView(mono(fmt(i.category), 24f, TXT, true), lpTop(4))
            c.addView(tv("Espaço que não está em apps nem em arquivos visíveis. Detalhamento aproximado, a partir das estatísticas do Android:", 12.5f, SUB), lpTop(4))
            c.addView(segBar(parts.map { it.second.toFloat() / sum to it.first.second }, 10), lpBar(10, 12))
            for ((k, p) in parts.withIndex()) {
                if (k > 0) c.addView(hairline())
                val (meta, size, extra) = p
                val r = LinearLayout(this).apply { setPadding(0, dp(12), 0, dp(12)) }
                r.addView(iconBox(meta.first, meta.second, 32, 18), LinearLayout.LayoutParams(dp(32), dp(32)).apply { rightMargin = dp(12) })
                val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                val head = LinearLayout(this)
                head.addView(tv(meta.third, 14f, TXT, true), LinearLayout.LayoutParams(0, WRAP, 1f))
                head.addView(mono(fmt(size), 13f, TXT, true))
                t.addView(head)
                t.addView(tv(extra.first, 12f, SUB), lpTop(3))
                when (extra.second) {
                    "sys" -> {
                        val b = LinearLayout(this).apply { setPadding(0, dp(8), 0, 0) }
                        b.addView(smallAction("Pasta Segura", R.drawable.ic_lock) { openApp("com.samsung.knox.securefolder") })
                        b.addView(smallAction("Atualização de software", R.drawable.ic_refresh) { safeStart(Intent("android.settings.SYSTEM_UPDATE_SETTINGS")) })
                        t.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(b) })
                    }
                    "apps" -> t.addView(FrameLayout(this).apply { setPadding(0, dp(8), 0, 0); addView(smallAction("Ver apps (incluir sistema)", R.drawable.ic_apps) { showSystemApps = true; showTab(3) }) })
                    "scan" -> t.addView(FrameLayout(this).apply { setPadding(0, dp(8), 0, 0); addView(smallAction("Analisar de novo", R.drawable.ic_refresh) { startScan() }) })
                }
                r.addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
                c.addView(r)
            }
        })
        col.addView(card { c ->
            c.addView(label("Números brutos"))
            c.addView(metaRow("Capacidade", fmt(i.total)), lpTop(8))
            c.addView(metaRow("Partição de dados", fmt(i.dataPart)))
            c.addView(metaRow("Usado", fmt(i.used)))
            i.userApps?.let { c.addView(metaRow("Apps (Android)", fmt(it))) }
            c.addView(metaRow("Apps (listados)", fmt(i.appsListed)))
            i.sharedFiles?.let { c.addView(metaRow("Arquivos (Android)", fmt(it))) }
            c.addView(metaRow("Arquivos (análise)", fmt(i.filesScanned)))
            c.addView(button("Configurações de armazenamento", R.drawable.ic_settings, Btn.SECONDARY) {
                safeStart(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
            }, lpFull(12))
        })
    }

    // ================= Permissões =================

    private fun requestAllFiles() {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            safeStart(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    }

    private fun requestUsage() {
        try {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            safeStart(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        toast("Localize \"LimpaA54\" na lista e ative")
    }

    private fun safeStart(i: Intent) {
        try { startActivity(i) } catch (e: Exception) { toast("Não foi possível abrir essa tela") }
    }

    // ================= Escaneamento =================

    private fun storageRoots(): List<Pair<String, File>> {
        val sm = getSystemService(StorageManager::class.java)
        val out = sm.storageVolumes.mapNotNull { v ->
            val d = v.directory ?: return@mapNotNull null
            val label = if (v.isPrimary) "Memória interna" else "Cartão SD (${v.getDescription(this)})"
            label to d
        }
        return out.ifEmpty { listOf("Memória interna" to Environment.getExternalStorageDirectory()) }
    }

    private fun startScan() {
        if (AppState.scanning) return
        if (!hasAllFiles()) { requestAllFiles(); return }
        AppState.scanning = true
        AppState.scanStatus = "Iniciando…"
        AppState.selected.clear()
        folderNode = null
        showTab(0)
        val roots = storageRoots()
        val t0 = SystemClock.uptimeMillis()
        thread {
            val res = try {
                ScanResult.scan(roots) { msg -> ui.post { AppState.scanStatus = msg; statusView?.text = msg } }
            } catch (e: Throwable) { null }
            ui.post {
                AppState.scan = res
                AppState.scanning = false
                AppState.scanTime = System.currentTimeMillis()
                AppState.scanMillis = SystemClock.uptimeMillis() - t0
                res?.scanTime = AppState.scanTime
                res?.scanMillis = AppState.scanMillis
                persist()
                if (res == null) toast("Falha na análise. Tente novamente.")
                showTab(currentTab)
            }
        }
        loadApps(force = true)
    }

    private fun savedScanFile() = File(filesDir, "ultima-analise.bin")
    private fun appsCacheFile() = File(filesDir, "apps.bin")

    /** Atualiza a aba atual sem perder a posição de rolagem (Resumo e Apps). */
    private fun refreshKeepingScroll() {
        if (showingSystemDetail) { updateHeader(); return }
        when (currentTab) {
            0 -> {
                if (AppState.scanning) { updateHeader(); return }
                val y = summaryScroll?.scrollY ?: 0
                showTab(0)
                summaryScroll?.post { summaryScroll?.scrollTo(0, y) }
            }
            3 -> {
                val lv = currentList
                val pos = lv?.firstVisiblePosition ?: 0
                val off = lv?.getChildAt(0)?.top ?: 0
                showTab(3)
                currentList?.setSelectionFromTop(pos, off)
            }
            else -> updateHeader()
        }
    }

    /** Salva a análise atual em segundo plano (o Android pode fechar o app a qualquer momento). */
    private fun persist() {
        val s = AppState.scan ?: return
        val f = savedScanFile()
        AppState.saver.execute { try { s.save(f) } catch (_: Throwable) {} }
    }

    /** Ao abrir o app sem análise na memória, recupera a última salva. */
    private fun restoreSaved() {
        if (AppState.scan != null || AppState.scanning || AppState.loadingSaved || AppState.triedLoad) return
        AppState.triedLoad = true
        val f = savedScanFile()
        if (!f.exists()) return
        AppState.loadingSaved = true
        thread {
            val res = ScanResult.load(f)
            ui.post {
                AppState.loadingSaved = false
                if (res != null && AppState.scan == null && !AppState.scanning) {
                    AppState.scan = res
                    AppState.scanTime = res.scanTime
                    AppState.scanMillis = res.scanMillis
                }
                showTab(currentTab)
            }
        }
    }

    private fun loadApps(force: Boolean = false) {
        if (AppState.appsLoading || !AppScanner.hasUsageAccess(this)) return
        if (!force && AppState.apps != null) return
        AppState.appsLoading = true
        thread {
            val l = try { AppScanner.load(applicationContext) } catch (e: Throwable) { null }
            if (!l.isNullOrEmpty()) AppScanner.saveCache(appsCacheFile(), l)
            ui.post {
                AppState.appsLoading = false
                if (l.isNullOrEmpty() && AppState.apps != null) return@post // falhou: mantém a lista anterior
                AppState.apps = l ?: emptyList()
                refreshKeepingScroll()
            }
        }
    }

    // ================= Aba: Resumo =================

    private fun showSummary() {
        val col = vcol(dp(16))
        val sv = ScrollView(this).apply { addView(col) }
        summaryScroll = sv
        content.addView(sv)
        val scan = AppState.scan
        val allFiles = hasAllFiles()

        if (!allFiles) col.addView(noticeCard(R.drawable.ic_lock, WARN, "Acesso a todos os arquivos",
            "Necessário para ler todas as pastas, inclusive as ocultas. Na tela seguinte, ative \"Permitir gerenciar todos os arquivos\" e volte.",
            "Conceder acesso") { requestAllFiles() })
        if (!AppScanner.hasUsageAccess(this)) col.addView(noticeCard(R.drawable.ic_apps, WARN, "Acesso aos dados de uso",
            "Permite medir cada app (instalação, dados e cache) e mostrar quando foi usado.\n\nSe aparecer \"configuração restrita\": Configurações → Aplicativos → LimpaA54 → menu ⋮ → Permitir configurações restritas.",
            "Conceder acesso") { requestUsage() })

        col.addView(overviewCard())

        if (AppState.scanning) {
            col.addView(card {
                it.addView(label("Análise em andamento"))
                it.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    isIndeterminate = true
                    indeterminateTintList = ColorStateList.valueOf(ACCENT)
                }, lpTop(8))
                statusView = mono(AppState.scanStatus, 11.5f, SUB)
                it.addView(statusView, lpTop(4))
                it.addView(tv("Pode levar alguns minutos com muitos arquivos. Mantenha o app aberto.", 12f, DIM), lpTop(8))
            })
        } else if (AppState.loadingSaved) {
            col.addView(card {
                it.addView(label("Carregando última análise"))
                it.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    isIndeterminate = true
                    indeterminateTintList = ColorStateList.valueOf(ACCENT)
                }, lpTop(8))
            })
        } else if (allFiles && scan == null) {
            col.addView(card {
                val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                top.addView(iconBox(R.drawable.ic_search, ACCENT, 44, 24), LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(14) })
                val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                t.addView(tv("Análise completa do armazenamento", 15f, TXT, true))
                t.addView(tv("Percorre memória interna e cartão SD, inclusive itens ocultos, e procura duplicados.", 12.5f, SUB))
                top.addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
                it.addView(top)
                it.addView(button("Iniciar análise", R.drawable.ic_search, Btn.PRIMARY) { startScan() }, lpFull(14))
            })
        }

        if (scan != null && !AppState.scanning) {
            col.addView(distributionCard())
            cleanupCard(scan)?.let { col.addView(it) }
        }
        col.addView(capacityCard())
        col.addView(tipsCard())

        if (scan != null && !AppState.scanning) {
            val foot = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(2), dp(4), 0, dp(8)) }
            val time = SimpleDateFormat("dd/MM HH:mm", PT_BR).format(Date(AppState.scanTime))
            foot.addView(mono("ÚLTIMA ANÁLISE $time\n${fmtN(scan.files.size)} ARQ · ${"%.1f".format(PT_BR, AppState.scanMillis / 1000.0)} s", 10.5f, DIM),
                LinearLayout.LayoutParams(0, WRAP, 1f))
            foot.addView(button("Analisar de novo", R.drawable.ic_refresh, Btn.SECONDARY) { startScan() })
            col.addView(foot)
        }
    }

    private fun overviewCard(): View = card { c ->
        val total = totalBytes().coerceAtLeast(1)
        val free = freeBytes()
        val used = total - free
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val donut = DonutView(this)
        val dist = distribution()
        donut.segments = dist?.map { it.size.toFloat() / total to it.color } ?: listOf(used.toFloat() / total to ACCENT)
        donut.centerTop = "${(used * 100 / total)}%"
        donut.centerBottom = "USADO"
        row.addView(donut, LinearLayout.LayoutParams(dp(118), dp(118)).apply { rightMargin = dp(18) })
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        right.addView(label("Memória interna"))
        right.addView(mono(fmt(used), 22f, TXT, true), lpTop(2))
        right.addView(mono("de ${fmt(total)}", 11.5f, SUB))
        val grid = LinearLayout(this).apply { setPadding(0, dp(10), 0, 0) }
        grid.addView(kv("Livre", fmt(free), if (free < total / 10) DANGER else OK), LinearLayout.LayoutParams(0, WRAP, 1f))
        val scan = AppState.scan
        grid.addView(kv("Arquivos", if (scan != null) fmtN(scan.live().size) else "—", TXT), LinearLayout.LayoutParams(0, WRAP, 1f))
        right.addView(grid)
        row.addView(right, LinearLayout.LayoutParams(0, WRAP, 1f))
        c.addView(row)
        val sd = scan?.roots?.drop(1)
        if (!sd.isNullOrEmpty()) {
            c.addView(hairline(), lpTop(14))
            for (r in sd) {
                val f = File(r.path)
                val t = f.totalSpace
                val u = t - f.freeSpace
                val line = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, 0) }
                line.addView(iconBox(R.drawable.ic_sd, ACCENT, 32, 18), LinearLayout.LayoutParams(dp(32), dp(32)).apply { rightMargin = dp(12) })
                val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                val top = LinearLayout(this)
                top.addView(tv("Cartão de memória", 13.5f, TXT), LinearLayout.LayoutParams(0, WRAP, 1f))
                top.addView(mono("${fmt(u)} / ${fmt(t)}", 12f, SUB))
                inner.addView(top)
                inner.addView(segBar(listOf(u.toFloat() / t.coerceAtLeast(1) to ACCENT), 4), lpBar(4, 6))
                line.addView(inner, LinearLayout.LayoutParams(0, WRAP, 1f))
                c.addView(line)
            }
        }
    }

    private fun distributionCard(): View = card { c ->
        val total = totalBytes().coerceAtLeast(1)
        val dist = distribution() ?: return@card
        val head = LinearLayout(this)
        head.addView(label("Distribuição do espaço"), LinearLayout.LayoutParams(0, WRAP, 1f))
        head.addView(label("% do total"))
        c.addView(head)
        c.addView(segBar(dist.map { it.size.toFloat() / total to it.color }, 10), lpBar(10, 10))
        if (AppState.apps == null) c.addView(tv(
            if (AppScanner.hasUsageAccess(this)) "Calculando tamanho dos apps…" else "Conceda o acesso aos dados de uso para incluir apps e sistema.",
            11.5f, DIM), lpTop(8))
        val scan = AppState.scan
        for ((i, e) in dist.withIndex()) {
            if (i > 0) c.addView(hairline())
            c.addView(tableRow(e.icon, e.color, e.label, e.size, e.size * 100.0 / total, e.onClick))
        }
        if (scan != null) {
            var hidden = 0L
            for (f in scan.live()) if (f.insideHidden()) hidden += f.size
            c.addView(hairline())
            c.addView(tableRow(R.drawable.ic_hidden, 0xFFB07CF0.toInt(), "Itens ocultos", hidden, hidden * 100.0 / total) { showTab(4) })
        }
    }

    private fun tableRow(icon: Int, color: Int, label: String, size: Long, pct: Double, onClick: (() -> Unit)?): View {
        val r = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(9), 0, dp(9))
            if (onClick != null) { setOnClickListener { onClick() }; background = ripple() }
        }
        r.addView(iconBox(icon, color, 30, 17), LinearLayout.LayoutParams(dp(30), dp(30)).apply { rightMargin = dp(12) })
        r.addView(tv(label, 13.5f, TXT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, WRAP, 1f))
        r.addView(mono("%.1f%%".format(PT_BR, pct), 11.5f, SUB).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(54), WRAP))
        r.addView(mono(fmt(size), 13f, TXT, true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(80), WRAP))
        r.addView(icon(R.drawable.ic_chevron, if (onClick != null) DIM else 0, 18), LinearLayout.LayoutParams(dp(18), dp(18)).apply { leftMargin = dp(4) })
        return r
    }

    private fun cleanupCard(scan: ScanResult): View? {
        val groups = scan.junkGroups().filter { it.total > 0 }.sortedByDescending { it.total }
        val total = groups.sumOf { it.total }
        if (total <= 0) return null
        return card { c ->
            c.addView(label("Potencial de limpeza"))
            val top = LinearLayout(this).apply { gravity = Gravity.BOTTOM }
            top.addView(mono(fmt(total), 24f, OK, true))
            top.addView(mono("  em ${groups.sumOf { it.items.size }} itens", 11.5f, SUB))
            c.addView(top, lpTop(4))
            for (g in groups.take(5)) {
                c.addView(tableRow(g.icon, g.color, g.title, g.total, g.total * 100.0 / totalBytes().coerceAtLeast(1)) { showTab(4) })
            }
            c.addView(button("Revisar itens", R.drawable.ic_broom, Btn.PRIMARY) { showTab(4) }, lpFull(10))
        }
    }

    private fun capacityCard(): View = card { c ->
        val free = freeBytes()
        c.addView(label("O espaço livre equivale a"))
        val row = LinearLayout(this).apply { setPadding(0, dp(10), 0, 0) }
        fun tile(ic: Int, value: String, sub: String) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(SURFACE2, 10, BORDER)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            addView(icon(ic, ACCENT, 18))
            addView(mono(value, 15f, TXT, true), lpTop(6))
            addView(tv(sub, 10f, SUB).apply { letterSpacing = 0.06f })
        }
        val min4k = free / (360L * 1024 * 1024)
        val minFhd = free / (130L * 1024 * 1024)
        val photos = (free / (4L * 1024 * 1024)).toInt()
        row.addView(tile(R.drawable.ic_videocam, "$min4k min", "VÍDEO 4K 30FPS"), LinearLayout.LayoutParams(0, WRAP, 1f).apply { rightMargin = dp(8) })
        row.addView(tile(R.drawable.ic_videocam, "$minFhd min", "FULL HD 30FPS"), LinearLayout.LayoutParams(0, WRAP, 1f).apply { rightMargin = dp(8) })
        row.addView(tile(R.drawable.ic_camera, fmtN(photos), "FOTOS"), LinearLayout.LayoutParams(0, WRAP, 1f))
        c.addView(row)
        c.addView(tv("Estimativa com taxas médias da câmera: ≈360 MB/min em 4K, ≈130 MB/min em Full HD, ≈4 MB por foto. A opção \"Vídeos de alta eficiência\" (HEVC) da câmera reduz os vídeos quase pela metade.", 11.5f, DIM), lpTop(10))
    }

    private fun tipsCard(): View = card { c ->
        c.addView(label("Outros locais a verificar"))
        val tips = listOf(
            Triple(R.drawable.ic_gallery, "Lixeira da Galeria", "Galeria → Menu → Lixeira → Esvaziar. Itens apagados ficam 30 dias ocupando espaço.") to { openGallery() },
            Triple(R.drawable.ic_chat, "WhatsApp", "Configurações → Armazenamento e dados → Gerenciar armazenamento.") to { openApp("com.whatsapp") },
            Triple(R.drawable.ic_image, "Google Fotos", "Perfil → Liberar espaço: remove do aparelho o que já tem backup.") to { openApp("com.google.android.apps.photos") },
            Triple(R.drawable.ic_audio, "Downloads offline", "Spotify, YouTube, Netflix e similares guardam downloads grandes dentro do app.") to null,
            Triple(R.drawable.ic_apps, "Cache de apps", "Aba Apps → toque no app → Limpar cache. Não apaga login nem conversas.") to { showTab(3) },
        )
        for ((t, action) in tips) {
            val r = LinearLayout(this).apply {
                setPadding(0, dp(10), 0, dp(10))
                if (action != null) { setOnClickListener { action() }; background = ripple() }
            }
            r.addView(iconBox(t.first, SUB, 30, 17), LinearLayout.LayoutParams(dp(30), dp(30)).apply { rightMargin = dp(12) })
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(tv(t.second, 13.5f, TXT, true))
            col.addView(tv(t.third, 12f, SUB))
            r.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
            if (action != null) r.addView(icon(R.drawable.ic_chevron, DIM, 18), LinearLayout.LayoutParams(dp(18), dp(18)).apply { gravity = Gravity.CENTER_VERTICAL })
            c.addView(r)
        }
        c.addView(button("Configurações de armazenamento", R.drawable.ic_settings, Btn.SECONDARY) {
            safeStart(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
        }, lpFull(8))
    }

    private fun noticeCard(ic: Int, color: Int, title: String, body: String, action: String, onClick: () -> Unit): View = card { c ->
        c.background = rounded(withAlpha(color, 0x14), 12, withAlpha(color, 0x66))
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(icon(ic, color, 20), LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(10) })
        top.addView(tv(title, 14.5f, TXT, true))
        c.addView(top)
        c.addView(tv(body, 12.5f, SUB), lpTop(6))
        c.addView(button(action, 0, Btn.PRIMARY, onClick), lpFull(12))
    }

    // ================= Aba: Arquivos =================

    private fun needScan(): Boolean {
        if (AppState.scan != null && !AppState.scanning) return true
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
        }
        col.addView(iconBox(R.drawable.ic_search, ACCENT, 56, 30), LinearLayout.LayoutParams(dp(56), dp(56)))
        if (AppState.loadingSaved) {
            col.addView(tv("Carregando última análise…", 15f, TXT, true).apply { gravity = Gravity.CENTER }, lpTop(14))
        } else if (AppState.scanning) {
            col.addView(tv("Análise em andamento", 15f, TXT, true).apply { gravity = Gravity.CENTER }, lpTop(14))
            statusView = mono(AppState.scanStatus, 11.5f, SUB).apply { gravity = Gravity.CENTER }
            col.addView(statusView, lpTop(6))
        } else {
            col.addView(tv("Nenhuma análise ainda", 15f, TXT, true).apply { gravity = Gravity.CENTER }, lpTop(14))
            col.addView(tv("Faça a análise do armazenamento para ver esta lista.", 12.5f, SUB).apply { gravity = Gravity.CENTER }, lpTop(4))
            col.addView(button("Iniciar análise", R.drawable.ic_search, Btn.PRIMARY) { startScan() }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(16) })
        }
        content.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        return false
    }

    private fun chipRow(vararg chips: View): View {
        val row = LinearLayout(this).apply { setPadding(dp(16), dp(10), dp(8), dp(6)) }
        chips.forEach { row.addView(it) }
        return HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    }

    private fun showFiles() {
        if (!needScan()) return
        val scan = AppState.scan!!
        val col = vcol(0)
        content.addView(col)
        col.addView(chipRow(
            chip(dateLabel, R.drawable.ic_calendar, dateFrom != null || dateTo != null) { periodDialog() },
            chip(sortNames[fileSort], R.drawable.ic_sort, fileSort != 0) { sortDialog() },
        ))
        val chips = ArrayList<View>()
        chips.add(chip("Todos", R.drawable.ic_list, fileFilter == null) { fileFilter = null; showTab(1) })
        for (c in Cat.values()) chips.add(chip(c.label, c.icon, fileFilter == c) { fileFilter = c; showTab(1) })
        col.addView(chipRow(*chips.toTypedArray()).apply { setPadding(0, 0, 0, 0) })

        val from = dateFrom ?: Long.MIN_VALUE
        val to = dateTo ?: Long.MAX_VALUE
        val all = scan.live().filter { (fileFilter == null || it.cat == fileFilter) && it.modified in from..to }
        val total = all.sumOf { it.size }
        val sorted = when (fileSort) {
            1 -> all.sortedBy { it.size }
            2 -> all.sortedByDescending { it.modified }
            3 -> all.sortedBy { it.modified }
            4 -> all.sortedBy { it.name.lowercase() }
            else -> all.sortedByDescending { it.size }
        }
        val shown = sorted.take(FILE_LIMIT)
        col.addView(infoBar("${fmtN(all.size)} ARQUIVOS  ·  ${fmt(total)}" + (if (all.size > FILE_LIMIT) "  ·  MOSTRANDO ${fmtN(FILE_LIMIT)}" else ""),
            if (gridMode) "Toque para abrir. Toque longo ou círculo para selecionar." else "Toque para visualizar. Caixa ou toque longo para selecionar.",
            selectionTools(viewToggle = true) { shown.map { it.path to it.size } }))
        val max = (shown.maxOfOrNull { it.size } ?: 1L).coerceAtLeast(1)
        if (shown.isEmpty()) {
            col.addView(tv("Nenhum arquivo neste filtro.", 13f, SUB).apply { setPadding(dp(16), dp(24), dp(16), 0) })
            return
        }
        col.addView(list(maybeGrid(shown.map { fileRow(it, max) })), LinearLayout.LayoutParams(MATCH, 0, 1f))
    }

    private fun sortDialog() {
        AlertDialog.Builder(this).setTitle("Ordenar por")
            .setSingleChoiceItems(sortNames.toTypedArray(), fileSort) { dlg, w -> fileSort = w; dlg.dismiss(); showTab(1) }
            .show()
    }

    private fun startOfDay(c: Calendar) = c.apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }

    private fun periodDialog() {
        val year = Calendar.getInstance().get(Calendar.YEAR)
        val opts = arrayOf("Qualquer data", "Últimos 7 dias", "Últimos 30 dias", "Últimos 12 meses", "Este ano ($year)", "Ano passado (${year - 1})", "Intervalo personalizado…")
        AlertDialog.Builder(this).setTitle("Período (data do arquivo)")
            .setItems(opts) { _, w ->
                val now = System.currentTimeMillis()
                val day = 86_400_000L
                when (w) {
                    0 -> { dateFrom = null; dateTo = null; dateLabel = opts[0] }
                    1 -> { dateFrom = now - 7 * day; dateTo = null; dateLabel = opts[1] }
                    2 -> { dateFrom = now - 30 * day; dateTo = null; dateLabel = opts[2] }
                    3 -> { dateFrom = now - 365 * day; dateTo = null; dateLabel = opts[3] }
                    4 -> { setMonthRange(year, 0, year, 11); dateLabel = "$year" }
                    5 -> { setMonthRange(year - 1, 0, year - 1, 11); dateLabel = "${year - 1}" }
                    6 -> { customPeriodDialog(); return@setItems }
                }
                showTab(1)
            }.show()
    }

    private fun setMonthRange(y1: Int, m1: Int, y2: Int, m2: Int) {
        val a = startOfDay(Calendar.getInstance().apply { clear(); set(y1, m1, 1) })
        val b = startOfDay(Calendar.getInstance().apply { clear(); set(y2, m2, 1); add(Calendar.MONTH, 1) })
        dateFrom = a.timeInMillis
        dateTo = b.timeInMillis - 1
    }

    private val MONTHS = arrayOf("jan", "fev", "mar", "abr", "mai", "jun", "jul", "ago", "set", "out", "nov", "dez")

    private fun customPeriodDialog() {
        val now = Calendar.getInstance()
        val yNow = now.get(Calendar.YEAR)
        val minYear = (AppState.scan?.live()?.minOfOrNull { it.modified }?.let { Calendar.getInstance().apply { timeInMillis = it }.get(Calendar.YEAR) } ?: yNow - 10)
            .coerceIn(1990, yNow)
        fun picker(values: Array<String>?, min: Int, max: Int, v: Int) = NumberPicker(this).apply {
            minValue = min; maxValue = max
            if (values != null) displayedValues = values
            value = v.coerceIn(min, max)
            wrapSelectorWheel = false
            descendantFocusability = NumberPicker.FOCUS_BLOCK_DESCENDANTS
        }
        val fromC = Calendar.getInstance().apply { timeInMillis = dateFrom ?: now.timeInMillis }
        val toC = Calendar.getInstance().apply { timeInMillis = dateTo ?: now.timeInMillis }
        val m1 = picker(MONTHS, 0, 11, if (dateFrom == null) 0 else fromC.get(Calendar.MONTH))
        val y1 = picker(null, minYear, yNow, if (dateFrom == null) yNow - 1 else fromC.get(Calendar.YEAR))
        val m2 = picker(MONTHS, 0, 11, toC.get(Calendar.MONTH))
        val y2 = picker(null, minYear, yNow, toC.get(Calendar.YEAR))
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        fun line(t: String, a: View, b: View) = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label(t), LinearLayout.LayoutParams(dp(48), WRAP))
            addView(a, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(b, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        box.addView(line("De", m1, y1))
        box.addView(line("Até", m2, y2), lpTop(8))
        AlertDialog.Builder(this).setTitle("Intervalo personalizado").setView(box)
            .setPositiveButton("Aplicar") { _, _ ->
                var a = y1.value * 12 + m1.value
                var b = y2.value * 12 + m2.value
                if (a > b) { val t = a; a = b; b = t }
                setMonthRange(a / 12, a % 12, b / 12, b % 12)
                dateLabel = "${MONTHS[a % 12]}/${a / 12} – ${MONTHS[b % 12]}/${b / 12}"
                showTab(1)
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun fileRow(f: FileEntry, max: Long) = Row(
        title = f.name,
        subtitle = "${prettyPath(f.parent.path)} · ${date(f.modified)}" + (if (f.insideHidden()) " · oculto" else ""),
        size = f.size, key = f.path, icon = f.cat.icon, iconColor = f.cat.color,
        fraction = f.size.toFloat() / max, barColor = f.cat.color,
        expand = f.path,
    )

    // ================= Aba: Pastas =================

    private fun showFolders() {
        if (!needScan()) return
        val scan = AppState.scan!!
        var node = folderNode
        while (node != null && node.deleted) node = node.parent
        folderNode = node
        val col = vcol(0)
        content.addView(col)

        // Trilha de navegação
        val crumbs = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(4)) }
        val chain = ArrayList<DirNode>()
        var x = node
        while (x != null) { chain.add(0, x); x = x.parent }
        fun crumb(text: String, current: Boolean, go: () -> Unit) = mono(text, 12f, if (current) TXT else ACCENT, current).apply {
            setPadding(dp(4), dp(6), dp(4), dp(6))
            if (!current) { setOnClickListener { go() }; background = ripple() }
        }
        crumbs.addView(crumb("Volumes", chain.isEmpty()) { folderNode = null; showTab(2) })
        for ((i, n) in chain.withIndex()) {
            crumbs.addView(icon(R.drawable.ic_chevron, DIM, 16), LinearLayout.LayoutParams(dp(16), dp(16)))
            crumbs.addView(crumb(if (i == 0) (if (n.name.startsWith("Cartão")) "SD" else "Interno") else n.name, i == chain.size - 1) {
                folderNode = n; showTab(2)
            })
        }
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(crumbs) }
        col.addView(hs)
        hs.post { hs.fullScroll(View.FOCUS_RIGHT) }

        val rows = ArrayList<Row>()
        if (node == null) {
            col.addView(infoBar("${scan.roots.size} VOLUME(S)", "Toque em uma pasta para entrar. Toque longo para visualizar, renomear ou mover."))
            val max = (scan.roots.maxOfOrNull { it.size } ?: 1L).coerceAtLeast(1)
            for (r in scan.roots) {
                rows.add(Row(r.name, "${fmtN(r.count)} arquivos", r.size, icon = if (r.name.startsWith("Cartão")) R.drawable.ic_sd else R.drawable.ic_phone,
                    iconColor = ACCENT, fraction = r.size.toFloat() / max, chevron = true, onClick = { folderNode = r; showTab(2) }))
            }
        } else {
            val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), 0, dp(16), dp(6)) }
            bar.addView(mono("${fmt(node.size)}  ·  ${fmtN(node.count)} ARQ  ·  ${node.dirs.count { !it.deleted }} PASTAS", 11.5f, SUB), LinearLayout.LayoutParams(0, WRAP, 1f))
            bar.addView(button("Subir", R.drawable.ic_up, Btn.GHOST) { folderNode = node.parent; showTab(2) })
            col.addView(bar)
            col.addView(FrameLayout(this).apply {
                setPadding(dp(16), 0, dp(16), dp(10))
                addView(selectionTools(viewToggle = true) {
                    node.dirs.filter { !it.deleted && !it.locked }.map { it.path to it.size } +
                        node.files.filter { !it.deleted }.map { it.path to it.size }
                })
            })
            col.addView(hairline())
            val max = node.size.coerceAtLeast(1)
            if (node.locked) {
                rows.add(Row("Pasta protegida pelo Android",
                    "Nenhum app pode ler o conteúdo desta pasta (dados de apps e jogos). O tamanho aparece em cada app, na aba Apps.",
                    icon = R.drawable.ic_lock, iconColor = WARN, header = true, monoSub = false, onClick = { showTab(3) }))
            }
            for (d in node.dirs.filter { !it.deleted }) {
                val (ic, color) = when {
                    d.locked -> R.drawable.ic_lock to DIM
                    d.hidden -> R.drawable.ic_hidden to 0xFFB07CF0.toInt()
                    else -> R.drawable.ic_folder to ACCENT
                }
                val sub = if (d.locked) "protegida pelo Android" else "${fmtN(d.count)} arq" + (if (d.hidden) " · oculta" else "")
                rows.add(Row(d.name, sub, d.size, key = if (d.locked) null else d.path, icon = ic, iconColor = color,
                    fraction = d.size.toFloat() / max, barColor = color, chevron = true, onClick = { folderNode = d; showTab(2) },
                    expand = d.path, expandDir = true, longExpands = true))
            }
            for (f in node.files.filter { !it.deleted }) {
                rows.add(Row(f.name, date(f.modified) + (if (f.hidden) " · oculto" else ""), f.size, key = f.path,
                    icon = f.cat.icon, iconColor = f.cat.color, fraction = f.size.toFloat() / max, barColor = f.cat.color,
                    expand = f.path))
            }
            rows.sortByDescending { it.size }
            if (rows.isEmpty()) rows.add(Row("Pasta vazia", icon = R.drawable.ic_folder_open, monoSub = false))
        }
        col.addView(list(maybeGrid(rows)), LinearLayout.LayoutParams(MATCH, 0, 1f))
    }

    // ================= Aba: Apps =================

    private fun showApps() {
        if (!AppScanner.hasUsageAccess(this)) {
            val col = vcol(dp(16))
            col.addView(noticeCard(R.drawable.ic_apps, WARN, "Acesso aos dados de uso",
                "Para medir cada app (incluindo dados e cache guardados em Android/data), permita o \"Acesso aos dados de uso\".\n\nSe aparecer \"configuração restrita\": Configurações → Aplicativos → LimpaA54 → menu ⋮ → Permitir configurações restritas.",
                "Conceder acesso") { requestUsage() })
            content.addView(ScrollView(this).apply { addView(col) })
            return
        }
        val apps = AppState.apps
        if (apps == null) {
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
            col.addView(ProgressBar(this).apply { indeterminateTintList = ColorStateList.valueOf(ACCENT) })
            col.addView(tv("Medindo apps…", 13f, SUB).apply { gravity = Gravity.CENTER }, lpTop(12))
            content.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
            loadApps()
            return
        }
        val col = vcol(0)
        content.addView(col)
        col.addView(chipRow(
            chip("Maiores", R.drawable.ic_sort, !appSortByUse) { appSortByUse = false; showTab(3) },
            chip("Menos usados", R.drawable.ic_history, appSortByUse) { appSortByUse = true; showTab(3) },
            chip("Incluir sistema", R.drawable.ic_settings, showSystemApps) { showSystemApps = !showSystemApps; showTab(3) },
        ))
        val shown = apps.filter { showSystemApps || !it.system }.let { l ->
            if (appSortByUse) l.sortedWith(compareBy<AppInfo> { it.lastUsed }.thenByDescending { it.total }) else l
        }
        val removable = shown.filter { !it.system }
        val tools = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        tools.addView(smallAction("Selecionar tudo (${removable.size})", R.drawable.ic_select_all) {
            if (removable.all { it.pkg in AppState.selectedApps }) removable.forEach { AppState.selectedApps.remove(it.pkg) }
            else removable.forEach { AppState.selectedApps.add(it.pkg) }
            updateSelBar(); currentAdapter?.notifyDataSetChanged()
        })
        tools.addView(smallAction("Inverter", R.drawable.ic_swap) {
            removable.forEach { if (!AppState.selectedApps.remove(it.pkg)) AppState.selectedApps.add(it.pkg) }
            updateSelBar(); currentAdapter?.notifyDataSetChanged()
        })
        col.addView(infoBar("${shown.size} APPS  ·  ${fmt(shown.sumOf { it.total })}  ·  CACHE ${fmt(shown.sumOf { it.cacheBytes })}",
            "Toque em um app para ver opções. Caixa ou toque longo para marcar e desinstalar vários.",
            HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(tools) }))
        val max = (shown.maxOfOrNull { it.total } ?: 1L).coerceAtLeast(1)
        val now = System.currentTimeMillis()
        val rows = shown.map { a ->
            val used = if (a.lastUsed <= 0) "sem registro de uso" else {
                val days = (now - a.lastUsed) / 86_400_000L
                if (days <= 0) "usado hoje" else "usado há $days d"
            }
            Row(a.label + (if (a.system) "  [sistema]" else ""),
                "app ${fmt(a.appBytes)} · dados ${fmt(a.dataBytes - a.cacheBytes)} · cache ${fmt(a.cacheBytes)}\n$used",
                a.total, appIcon = { appIcon(a.pkg) }, fraction = a.total.toFloat() / max, barColor = APPS_COLOR,
                groupChecked = if (a.system) null else ({ a.pkg in AppState.selectedApps }),
                onGroupCheck = if (a.system) null else ({ toggleApp(a.pkg) }),
                onLong = if (a.system) null else ({ toggleApp(a.pkg) }),
                onClick = { appDialog(a) })
        }
        col.addView(list(rows), LinearLayout.LayoutParams(MATCH, 0, 1f))
    }

    private fun toggleApp(pkg: String) {
        if (!AppState.selectedApps.remove(pkg)) AppState.selectedApps.add(pkg)
        updateSelBar()
        currentAdapter?.notifyDataSetChanged()
    }

    private fun isInstalled(pkg: String) = try { packageManager.getPackageInfo(pkg, 0); true } catch (e: Exception) { false }

    private fun confirmBatchUninstall() {
        val apps = AppState.apps.orEmpty().filter { it.pkg in AppState.selectedApps && !it.system }
        if (apps.isEmpty()) return
        val list = apps.take(10).joinToString("\n") { "· ${it.label}  (${fmt(it.total)})" } + if (apps.size > 10) "\n+ ${apps.size - 10} apps" else ""
        AlertDialog.Builder(this)
            .setTitle("Desinstalar ${apps.size} ${if (apps.size == 1) "app" else "apps"}?")
            .setMessage("Libera aproximadamente ${fmt(apps.sumOf { it.total })}.\n\n" +
                "O Android exige confirmar cada desinstalação: as janelas vão aparecer uma após a outra, basta tocar em OK em cada uma.\n\n$list")
            .setPositiveButton("Começar") { _, _ ->
                uninstallQueue.clear(); uninstallQueue.addAll(apps)
                uninstallTotal = apps.size
                uninstallDone.clear(); uninstallSkipped.clear()
                uninstallNext()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    @Suppress("DEPRECATION")
    private fun uninstallNext() {
        val a = uninstallQueue.removeFirstOrNull()
        if (a == null) { finishBatchUninstall(); return }
        uninstallCurrent = a
        if (!isInstalled(a.pkg)) { uninstallDone.add(a); uninstallNext(); return }
        toast("Desinstalando ${uninstallTotal - uninstallQueue.size} de $uninstallTotal: ${a.label}")
        val i = Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:${a.pkg}"))
            .putExtra(Intent.EXTRA_RETURN_RESULT, true)
        try {
            startActivityForResult(i, REQ_UNINSTALL)
        } catch (e: Exception) {
            try { startActivityForResult(Intent(Intent.ACTION_DELETE, Uri.parse("package:${a.pkg}")), REQ_UNINSTALL) }
            catch (e2: Exception) { uninstallSkipped.add(a); uninstallNext() }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_UNINSTALL) return
        val a = uninstallCurrent ?: return
        uninstallCurrent = null
        if (!isInstalled(a.pkg)) {
            uninstallDone.add(a)
            AppState.selectedApps.remove(a.pkg)
            ui.postDelayed({ uninstallNext() }, 300)
        } else {
            uninstallSkipped.add(a)
            if (uninstallQueue.isEmpty()) { finishBatchUninstall(); return }
            AlertDialog.Builder(this)
                .setTitle("${a.label} não foi desinstalado")
                .setMessage("Continuar com os próximos ${uninstallQueue.size}?")
                .setPositiveButton("Continuar") { _, _ -> uninstallNext() }
                .setNegativeButton("Parar") { _, _ -> uninstallSkipped.addAll(uninstallQueue); uninstallQueue.clear(); finishBatchUninstall() }
                .setCancelable(false)
                .show()
        }
    }

    private fun finishBatchUninstall() {
        val done = uninstallDone.toList()
        val skipped = uninstallSkipped.toList()
        uninstallDone.clear(); uninstallSkipped.clear(); uninstallTotal = 0
        val gone = done.map { it.pkg }.toSet()
        AppState.apps = AppState.apps?.filter { it.pkg !in gone }
        reloadAppsOnResume = false
        var msg = "Desinstalados: ${done.size}\nLiberado: ~${fmt(done.sumOf { it.total })}"
        if (skipped.isNotEmpty()) msg += "\n\nNão desinstalados (${skipped.size}):\n" + skipped.take(8).joinToString("\n") { "· ${it.label}" }
        AlertDialog.Builder(this).setTitle("Concluído").setMessage(msg).setPositiveButton("OK", null).show()
        showTab(currentTab)
        loadApps(force = true)
    }

    private fun appIcon(pkg: String): Drawable? = iconCache.getOrPut(pkg) {
        try { packageManager.getApplicationIcon(pkg) } catch (e: Exception) { null }
    }

    private fun appDialog(a: AppInfo) {
        AlertDialog.Builder(this)
            .setTitle(a.label)
            .setMessage(
                "Total      ${fmt(a.total)}\nApp        ${fmt(a.appBytes)}\nDados      ${fmt(a.dataBytes - a.cacheBytes)}\nCache      ${fmt(a.cacheBytes)}\n\n" +
                    "Limpar cache é seguro: não apaga login, conversas nem fotos.\n" +
                    "Limpar dados reinicia o app como se fosse recém-instalado.\n\n" +
                    "O Android não permite que um app limpe o cache de outro; a tela do app será aberta: Armazenamento → Limpar cache."
            )
            .setPositiveButton("Limpar cache/dados") { _, _ ->
                reloadAppsOnResume = true
                safeStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.pkg}")))
            }
            .setNeutralButton("Desinstalar") { _, _ ->
                reloadAppsOnResume = true
                safeStart(Intent(Intent.ACTION_DELETE, Uri.parse("package:${a.pkg}")))
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    // ================= Aba: Limpeza =================

    private fun showJunk() {
        if (!needScan()) return
        val scan = AppState.scan!!
        val col = vcol(0)
        content.addView(col)
        val groups = scan.junkGroups().filter { it.items.isNotEmpty() }
        val rows = ArrayList<Row>()
        col.addView(chipRow(
            chip("Recolher tudo", R.drawable.ic_unfold_less, false) {
                collapsedGroups.addAll(groups.map { it.title }); collapsedGroups.add(PROTECTED)
                refillJunk(rows, groups, null)
            },
            chip("Expandir tudo", R.drawable.ic_unfold_more, false) {
                collapsedGroups.clear(); refillJunk(rows, groups, null)
            },
        ))
        col.addView(FrameLayout(this).apply {
            setPadding(dp(16), dp(2), dp(16), dp(6))
            addView(selectionTools(viewToggle = true) { groups.flatMap { g -> g.items.map { it.path to it.size } }.distinctBy { it.first } })
        })
        col.addView(infoBar("POTENCIAL ${fmt(groups.sumOf { it.total })}  ·  ${fmtN(groups.sumOf { it.items.size })} ITENS",
            "Toque no cabeçalho para recolher ou expandir. A caixa do cabeçalho seleciona o grupo inteiro."))
        fillJunk(rows, groups)
        col.addView(list(rows), LinearLayout.LayoutParams(MATCH, 0, 1f))
    }

    private val PROTECTED = "__protegidas__"

    /** Recolhe/expande um grupo e posiciona o cabeçalho no topo, deixando o próximo grupo logo abaixo. */
    private fun toggleCollapse(title: String, rows: ArrayList<Row>, groups: List<JunkGroup>) {
        if (!collapsedGroups.remove(title)) collapsedGroups.add(title)
        refillJunk(rows, groups, title)
    }

    private fun refillJunk(rows: ArrayList<Row>, groups: List<JunkGroup>, focusTitle: String?) {
        collapse()
        fillJunk(rows, groups)
        currentAdapter?.notifyDataSetChanged()
        val lv = currentList ?: return
        if (focusTitle == null) { lv.setSelection(0); return }
        val t = if (focusTitle == PROTECTED) "Áreas protegidas pelo Android" else focusTitle
        val idx = rows.indexOfFirst { it.header && it.title == t }
        if (idx >= 0) lv.post { lv.setSelectionFromTop(idx, 0) }
    }

    private fun fillJunk(rows: ArrayList<Row>, groups: List<JunkGroup>) {
        val tmp = ArrayList<Row>()
        fillJunkFlat(tmp, groups, rows)
        rows.clear()
        rows.addAll(maybeGrid(tmp))
    }

    private fun fillJunkFlat(rows: ArrayList<Row>, groups: List<JunkGroup>, target: ArrayList<Row>) {
        if (groups.none { it.total > 0 }) rows.add(Row("Nada encontrado", "Nenhum item de limpeza detectado.", icon = R.drawable.ic_check, iconColor = OK, monoSub = false))
        for (g in groups) {
            val closed = g.title in collapsedGroups
            val n = g.items.size
            rows.add(Row(g.title, if (closed) "" else g.desc, g.total, icon = g.icon, iconColor = g.color, header = true, monoSub = false,
                headerAction = { "$n ${if (n == 1) "ITEM" else "ITENS"}  ·  " + if (closed) "EXPANDIR" else "RECOLHER" },
                groupChecked = { g.items.all { it.path in AppState.selected } },
                onGroupCheck = { toggleGroup(g) },
                trailingIcon = if (closed) R.drawable.ic_expand_more else R.drawable.ic_expand_less,
                onClick = { toggleCollapse(g.title, target, groups) }))
            if (closed) continue
            for (it in g.items.take(300)) {
                rows.add(Row(it.title, it.sub, it.size, key = it.path, icon = it.icon, iconColor = g.color,
                    expand = it.path, expandDir = it.isDir))
            }
            if (g.items.size > 300) rows.add(Row("+ ${g.items.size - 300} itens", "Incluídos ao selecionar o grupo pela caixa do cabeçalho.", monoSub = false))
        }
        val pClosed = PROTECTED in collapsedGroups
        rows.add(Row("Áreas protegidas pelo Android", if (pClosed) "" else "Nenhum app sem root apaga isso diretamente. Caminhos alternativos:",
            icon = R.drawable.ic_lock, iconColor = DIM, header = true, monoSub = false,
            headerAction = { if (pClosed) "EXPANDIR" else "RECOLHER" },
            trailingIcon = if (pClosed) R.drawable.ic_expand_more else R.drawable.ic_expand_less,
            onClick = { toggleCollapse(PROTECTED, target, groups) }))
        if (pClosed) return
        rows.add(Row("Android/data e Android/obb", "Dados de apps e jogos. Medidos por app na aba Apps.", icon = R.drawable.ic_storage, iconColor = SUB, monoSub = false, chevron = true, onClick = { showTab(3) }))
        rows.add(Row("Cache dos apps", "Aba Apps → toque no app → Limpar cache.", icon = R.drawable.ic_apps, iconColor = SUB, monoSub = false, chevron = true, onClick = { showTab(3) }))
        rows.add(Row("Lixeira da Galeria", "Galeria → Menu → Lixeira → Esvaziar. Itens ficam 30 dias.", icon = R.drawable.ic_gallery, iconColor = SUB, monoSub = false, chevron = true, onClick = { openGallery() }))
        rows.add(Row("Lixeira do Meus Arquivos", "Meus Arquivos → menu ⋮ → Lixeira → Esvaziar.", icon = R.drawable.ic_folder, iconColor = SUB, monoSub = false, chevron = true, onClick = { openApp("com.sec.android.app.myfiles") }))
        rows.add(Row("Sistema Android", "Sistema operacional e atualizações. Não removível.", icon = R.drawable.ic_chip, iconColor = SUB, monoSub = false))
        rows.add(Row("Configurações de armazenamento", "Abre a tela de armazenamento do sistema.", icon = R.drawable.ic_settings, iconColor = SUB, monoSub = false, chevron = true, onClick = { safeStart(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)) }))
    }

    private fun toggleGroup(g: JunkGroup) {
        val sel = AppState.selected
        if (g.items.all { it.path in sel }) g.items.forEach { sel.remove(it.path) }
        else g.items.forEach { sel[it.path] = it.size }
        updateSelBar()
        currentAdapter?.notifyDataSetChanged()
    }

    private fun openApp(pkg: String) {
        val i = packageManager.getLaunchIntentForPackage(pkg)
        if (i != null) safeStart(i) else toast("App não instalado")
    }

    private fun openGallery() {
        val i = packageManager.getLaunchIntentForPackage("com.sec.android.gallery3d")
            ?: Intent(Intent.ACTION_VIEW).setType("image/*")
        safeStart(i)
    }

    private fun openFile(path: String) {
        val uri = FileShareProvider.uriFor(path)
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, FileShareProvider.mimeOf(File(path).name))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(Intent.createChooser(i, "Abrir com"))
        } catch (e: Exception) {
            toast("Nenhum app consegue abrir este arquivo")
        }
    }

    // ================= Seleção e exclusão =================

    private fun toggle(key: String, size: Long) {
        if (AppState.selected.remove(key) == null) AppState.selected[key] = size
        updateSelBar()
        currentAdapter?.notifyDataSetChanged()
    }

    /** Remove itens que já estão dentro de uma pasta marcada (pra não contar 2x). */
    private fun effectiveSelection(): List<String> {
        val keys = AppState.selected.keys.sortedBy { it.length }
        val chosen = HashSet<String>()
        val out = ArrayList<String>()
        for (k in keys) {
            var p = File(k).parent
            var covered = false
            while (p != null) {
                if (p in chosen) { covered = true; break }
                p = File(p).parent
            }
            if (!covered) { out.add(k); chosen.add(k) }
        }
        return out
    }

    private fun updateSelBar() {
        if (currentTab == 3) {
            val apps = AppState.apps.orEmpty().filter { it.pkg in AppState.selectedApps }
            if (apps.isEmpty()) { selBar.visibility = View.GONE; return }
            selText.text = "${apps.size} ${if (apps.size == 1) "app" else "apps"} · ${fmt(apps.sumOf { it.total })}"
            fileSelBtns.visibility = View.GONE
            appSelBtns.visibility = View.VISIBLE
            selBar.visibility = View.VISIBLE
            return
        }
        fileSelBtns.visibility = View.VISIBLE
        appSelBtns.visibility = View.GONE
        if (AppState.selected.isEmpty()) { selBar.visibility = View.GONE; return }
        val eff = effectiveSelection()
        val total = eff.sumOf { AppState.selected[it] ?: 0L }
        selText.text = "${eff.size} · ${fmt(total)}"
        selBar.visibility = View.VISIBLE
    }

    private fun confirmDelete() {
        val scan = AppState.scan ?: return
        val paths = effectiveSelection()
        if (paths.isEmpty()) return
        val total = paths.sumOf { AppState.selected[it] ?: 0L }
        val preview = paths.take(8).joinToString("\n") { "· " + prettyPath(it) } +
            (if (paths.size > 8) "\n+ ${paths.size - 8} itens" else "")
        AlertDialog.Builder(this)
            .setTitle("Excluir ${paths.size} item(ns)?")
            .setMessage("Libera aproximadamente ${fmt(total)}.\n\nA exclusão é permanente: os itens não vão para a lixeira.\n\n$preview")
            .setPositiveButton("Excluir") { _, _ -> doDelete(scan, paths) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun doDelete(scan: ScanResult, paths: List<String>) {
        val before = freeBytes()
        val dlg = AlertDialog.Builder(this).setMessage("Excluindo…").setCancelable(false).show()
        val sizes = HashMap(AppState.selected)
        thread {
            val r = try { scan.deletePaths(applicationContext, paths, sizes) } catch (e: Throwable) { DeleteResult(0, paths.size, 0, paths) }
            ui.post {
                dlg.dismiss()
                AppState.selected.clear()
                val gained = (freeBytes() - before).coerceAtLeast(0)
                var msg = "Excluídos: ${r.ok}\nLiberado: ${fmt(maxOf(r.freed, gained))}"
                if (r.failed > 0) msg += "\n\nFalharam ${r.failed}:\n" + r.failedPaths.take(5).joinToString("\n") { "· " + prettyPath(it) }
                AlertDialog.Builder(this).setTitle("Concluído").setMessage(msg).setPositiveButton("OK", null).show()
                persist()
                showTab(currentTab)
            }
        }
    }

    // ================= Lista =================

    private fun list(rows: List<Row>): ListView {
        val lv = ListView(this)
        lv.divider = ColorDrawable(BORDER)
        lv.dividerHeight = 1
        lv.selector = ColorDrawable(0)
        lv.isFastScrollEnabled = rows.size > 60
        if (rows.any { it.cells != null }) lv.divider = null
        lv.clipToPadding = false
        lv.setPadding(0, 0, 0, dp(8))
        val ad = object : BaseAdapter() {
            override fun getCount() = rows.size
            override fun getItem(position: Int) = rows[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val r = rows[position]
                if (r === expandedRow) {
                    expandedView?.let { v ->
                        expandedCb?.isChecked = r.key != null && r.key in AppState.selected
                        refreshSelBtn(r)
                        (v.parent as? ViewGroup)?.takeIf { it !== lv }?.removeView(v)
                        return v
                    }
                }
                return if (r.cells != null) buildGridRow(r) else buildRow(r)
            }
        }
        lv.adapter = ad
        currentAdapter = ad
        currentList = lv
        currentRows = rows
        return lv
    }

    private fun buildRow(r: Row): View {
        val h = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(14), dp(10))
            minimumHeight = dp(60)
        }
        var cb: CheckBox? = null
        val key = r.key
        if (key != null) {
            cb = CheckBox(this).apply {
                isChecked = key in AppState.selected
                buttonTintList = ColorStateList.valueOf(ACCENT)
                setOnClickListener { toggle(key, r.size) }
            }
            h.addView(cb)
        } else if (r.onGroupCheck != null) {
            h.addView(CheckBox(this).apply {
                isChecked = r.groupChecked?.invoke() == true
                buttonTintList = ColorStateList.valueOf(ACCENT)
                setOnClickListener { r.onGroupCheck.invoke() }
            })
        } else {
            h.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
        }
        val appIconFn = r.appIcon
        if (appIconFn != null) {
            val d = appIconFn()
            if (d != null) h.addView(ImageView(this).apply { setImageDrawable(d) }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(12) })
            else h.addView(iconBox(R.drawable.ic_apps, APPS_COLOR, 36, 20), LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(12) })
        } else if (r.icon != 0) {
            val p = r.expand
            if (p != null && !r.expandDir && Thumbs.supports(p)) {
                val box = FrameLayout(this).apply { background = rounded(withAlpha(r.iconColor, 0x24), 10); clipToOutline = true }
                box.addView(icon(r.icon, r.iconColor, 20), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
                val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                box.addView(iv, FrameLayout.LayoutParams(MATCH, MATCH))
                Thumbs.bind(this, iv, p)
                h.addView(box, LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(12) })
            } else {
                h.addView(iconBox(r.icon, r.iconColor, 36, 20), LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(12) })
            }
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(tv(r.title, 14f, TXT, r.header).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.MIDDLE })
        if (r.subtitle.isNotEmpty()) {
            val sub = if (r.monoSub) mono(r.subtitle, 10.5f, SUB) else tv(r.subtitle, 12f, SUB)
            sub.maxLines = if (r.header) 5 else 3
            sub.ellipsize = TextUtils.TruncateAt.END
            texts.addView(sub, lpTop(2))
        }
        if (r.fraction >= 0) texts.addView(segBar(listOf(r.fraction to r.barColor), 3), lpBar(3, 7))
        r.headerAction?.let { texts.addView(tv(it(), 10f, SUB, true).apply { letterSpacing = 0.1f }, lpTop(if (r.subtitle.isEmpty()) 4 else 8)) }
        h.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (r.size >= 0) h.addView(mono(fmt(r.size), 13f, if (r.header) r.iconColor else TXT, true).apply { setPadding(dp(10), 0, 0, 0) })
        if (r.chevron) h.addView(icon(R.drawable.ic_chevron, DIM, 18), LinearLayout.LayoutParams(dp(18), dp(18)).apply { leftMargin = dp(6) })
        if (r.trailingIcon != 0) h.addView(icon(r.trailingIcon, SUB, 22), LinearLayout.LayoutParams(dp(22), dp(22)).apply { leftMargin = dp(6) })

        h.background = if (r.header) ColorDrawable(SURFACE2) else ripple()
        h.setOnClickListener {
            val oc = r.onClick
            when {
                oc != null -> oc()
                r.expand != null -> toggleExpand(r)
                key != null -> { toggle(key, r.size); cb?.isChecked = key in AppState.selected }
            }
        }
        h.setOnLongClickListener {
            val ol = r.onLong
            when {
                ol != null -> { ol(); true }
                r.longExpands -> { toggleExpand(r); true }
                key != null -> { toggle(key, r.size); cb?.isChecked = key in AppState.selected; true }
                else -> false
            }
        }
        if (r !== expandedRow) return h

        // Linha aberta: linha + visualizador embaixo, com marcador lateral
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SURFACE)
        }
        h.background = ColorDrawable(withAlpha(ACCENT, 0x14))
        wrap.addView(h)
        wrap.addView(buildPanel(r))
        val outer = LinearLayout(this)
        outer.addView(View(this).apply { setBackgroundColor(ACCENT) }, LinearLayout.LayoutParams(dp(3), MATCH))
        outer.addView(wrap, LinearLayout.LayoutParams(0, WRAP, 1f))
        expandedView = outer
        expandedCb = cb
        return outer
    }

    // ================= Modo grade =================

    /** Agrupa as linhas de itens em linhas de [COLS] células; cabeçalhos continuam como linhas normais. */
    private fun gridify(rows: List<Row>): List<Row> {
        val out = ArrayList<Row>()
        val buf = ArrayList<Row>()
        fun flush() { buf.chunked(COLS).forEach { out.add(Row("", cells = it)) }; buf.clear() }
        for (r in rows) if (r.expand != null && !r.header) buf.add(r) else { flush(); out.add(r) }
        flush()
        return out
    }

    private fun maybeGrid(rows: List<Row>) = if (gridMode) gridify(rows) else rows

    private fun buildGridRow(r: Row): View {
        val row = LinearLayout(this).apply { setPadding(dp(10), dp(4), dp(10), dp(4)) }
        for (i in 0 until COLS) {
            val lp = LinearLayout.LayoutParams(0, WRAP, 1f).apply { setMargins(dp(3), 0, dp(3), 0) }
            val c = r.cells!!.getOrNull(i)
            row.addView(if (c == null) View(this) else buildCell(c), lp)
        }
        return row
    }

    private fun oval(color: Int, stroke: Int? = null) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL; setColor(color); if (stroke != null) setStroke(dp(2), stroke)
    }

    private fun buildCell(c: Row): View {
        val key = c.key
        val sel = key != null && key in AppState.selected
        val sq = SquareFrame(this).apply {
            background = rounded(SURFACE2, 10, BORDER)
            clipToOutline = true
        }
        sq.addView(iconBox(c.icon, c.iconColor, 46, 26), FrameLayout.LayoutParams(dp(46), dp(46), Gravity.CENTER).apply { bottomMargin = dp(14) })
        val p = c.expand
        if (p != null && !c.expandDir && Thumbs.supports(p)) {
            val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            sq.addView(iv, FrameLayout.LayoutParams(MATCH, MATCH))
            Thumbs.bind(this, iv, p)
        }
        if (p != null && Cat.of(c.title) == Cat.VIDEO) {
            sq.addView(FrameLayout(this).apply {
                background = oval(0x99000000.toInt())
                addView(icon(R.drawable.ic_play, 0xFFFFFFFF.toInt(), 14), FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER))
            }, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.START).apply { setMargins(dp(6), dp(6), 0, 0) })
        }
        val ov = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0xE0000000.toInt()))
            setPadding(dp(7), dp(16), dp(7), dp(6))
        }
        ov.addView(tv(c.title, 10.5f, 0xFFFFFFFF.toInt()).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE })
        if (c.size >= 0) ov.addView(mono(fmt(c.size), 9.5f, 0xFFD5DCE6.toInt()))
        sq.addView(ov, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        if (key != null) {
            val dot = FrameLayout(this).apply {
                background = if (sel) oval(ACCENT, 0xFFFFFFFF.toInt()) else oval(0x66000000, 0xE6FFFFFF.toInt())
                if (sel) addView(icon(R.drawable.ic_check, 0xFFFFFFFF.toInt(), 14), FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER))
                setOnClickListener { toggle(key, c.size) }
            }
            // área de toque maior que o círculo
            sq.addView(FrameLayout(this).apply {
                addView(dot, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
                setOnClickListener { toggle(key, c.size) }
            }, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP or Gravity.END))
        }
        if (sel) sq.foreground = GradientDrawable().apply {
            setColor(withAlpha(ACCENT, 0x33)); cornerRadius = dp(10).toFloat(); setStroke(dp(3), ACCENT)
        }
        sq.setOnClickListener { c.onClick?.invoke() ?: openViewerFor(c) }
        sq.setOnLongClickListener { if (key != null) { toggle(key, c.size); true } else false }
        return sq
    }

    // ================= Visualizador em tela cheia =================

    private fun openViewerFor(c: Row) {
        val items = currentRows.flatMap { it.cells ?: emptyList() }.filter { it.onClick == null && it.expand != null }
        openViewer(items, items.indexOfFirst { it === c }.coerceAtLeast(0))
    }

    private fun openViewer(items: List<Row>, start: Int) {
        if (items.isEmpty()) return
        collapse()
        val d = Dialog(this, android.R.style.Theme_Material_NoActionBar)
        var idx = start
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF000000.toInt()) }
        root.setOnApplyWindowInsetsListener { v, ins ->
            val s = ins.getInsets(WindowInsets.Type.systemBars()); v.setPadding(s.left, s.top, s.right, s.bottom); ins
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(4), dp(12), dp(4)) }
        top.addView(iconButton(R.drawable.ic_close, "Fechar") { d.dismiss() })
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = tv("", 14f, TXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE }
        val meta = mono("", 10.5f, SUB).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        titles.addView(title); titles.addView(meta)
        top.addView(titles, LinearLayout.LayoutParams(0, WRAP, 1f))
        val counter = mono("", 12f, SUB, true)
        top.addView(counter)
        root.addView(top)
        val body = FrameLayout(this).apply { setPadding(dp(8), dp(8), dp(8), dp(8)) }
        root.addView(body, LinearLayout.LayoutParams(MATCH, 0, 1f))
        val acts = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(8), dp(4), dp(10)) }
        root.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; setBackgroundColor(SURFACE); addView(acts) })

        lateinit var render: () -> Unit
        val selBtn = button("Selecionar", R.drawable.ic_check, Btn.SECONDARY) {}
        fun go(delta: Int) { val n = idx + delta; if (n in items.indices) { idx = n; render() } }
        acts.addView(button("", R.drawable.ic_back, Btn.SECONDARY) { go(-1) })
        acts.addView(selBtn)
        acts.addView(button("Renomear", R.drawable.ic_edit, Btn.SECONDARY) { val p = items[idx].expand!!; d.dismiss(); renameDialog(p) })
        acts.addView(button("Mover/copiar", R.drawable.ic_move, Btn.SECONDARY) {
            val p = items[idx].expand!!; d.dismiss()
            pickDestination("Mover ou copiar \"${File(p).name}\"") { dest, move -> runTransfer(listOf(p), dest, move) }
        })
        acts.addView(button("Abrir externo", R.drawable.ic_open, Btn.SECONDARY) { openFile(items[idx].expand!!) })
        acts.addView(button("", R.drawable.ic_chevron, Btn.SECONDARY) { go(1) })
        selBtn.setOnClickListener {
            val r = items[idx]; r.key?.let { toggle(it, r.size) }; render()
        }

        render = {
            stopMedia()
            val token = ++viewerToken
            val r = items[idx]
            val f = File(r.expand!!)
            title.text = r.title
            meta.text = "${if (r.size >= 0) fmt(r.size) else ""} · ${date(f.lastModified())} · ${prettyPath(f.parent ?: "")}"
            counter.text = "${idx + 1} / ${items.size}"
            val sel = r.key != null && r.key in AppState.selected
            selBtn.text = if (sel) "Desmarcar" else "Selecionar"
            setBtnIcon(selBtn, if (sel) R.drawable.ic_close else R.drawable.ic_check, TXT)
            selBtn.visibility = if (r.key != null) View.VISIBLE else View.GONE
            body.removeAllViews()
            body.addView(mono("Carregando…", 11.5f, SUB), FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
            fillPreview(body, f, r.expandDir, big = true, alive = { viewerToken == token && d.isShowing })
        }

        val gd = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (Math.abs(vx) > Math.abs(vy) && Math.abs(vx) > 500) { go(if (vx < 0) 1 else -1); return true }
                return false
            }
        })
        body.setOnTouchListener { _, e -> gd.onTouchEvent(e); true }
        d.setContentView(root)
        d.setOnDismissListener {
            viewerToken++
            stopMedia()
            updateSelBar()
            currentAdapter?.notifyDataSetChanged()
        }
        d.show()
        d.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        render()
    }

    // ================= Visualizador (linha expandida) =================

    private fun collapse() {
        stopMedia()
        expandedRow = null
        expandedView = null
        expandedCb = null
        expandedSelBtn = null
    }

    private fun toggleExpand(r: Row) {
        val was = expandedRow
        collapse()
        if (was !== r) expandedRow = r
        currentAdapter?.notifyDataSetChanged()
        if (expandedRow != null) ensureExpandedVisible()
    }

    /** Rola a lista para mostrar o visualizador aberto inteiro (ou pelo menos o topo dele). */
    private fun ensureExpandedVisible() {
        val lv = currentList ?: return
        val idx = currentRows.indexOfFirst { it === expandedRow }
        if (idx < 0) return
        lv.post {
            val child = lv.getChildAt(idx - lv.firstVisiblePosition)
            if (child == null) { lv.setSelectionFromTop(idx, 0); return@post }
            val overflow = child.bottom - lv.height
            if (overflow > 0) lv.smoothScrollBy(minOf(overflow, child.top), 250)
        }
    }

    private fun refreshSelBtn(r: Row) {
        val key = r.key ?: return
        val b = expandedSelBtn ?: return
        val sel = key in AppState.selected
        b.text = if (sel) "Desmarcar" else "Selecionar"
        setBtnIcon(b, if (sel) R.drawable.ic_close else R.drawable.ic_check, TXT)
    }

    private fun metaRow(k: String, v: String) = LinearLayout(this).apply {
        setPadding(0, dp(2), 0, dp(2))
        addView(tv(k.uppercase(), 9.5f, DIM, true).apply { letterSpacing = 0.1f }, LinearLayout.LayoutParams(dp(86), WRAP))
        addView(mono(v, 11f, TXT).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.MIDDLE }, LinearLayout.LayoutParams(0, WRAP, 1f))
    }

    private fun buildPanel(r: Row): View {
        val path = r.expand!!
        val f = File(path)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(2), dp(14), dp(14))
        }
        val body = FrameLayout(this).apply {
            background = rounded(SURFACE3, 10, BORDER)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        body.addView(mono("Carregando…", 11.5f, SUB))
        panel.addView(body, LinearLayout.LayoutParams(MATCH, WRAP))

        val meta = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(2), dp(10), 0, dp(6)) }
        meta.addView(metaRow("Caminho", prettyPath(path)))
        meta.addView(metaRow("Tamanho", if (r.size >= 0) "${fmt(r.size)}  (${String.format(PT_BR, "%,d", r.size)} bytes)" else "—"))
        meta.addView(metaRow("Modificado", SimpleDateFormat("dd/MM/yyyy HH:mm", PT_BR).format(Date(f.lastModified()))))
        meta.addView(metaRow("Tipo", if (r.expandDir) "pasta" else FileShareProvider.mimeOf(f.name)))
        panel.addView(meta)

        val acts = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, 0) }
        acts.addView(button("Renomear", R.drawable.ic_edit, Btn.SECONDARY) { renameDialog(path) })
        acts.addView(button("Mover/copiar", R.drawable.ic_move, Btn.SECONDARY) {
            pickDestination("Mover ou copiar \"${f.name}\"") { dest, move -> runTransfer(listOf(path), dest, move) }
        })
        if (!r.expandDir) acts.addView(button("Abrir externo", R.drawable.ic_open, Btn.SECONDARY) { openFile(path) })
        if (r.expandDir && currentTab != 2) acts.addView(button("Abrir pasta", R.drawable.ic_folder, Btn.SECONDARY) {
            AppState.scan?.dirIndex?.get(path)?.let { folderNode = it; showTab(2) }
        })
        if (!r.expandDir && currentTab != 2) acts.addView(button("Ver na pasta", R.drawable.ic_folder, Btn.SECONDARY) {
            AppState.scan?.fileIndex?.get(path)?.parent?.let { folderNode = it; showTab(2) }
        })
        r.key?.let { key ->
            val b = button("Selecionar", R.drawable.ic_check, Btn.SECONDARY) { toggle(key, r.size) }
            expandedSelBtn = b
            refreshSelBtn(r)
            acts.addView(b)
        }
        panel.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(acts) })

        fillPreview(body, f, r.expandDir)
        return panel
    }

    private fun msgView(s: String) = tv(s, 12.5f, SUB)

    private fun section(title: String, v: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(label(title))
        addView(v, lpTop(8))
    }

    /** Monta o conteúdo do visualizador. Trabalho pesado em segundo plano; a view é montada na tela. */
    private fun fillPreview(body: FrameLayout, f: File, isDir: Boolean, big: Boolean = false, alive: (() -> Boolean)? = null) {
        val owner = expandedRow
        val isAlive = alive ?: { expandedRow === owner }
        fun show(make: () -> View) {
            if (!isAlive()) return
            body.removeAllViews()
            val v = try { make() } catch (e: Throwable) { msgView("Não foi possível exibir: ${e.message}") }
            body.addView(v, FrameLayout.LayoutParams(MATCH, WRAP, if (big) Gravity.CENTER else Gravity.TOP))
            if (alive == null) ensureExpandedVisible()
        }
        bigPreview = big
        if (isDir) { show { dirPreview(f) }; return }
        val cat = Cat.of(f.name)
        val ext = extOf(f.name)
        when {
            cat == Cat.AUDIO -> show { audioPreview(f) }
            cat == Cat.VIDEO -> thread {
                val thumb = try { ThumbnailUtils.createVideoThumbnail(f, Size(960, 540), null) } catch (e: Throwable) { null }
                ui.post { show { videoPreview(body, f, thumb) } }
            }
            cat == Cat.IMAGE -> thread {
                val d = try { decodeImage(f) } catch (e: Throwable) { null }
                ui.post {
                    show {
                        if (d == null) msgView("Não foi possível decodificar esta imagem.") else LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(imageView(d))
                            if (d.intrinsicWidth > 0) addView(mono("${d.intrinsicWidth} × ${d.intrinsicHeight} px (prévia)", 10.5f, DIM), lpTop(6))
                        }
                    }
                }
            }
            ext == "pdf" -> thread {
                val res = try { renderPdf(f) } catch (e: Throwable) { null }
                ui.post {
                    show {
                        if (res == null) msgView("Não foi possível abrir este PDF.")
                        else section("Página 1 de ${res.second}", imageView(BitmapDrawable(resources, res.first)))
                    }
                }
            }
            cat == Cat.APK -> thread {
                val info = apkInfo(f)
                ui.post { show { apkView(info) } }
            }
            ext in setOf("zip", "obb", "jar", "cbz", "epub") -> thread {
                val res = try {
                    ZipFile(f).use { z ->
                        val names = z.entries().asSequence().take(25)
                            .map { e -> (if (e.isDirectory) "d  " else "-  ") + e.name + if (!e.isDirectory && e.size >= 0) "  ${fmt(e.size)}" else "" }
                            .toList()
                        z.size() to (names.joinToString("\n") + if (z.size() > 25) "\n…" else "")
                    }
                } catch (e: Throwable) { null }
                ui.post {
                    show {
                        if (res == null) msgView("Não foi possível ler o conteúdo deste arquivo compactado.")
                        else section("${fmtN(res.first)} entradas", monoView(res.second))
                    }
                }
            }
            else -> thread {
                val txt = try {
                    if (FileOps.isTextLike(f)) FileOps.tailLines(f, 25) else null
                } catch (e: Throwable) { null }
                ui.post {
                    show {
                        when {
                            txt == null -> msgView("Sem pré-visualização para este tipo de arquivo (.${ext.ifEmpty { "?" }}). Use \"Abrir externo\".")
                            txt.isEmpty() -> msgView("Arquivo vazio.")
                            else -> section("Últimas 25 linhas", monoView(numbered(txt)))
                        }
                    }
                }
            }
        }
    }

    private fun numbered(txt: String): String {
        val lines = txt.split("\n")
        val w = lines.size.toString().length
        return lines.mapIndexed { i, l -> "${(i + 1).toString().padStart(w)} │ $l" }.joinToString("\n")
    }

    private var bigPreview = false

    private fun imageView(d: Drawable) = ImageView(this).apply {
        adjustViewBounds = true
        maxHeight = if (bigPreview) (resources.displayMetrics.heightPixels * 0.68).toInt() else dp(460)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setImageDrawable(d)
        if (d is AnimatedImageDrawable) d.start()
    }

    private fun monoView(txt: String) = TextView(this).apply {
        text = txt
        typeface = MONO
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        setTextColor(0xFFC9D4E3.toInt())
        setLineSpacing(0f, 1.1f)
    }

    private fun decodeImage(f: File): Drawable =
        ImageDecoder.decodeDrawable(ImageDecoder.createSource(f)) { dec, info, _ ->
            val big = maxOf(info.size.width, info.size.height)
            var s = 1
            while (big / (s * 2) >= 1400) s *= 2
            dec.setTargetSampleSize(s)
        }

    private fun renderPdf(f: File): Pair<Bitmap, Int> {
        val pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        val r = PdfRenderer(pfd)
        try {
            val pg = r.openPage(0)
            val w = 1080
            val h = (w * pg.height / pg.width.toFloat()).toInt().coerceAtMost(4000)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(0xFFFFFFFF.toInt())
            pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            pg.close()
            return bmp to r.pageCount
        } finally {
            r.close()
        }
    }

    private class ApkData(val label: String, val pkg: String, val version: String, val installed: String?, val icon: Drawable?)

    @Suppress("DEPRECATION")
    private fun apkInfo(f: File): ApkData? {
        val pm = packageManager
        val pi = try { pm.getPackageArchiveInfo(f.path, 0) } catch (e: Throwable) { null } ?: return null
        val ai = pi.applicationInfo ?: return null
        ai.sourceDir = f.path
        ai.publicSourceDir = f.path
        val label = try { ai.loadLabel(pm).toString() } catch (e: Throwable) { pi.packageName }
        val icon = try { ai.loadIcon(pm) } catch (e: Throwable) { null }
        val inst = try { pm.getPackageInfo(pi.packageName, 0).versionName } catch (e: Throwable) { null }
        return ApkData(label, pi.packageName, pi.versionName ?: "?", inst, icon)
    }

    private fun apkView(a: ApkData?): View {
        if (a == null) return msgView("Instalador sem detalhes legíveis (pode ser .apks/.xapk).")
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val top = LinearLayout(this@MainActivity).apply { gravity = Gravity.CENTER_VERTICAL }
            a.icon?.let { top.addView(ImageView(this@MainActivity).apply { setImageDrawable(it) }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(12) }) }
            val col = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            col.addView(tv(a.label, 14.5f, TXT, true))
            col.addView(mono(a.pkg, 10.5f, SUB))
            top.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(top)
            addView(metaRow("Versão", a.version), lpTop(10))
            val status = if (a.installed != null) "instalado (v${a.installed}) — instalador dispensável" else "não instalado"
            addView(LinearLayout(this@MainActivity).apply {
                setPadding(0, dp(2), 0, 0)
                addView(tv("STATUS", 9.5f, DIM, true).apply { letterSpacing = 0.1f }, LinearLayout.LayoutParams(dp(86), WRAP))
                addView(mono(status, 11f, if (a.installed != null) OK else WARN), LinearLayout.LayoutParams(0, WRAP, 1f))
            })
        }
    }

    private class DirItem(val icon: Int, val color: Int, val name: String, val size: Long)

    private fun dirPreview(f: File): View {
        val node = AppState.scan?.dirIndex?.get(f.path)?.takeIf { !it.deleted }
        if (node?.locked == true) return msgView("Pasta protegida pelo Android. O tamanho aparece em cada app, na aba Apps.")
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val items: List<DirItem>
        if (node != null) {
            col.addView(label("Conteúdo · ${fmtN(node.count)} arq · ${fmt(node.size)}"))
            items = node.dirs.filter { !it.deleted }.map { DirItem(R.drawable.ic_folder, ACCENT, it.name, it.size) } +
                node.files.filter { !it.deleted }.map { DirItem(it.cat.icon, it.cat.color, it.name, it.size) }
        } else {
            val kids = f.listFiles()?.toList() ?: emptyList()
            col.addView(label("Conteúdo · ${kids.size} itens"))
            items = kids.map {
                if (it.isDirectory) DirItem(R.drawable.ic_folder, ACCENT, it.name, -1)
                else Cat.of(it.name).let { c -> DirItem(c.icon, c.color, it.name, it.length()) }
            }
        }
        if (items.isEmpty()) col.addView(msgView("Pasta vazia."), lpTop(6))
        val sorted = items.sortedByDescending { it.size }
        val max = (sorted.firstOrNull()?.size ?: 1L).coerceAtLeast(1)
        for (it in sorted.take(12)) {
            val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, 0) }
            r.addView(icon(it.icon, it.color, 16), LinearLayout.LayoutParams(dp(16), dp(16)).apply { rightMargin = dp(8) })
            val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            mid.addView(mono(it.name, 11f, TXT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE })
            if (it.size >= 0) mid.addView(segBar(listOf(it.size.toFloat() / max to it.color), 2), lpBar(2, 3))
            r.addView(mid, LinearLayout.LayoutParams(0, WRAP, 1f))
            if (it.size >= 0) r.addView(mono(fmt(it.size), 11f, SUB).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(78), WRAP))
            col.addView(r)
        }
        if (sorted.size > 12) col.addView(mono("+ ${sorted.size - 12} itens", 10.5f, DIM), lpTop(6))
        return col
    }

    // ----- Áudio e vídeo -----

    private fun stopMedia() {
        ui.removeCallbacks(ticker)
        mediaTick = null
        try { mediaPlayer?.release() } catch (_: Throwable) {}
        mediaPlayer = null
        try { videoView?.stopPlayback() } catch (_: Throwable) {}
        videoView = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun mmss(ms: Int): String {
        val s = (ms.coerceAtLeast(0)) / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    private fun mediaControls(isPlaying: () -> Boolean, toggle: () -> Unit, pos: () -> Int, dur: () -> Int, seek: (Int) -> Unit): View {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, 0) }
        val play = FrameLayout(this).apply { background = rounded(ACCENT, 18) }
        val playIcon = icon(R.drawable.ic_pause, 0xFFFFFFFF.toInt(), 20)
        play.addView(playIcon, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        val sb = SeekBar(this).apply {
            progressTintList = ColorStateList.valueOf(ACCENT)
            thumbTintList = ColorStateList.valueOf(ACCENT)
            progressBackgroundTintList = ColorStateList.valueOf(TRACK)
        }
        val time = mono("0:00 / 0:00", 11f, SUB)
        fun syncIcon() = playIcon.setImageDrawable(getDrawable(if (isPlaying()) R.drawable.ic_pause else R.drawable.ic_play)!!.mutate().apply { setTint(0xFFFFFFFF.toInt()) })
        play.setOnClickListener { toggle(); syncIcon() }
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) seek(p) }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        row.addView(play, LinearLayout.LayoutParams(dp(36), dp(36)))
        row.addView(sb, LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(time)
        var wasPlaying: Boolean? = null
        mediaTick = {
            val d = dur()
            if (d > 0) { sb.max = d; sb.progress = pos() }
            time.text = "${mmss(pos())} / ${mmss(d)}"
            val p = isPlaying()
            if (p != wasPlaying) { wasPlaying = p; syncIcon() }
        }
        ui.removeCallbacks(ticker)
        ui.post(ticker)
        return row
    }

    private fun audioPreview(f: File): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(iconBox(R.drawable.ic_audio, Cat.AUDIO.color, 40, 22), LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(12) })
        head.addView(tv(f.name, 13.5f, TXT, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.MIDDLE }, LinearLayout.LayoutParams(0, WRAP, 1f))
        col.addView(head)
        val start = button("Reproduzir", R.drawable.ic_play, Btn.PRIMARY) {}
        col.addView(start, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(10) })
        start.setOnClickListener {
            stopMedia()
            val mp = MediaPlayer()
            try {
                mp.setDataSource(f.path)
                mp.prepare()
                mp.start()
            } catch (e: Throwable) {
                mp.release(); toast("Não foi possível reproduzir este áudio"); return@setOnClickListener
            }
            mediaPlayer = mp
            col.removeView(start)
            col.addView(mediaControls(
                isPlaying = { try { mp.isPlaying } catch (e: Throwable) { false } },
                toggle = { try { if (mp.isPlaying) mp.pause() else mp.start() } catch (_: Throwable) {} },
                pos = { try { mp.currentPosition } catch (e: Throwable) { 0 } },
                dur = { try { mp.duration } catch (e: Throwable) { 0 } },
                seek = { try { mp.seekTo(it) } catch (_: Throwable) {} },
            ))
        }
        return col
    }

    private fun videoPreview(body: FrameLayout, f: File, thumb: Bitmap?): View {
        val aspect = if (thumb != null && thumb.height > 0) thumb.width.toFloat() / thumb.height else 16f / 9
        val frame = FrameLayout(this)
        if (thumb != null) frame.addView(imageView(BitmapDrawable(resources, thumb)), FrameLayout.LayoutParams(MATCH, WRAP))
        else frame.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(140)
            addView(icon(R.drawable.ic_video, DIM, 40))
        }, FrameLayout.LayoutParams(MATCH, WRAP))
        val playBtn = FrameLayout(this).apply { background = rounded(withAlpha(ACCENT, 0xE6), 28) }
        playBtn.addView(icon(R.drawable.ic_play, 0xFFFFFFFF.toInt(), 30), FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
        frame.addView(playBtn, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(frame) }
        if (thumb == null) col.addView(mono("sem miniatura disponível", 10.5f, DIM), lpTop(6))
        playBtn.setOnClickListener {
            stopMedia()
            val w = (body.width - body.paddingLeft - body.paddingRight).takeIf { it > 0 } ?: (resources.displayMetrics.widthPixels - dp(60))
            val h = (w / aspect).toInt().coerceAtMost(if (bigPreview) (resources.displayMetrics.heightPixels * 0.62).toInt() else dp(480))
            val vv = VideoView(this)
            videoView = vv
            col.removeAllViews()
            val holder = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
            holder.addView(vv, FrameLayout.LayoutParams(MATCH, h, Gravity.CENTER))
            col.addView(holder, LinearLayout.LayoutParams(MATCH, h))
            col.addView(mediaControls(
                isPlaying = { vv.isPlaying },
                toggle = { if (vv.isPlaying) vv.pause() else vv.start() },
                pos = { vv.currentPosition },
                dur = { vv.duration.coerceAtLeast(0) },
                seek = { vv.seekTo(it) },
            ))
            vv.setOnErrorListener { _, _, _ -> toast("Não foi possível reproduzir aqui; use \"Abrir externo\""); true }
            vv.setVideoPath(f.path)
            vv.setOnPreparedListener { vv.start() }
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            ensureExpandedVisible()
        }
        return col
    }

    // ================= Gerenciar: renomear / mover / copiar =================

    private fun nameInput(initial: String, selectUntilExt: Boolean): EditText = EditText(this).apply {
        setText(initial)
        setSingleLine()
        setTextColor(TXT)
        typeface = MONO
        backgroundTintList = ColorStateList.valueOf(ACCENT)
        val dot = initial.lastIndexOf('.')
        if (selectUntilExt && dot > 0) setSelection(0, dot) else selectAll()
    }

    private fun padded(v: View) = FrameLayout(this).apply {
        setPadding(dp(20), dp(8), dp(20), 0)
        addView(v)
    }

    private fun renameDialog(path: String) {
        val f = File(path)
        val et = nameInput(f.name, !f.isDirectory)
        val dlg = AlertDialog.Builder(this)
            .setTitle(if (f.isDirectory) "Renomear pasta" else "Renomear arquivo")
            .setView(padded(et))
            .setPositiveButton("Renomear", null)
            .setNegativeButton("Cancelar", null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val newName = et.text.toString().trim()
                if (newName == f.name) { dlg.dismiss(); return@setOnClickListener }
                val oldMedia = FileOps.listForMediaScan(f)
                try {
                    val t = FileOps.rename(f, newName)
                    AppState.scan?.let { s -> s.removePath(path); s.addPath(t.absolutePath) }
                    AppState.selected.remove(path)?.let { AppState.selected[t.absolutePath] = it }
                    mediaScan(oldMedia + FileOps.listForMediaScan(t))
                    dlg.dismiss()
                    toast("Renomeado para \"${t.name}\"")
                    persist()
                    showTab(currentTab)
                } catch (e: IOException) {
                    et.error = e.message
                }
            }
        }
        dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg.show()
    }

    private fun mediaScan(paths: List<String>) {
        if (paths.isEmpty()) return
        try { MediaScannerConnection.scanFile(applicationContext, paths.toTypedArray(), null, null) } catch (_: Throwable) {}
    }

    private fun simpleList(items: List<Triple<Int, String, () -> Unit>>, lv: ListView) {
        lv.divider = ColorDrawable(BORDER)
        lv.dividerHeight = 1
        lv.adapter = object : BaseAdapter() {
            override fun getCount() = items.size
            override fun getItem(position: Int) = items[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val (ic, text, _) = items[position]
                val color = when (ic) {
                    R.drawable.ic_up -> SUB
                    R.drawable.ic_new_folder -> OK
                    R.drawable.ic_hidden -> 0xFFB07CF0.toInt()
                    else -> ACCENT
                }
                return LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), dp(12), dp(4), dp(12))
                    addView(icon(ic, color, 20), LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(12) })
                    addView(tv(text, 14f, TXT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE })
                }
            }
        }
        lv.setOnItemClickListener { _, _, pos, _ -> items[pos].third() }
    }

    /** Seletor de pasta de destino (memória interna ou cartão SD), com "criar pasta nova". */
    private fun pickDestination(title: String, chooseOnly: Boolean = false, start: File? = null, onPick: (File, Boolean) -> Unit) {
        val vols = storageRoots()
        val sd = vols.firstOrNull { it.first.startsWith("Cartão") }
        var volRoot = (sd ?: vols.first()).second
        var cur = volRoot
        if (start != null) vols.firstOrNull { start.absolutePath.startsWith(it.second.absolutePath) }?.let { volRoot = it.second; cur = start }

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), 0) }
        val volRow = LinearLayout(this)
        val volChips = ArrayList<Pair<TextView, File>>()
        val pathTv = mono("", 11.5f, TXT, true).apply { setPadding(dp(2), dp(10), 0, dp(6)) }
        val lv = ListView(this)
        lateinit var refresh: () -> Unit
        for ((lbl, dir) in vols) {
            val isSd = lbl.startsWith("Cartão")
            val c = chip(if (isSd) "Cartão de memória" else "Memória interna", if (isSd) R.drawable.ic_sd else R.drawable.ic_phone, false) {
                volRoot = dir; cur = dir; refresh()
            }
            volChips.add(c to dir)
            volRow.addView(c)
        }
        box.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(volRow) })
        if (sd == null) box.addView(tv("Nenhum cartão de memória detectado. Insira o cartão e analise novamente.", 12f, WARN).apply { setPadding(0, dp(8), 0, 0) })
        box.addView(pathTv)
        box.addView(hairline())
        box.addView(lv, LinearLayout.LayoutParams(MATCH, dp(320)))

        refresh = {
            volChips.forEach { (c, d) -> styleChip(c, d == volRoot) }
            pathTv.text = prettyPath(cur.absolutePath)
            val items = ArrayList<Triple<Int, String, () -> Unit>>()
            if (cur != volRoot) items.add(Triple(R.drawable.ic_up, "Pasta acima", { cur.parentFile?.let { cur = it }; refresh() }))
            items.add(Triple(R.drawable.ic_new_folder, "Criar pasta aqui", {
                newFolderDialog(cur) { created -> cur = created; refresh() }
            }))
            val subs = cur.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name.lowercase() } ?: emptyList()
            for (d in subs) items.add(Triple(if (d.name.startsWith(".")) R.drawable.ic_hidden else R.drawable.ic_folder, d.name, { cur = d; refresh() }))
            simpleList(items, lv)
        }
        refresh()

        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(box)
            .apply {
                if (chooseOnly) setPositiveButton("Escolher esta pasta") { _, _ -> onPick(cur, true) }
                else {
                    setPositiveButton("Mover aqui") { _, _ -> onPick(cur, true) }
                    setNeutralButton("Copiar aqui") { _, _ -> onPick(cur, false) }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun newFolderDialog(parent: File, onCreated: (File) -> Unit) {
        val et = nameInput("Nova pasta", false)
        val dlg = AlertDialog.Builder(this)
            .setTitle("Nova pasta")
            .setView(padded(et))
            .setPositiveButton("Criar", null)
            .setNegativeButton("Cancelar", null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = et.text.toString().trim()
                val err = FileOps.validName(name)
                val d = File(parent, name)
                when {
                    err != null -> et.error = err
                    d.exists() -> et.error = "Já existe"
                    !d.mkdirs() -> et.error = "Não foi possível criar aqui"
                    else -> { dlg.dismiss(); onCreated(d) }
                }
            }
        }
        dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg.show()
    }

    /** Renomeia e move vários arquivos de uma vez: PREFIXO_001_DATA.ext, opcionalmente numa pasta nova. */
    private fun organizeDialog() {
        val all = effectiveSelection().map { File(it) }
        val files = all.filter { it.isFile }
        if (files.isEmpty()) { toast("Selecione arquivos (pastas não entram na organização)"); return }
        var baseDir: File = files.first().parentFile ?: return
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(4)) }
        box.addView(label("Nome (prefixo)"))
        val et = nameInput("", false).apply { hint = "Ex.: Viagem_Praia" }
        box.addView(et)
        val mkDir = CheckBox(this).apply { text = "Criar uma pasta com esse nome"; isChecked = true; setTextColor(TXT); buttonTintList = ColorStateList.valueOf(ACCENT) }
        val withDate = CheckBox(this).apply { text = "Incluir a data no nome"; isChecked = true; setTextColor(TXT); buttonTintList = ColorStateList.valueOf(ACCENT) }
        box.addView(mkDir, lpTop(6))
        box.addView(withDate)
        box.addView(label("Destino"), lpTop(10))
        val destRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val destTv = mono("", 11f, TXT).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.START }
        destRow.addView(destTv, LinearLayout.LayoutParams(0, WRAP, 1f))
        box.addView(destRow, lpTop(4))
        box.addView(label("Prévia"), lpTop(12))
        val preview = mono("", 11f, 0xFFC9D4E3.toInt())
        box.addView(preview, lpTop(4))
        box.addView(tv("Numeração pela data de cada arquivo (mais antigo = 001). Entre memória interna e cartão, os arquivos são copiados, conferidos e só então removidos da origem." +
            (if (all.size > files.size) "\n${all.size - files.size} pasta(s) selecionada(s) serão ignoradas." else ""), 11.5f, DIM), lpTop(10))

        fun dest(): File {
            val pre = FileOps.cleanPrefix(et.text.toString())
            return if (mkDir.isChecked && pre.isNotEmpty()) File(baseDir, pre) else baseDir
        }
        fun plan() = FileOps.planNames(files.map { it.name to it.lastModified() }, et.text.toString().ifBlank { "Arquivo" }, withDate.isChecked)
        fun refresh() {
            destTv.text = prettyPath(dest().absolutePath)
            val p = plan()
            preview.text = p.take(3).joinToString("\n") { (i, n) -> "${files[i].name}\n  → $n" } + if (p.size > 3) "\n… +${p.size - 3}" else ""
        }
        destRow.addView(smallAction("Alterar", R.drawable.ic_folder) {
            pickDestination("Pasta de destino", chooseOnly = true, start = baseDir) { d, _ -> baseDir = d; refresh() }
        })
        et.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) = refresh()
        })
        mkDir.setOnCheckedChangeListener { _, _ -> refresh() }
        withDate.setOnCheckedChangeListener { _, _ -> refresh() }
        refresh()
        val dlg = AlertDialog.Builder(this).setTitle("Organizar ${files.size} arquivo(s)")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Organizar", null)
            .setNegativeButton("Cancelar", null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pre = FileOps.cleanPrefix(et.text.toString())
                val err = if (pre.isEmpty()) "Digite um nome" else FileOps.validName(pre)
                if (err != null) { et.error = err; return@setOnClickListener }
                dlg.dismiss()
                val p = plan()
                runTransfer(p.map { files[it.first].absolutePath }, dest(), true, p.map { it.second })
            }
        }
        dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg.show()
    }

    private fun moveSelected() {
        val paths = effectiveSelection()
        if (paths.isEmpty()) return
        pickDestination("Mover ou copiar ${paths.size} item(ns)") { dest, move -> runTransfer(paths, dest, move) }
    }

    private fun runTransfer(paths: List<String>, dest: File, move: Boolean, names: List<String>? = null) {
        collapse()
        currentAdapter?.notifyDataSetChanged()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(16), dp(20), dp(8)) }
        val label = mono("Preparando…", 11.5f, TXT)
        val bar = segBar(listOf(0f to ACCENT), 6)
        box.addView(label)
        box.addView(bar, lpTop(12))
        val dlg = AlertDialog.Builder(this).setTitle(if (move) "Movendo" else "Copiando").setView(box).setCancelable(false).show()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        thread {
            var ok = 0
            var bytes = 0L
            val errors = ArrayList<String>()
            val moved = ArrayList<Pair<String, String>>()
            val toScan = ArrayList<String>()
            var last = 0L
            paths.forEachIndexed { i, p ->
                val src = File(p)
                val oldMedia = if (move) FileOps.listForMediaScan(src) else emptyList()
                try {
                    val t = FileOps.transfer(src, dest, move, names?.getOrNull(i) ?: src.name) { done, total ->
                        val now = System.currentTimeMillis()
                        if (now - last > 150) {
                            last = now
                            ui.post {
                                label.text = "[${i + 1}/${paths.size}] ${src.name}\n${fmt(done)} / ${fmt(total)}"
                                bar.segments = listOf(done.toFloat() / total.coerceAtLeast(1) to ACCENT)
                            }
                        }
                    }
                    ok++
                    bytes += FileOps.sizeOf(t)
                    moved.add(p to t.absolutePath)
                    toScan.addAll(oldMedia)
                    toScan.addAll(FileOps.listForMediaScan(t))
                } catch (e: Exception) {
                    errors.add("${src.name}: ${e.message}")
                }
            }
            mediaScan(toScan)
            ui.post {
                AppState.scan?.let { s ->
                    for ((old, new) in moved) {
                        if (move) s.removePath(old)
                        s.addPath(new)
                    }
                }
                if (move) moved.forEach { AppState.selected.remove(it.first) }
                persist()
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                dlg.dismiss()
                var msg = "${if (move) "Movidos" else "Copiados"}: $ok (${fmt(bytes)})\nDestino: ${prettyPath(dest.absolutePath)}"
                if (errors.isNotEmpty()) msg += "\n\nFalharam ${errors.size}:\n" + errors.take(5).joinToString("\n") { "· $it" }
                AlertDialog.Builder(this).setTitle(if (errors.isEmpty()) "Concluído" else "Concluído com avisos")
                    .setMessage(msg).setPositiveButton("OK", null).show()
                showTab(currentTab)
            }
        }
    }

    // ================= Helpers de UI =================

    private fun ripple(): Drawable? {
        val tv = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        return getDrawable(tv.resourceId)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun tinted(res: Int, color: Int, sizeDp: Int): Drawable =
        getDrawable(res)!!.mutate().apply { setTint(color); setBounds(0, 0, dp(sizeDp), dp(sizeDp)) }

    private fun icon(res: Int, color: Int, sizeDp: Int = 20) = ImageView(this).apply {
        setImageDrawable(getDrawable(res)!!.mutate().apply { setTint(color) })
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    /** Ícone dentro de um quadrado arredondado com fundo translúcido da mesma cor. */
    private fun iconBox(res: Int, color: Int, boxDp: Int, iconDp: Int): View = FrameLayout(this).apply {
        background = rounded(withAlpha(color, 0x24), (boxDp * 0.28f).toInt())
        addView(icon(res, color, iconDp), FrameLayout.LayoutParams(dp(iconDp), dp(iconDp), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(dp(boxDp), dp(boxDp))
    }

    private fun iconButton(res: Int, desc: String, onClick: () -> Unit) = FrameLayout(this).apply {
        contentDescription = desc
        background = ripple()
        addView(icon(res, SUB, 22), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        setOnClickListener { onClick() }
    }

    private fun tv(text: String, sp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        if (bold) typeface = MEDIUM
    }

    private fun mono(text: String, sp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        typeface = if (bold) Typeface.create(MONO, Typeface.BOLD) else MONO
    }

    private fun label(text: String) = tv(text.uppercase(), 10f, SUB, true).apply { letterSpacing = 0.12f }

    private fun kv(k: String, v: String, color: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(label(k))
        addView(mono(v, 13.5f, color, true))
    }

    private fun infoBar(main: String, sub: String, tools: View? = null) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(4), dp(16), dp(10))
        addView(mono(main, 11.5f, TXT, true))
        addView(tv(sub, 11.5f, SUB), lpTop(2))
        if (tools != null) addView(tools, lpTop(8))
    }

    private fun smallAction(text: String, iconRes: Int, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        typeface = MEDIUM
        setTextColor(ACCENT)
        gravity = Gravity.CENTER_VERTICAL
        background = rounded(withAlpha(ACCENT, 0x14), 8, withAlpha(ACCENT, 0x55))
        setPadding(dp(10), dp(6), dp(12), dp(6))
        setCompoundDrawablesRelative(tinted(iconRes, ACCENT, 16), null, null, null)
        compoundDrawablePadding = dp(6)
        layoutParams = LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(8) }
        setOnClickListener { onClick() }
    }

    /** Botões "Selecionar tudo" e "Inverter" para os itens da lista atual. */
    private fun selectionTools(viewToggle: Boolean = false, items: () -> List<Pair<String, Long>>): View {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        if (viewToggle) row.addView(smallAction(if (gridMode) "Lista" else "Grade", if (gridMode) R.drawable.ic_list else R.drawable.ic_grid) {
            gridMode = !gridMode; showTab(currentTab)
        })
        val n = items().size
        row.addView(smallAction("Selecionar tudo ($n)", R.drawable.ic_select_all) {
            val its = items()
            if (its.all { it.first in AppState.selected }) its.forEach { AppState.selected.remove(it.first) }
            else its.forEach { AppState.selected[it.first] = it.second }
            updateSelBar(); currentAdapter?.notifyDataSetChanged()
        })
        row.addView(smallAction("Inverter", R.drawable.ic_swap) {
            for ((k, v) in items()) if (AppState.selected.remove(k) == null) AppState.selected[k] = v
            updateSelBar(); currentAdapter?.notifyDataSetChanged()
        })
        return HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    }

    private fun hairline() = View(this).apply {
        setBackgroundColor(BORDER)
        layoutParams = LinearLayout.LayoutParams(MATCH, 1)
    }

    private fun segBar(segments: List<Pair<Float, Int>>, heightDp: Int) = SegmentBar(this).apply {
        this.segments = segments
        layoutParams = LinearLayout.LayoutParams(MATCH, dp(heightDp))
    }

    private fun rounded(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(maxOf(1, dp(1)), stroke)
    }

    private fun setBtnIcon(t: TextView, res: Int, color: Int) {
        if (res == 0) return
        t.setCompoundDrawablesRelative(tinted(res, color, 18), null, null, null)
        t.compoundDrawablePadding = if (t.text.isNullOrEmpty()) 0 else dp(8)
    }

    private fun chip(text: String, iconRes: Int, active: Boolean, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        typeface = MEDIUM
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(7), dp(14), dp(7))
        layoutParams = LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(8) }
        tag = iconRes
        setOnClickListener { onClick() }
        styleChip(this, active)
    }

    private fun styleChip(t: TextView, active: Boolean) {
        val color = if (active) ACCENT else SUB
        t.background = rounded(if (active) withAlpha(ACCENT, 0x24) else SURFACE, 16, if (active) withAlpha(ACCENT, 0x99) else BORDER)
        t.setTextColor(if (active) TXT else SUB)
        (t.tag as? Int)?.takeIf { it != 0 }?.let { res ->
            t.setCompoundDrawablesRelative(tinted(res, color, 16), null, null, null)
            t.compoundDrawablePadding = dp(6)
        }
    }

    private fun button(text: String, iconRes: Int = 0, style: Btn = Btn.SECONDARY, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        typeface = MEDIUM
        val (bg, fg, stroke) = when (style) {
            Btn.PRIMARY -> Triple(ACCENT, 0xFFFFFFFF.toInt(), null)
            Btn.DANGER -> Triple(DANGER, 0xFFFFFFFF.toInt(), null)
            Btn.SECONDARY -> Triple(SURFACE2, TXT, BORDER)
            Btn.GHOST -> Triple(0, ACCENT, null)
        }
        setTextColor(fg)
        background = rounded(bg, 10, stroke)
        setPadding(dp(14), dp(10), dp(16), dp(10))
        layoutParams = LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(8) }
        setBtnIcon(this, iconRes, fg)
        setOnClickListener { onClick() }
    }

    private fun vcol(pad: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pad, if (pad == 0) 0 else dp(12), pad, pad)
    }

    private fun card(fill: (LinearLayout) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(SURFACE, 12, BORDER)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) }
        fill(this)
    }

    private fun lpBar(h: Int, top: Int) = LinearLayout.LayoutParams(MATCH, dp(h)).apply { topMargin = dp(top) }

    private fun lpTop(top: Int) = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(top) }

    /** Botão de largura total dentro de um card. */
    private fun lpFull(top: Int) = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(top) }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
