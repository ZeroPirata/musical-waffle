package com.limpa.a54

import android.app.Activity
import android.app.AlertDialog
import android.app.usage.StorageStatsManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.media.MediaScannerConnection
import android.media.ThumbnailUtils
import android.os.ParcelFileDescriptor
import android.util.Size
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.SeekBar
import android.widget.VideoView
import java.io.IOException
import java.util.zip.ZipFile
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import kotlin.concurrent.thread

val BG = 0xFF0B0B10.toInt()
val CARD = 0xFF17171F.toInt()
val CARD2 = 0xFF241820.toInt()
val ACCENT = 0xFFE0162B.toInt()
val TXT = 0xFFF2F2F5.toInt()
val SUB = 0xFF9A9AAE.toInt()
val TRACK = 0xFF2A2A36.toInt()

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

/** Estado que sobrevive a recriações da tela. */
object AppState {
    var scan: ScanResult? = null
    var scanning = false
    var scanStatus = "Começando…"
    var apps: List<AppInfo>? = null
    var appsLoading = false
    val selected = LinkedHashMap<String, Long>()
}

class Row(
    val title: String,
    val subtitle: String = "",
    val size: Long = -1,
    val key: String? = null,
    val emoji: String = "",
    val icon: (() -> Drawable?)? = null,
    val fraction: Float = -1f,
    val barColor: Int = ACCENT,
    val header: Boolean = false,
    val onClick: (() -> Unit)? = null,
    val onLong: (() -> Unit)? = null,
    /** Caminho que abre o visualizador ao tocar (ou segurar, se longExpands). */
    val expand: String? = null,
    val expandDir: Boolean = false,
    val longExpands: Boolean = false,
)

class MainActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var content: FrameLayout
    private lateinit var headerText: TextView
    private lateinit var headerBar: ProgressBar
    private lateinit var selBar: LinearLayout
    private lateinit var selText: TextView
    private val tabButtons = ArrayList<TextView>()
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

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(10))
        }
        header.addView(tv("LimpaA54 🤘", 22f, TXT, true))
        headerText = tv("", 13f, SUB)
        header.addView(headerText)
        headerBar = bar(0f, ACCENT)
        header.addView(headerBar, LinearLayout.LayoutParams(MATCH, dp(8)).apply { topMargin = dp(6) })
        root.addView(header)

        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val tabs = LinearLayout(this).apply { setPadding(dp(12), 0, dp(12), dp(8)) }
        listOf("📊 Resumo", "📄 Arquivos", "📁 Pastas", "📱 Apps", "👻 Lixo e escondidos").forEachIndexed { i, t ->
            val c = chip(t, false) { showTab(i) }
            tabButtons.add(c)
            tabs.addView(c)
        }
        hs.addView(tabs)
        root.addView(hs)

        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))

        selBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(CARD2)
            setPadding(dp(14), dp(8), dp(10), dp(8))
            visibility = View.GONE
        }
        selText = tv("", 14f, TXT, true)
        selBar.addView(selText)
        val selBtns = LinearLayout(this).apply { gravity = Gravity.END; setPadding(0, dp(6), 0, 0) }
        selBtns.addView(button("Desmarcar", false) {
            AppState.selected.clear(); updateSelBar(); currentAdapter?.notifyDataSetChanged()
        })
        selBtns.addView(button("📦 Mover/copiar", false) { moveSelected() })
        selBtns.addView(button("🗑 Apagar", true) { confirmDelete() })
        selBar.addView(selBtns, LinearLayout.LayoutParams(MATCH, WRAP))
        root.addView(selBar)

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        val perms = Environment.isExternalStorageManager() to AppScanner.hasUsageAccess(this)
        var rebuild = perms != lastPerms
        lastPerms = perms
        if (reloadAppsOnResume) {
            reloadAppsOnResume = false
            AppState.apps = null
            if (currentTab == 3 || currentTab == 0) rebuild = true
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
            currentTab == 2 && node != null -> { folderNode = node.parent; showTab(2) }
            currentTab != 0 -> showTab(0)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    // ================= Navegação =================

    private fun showTab(i: Int) {
        currentTab = i
        tabButtons.forEachIndexed { idx, b -> styleChip(b, idx == i) }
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

    private fun updateHeader() {
        try {
            val ssm = getSystemService(StorageStatsManager::class.java)
            val total = ssm.getTotalBytes(StorageManager.UUID_DEFAULT)
            val free = ssm.getFreeBytes(StorageManager.UUID_DEFAULT)
            val used = total - free
            headerText.text = "Usado ${fmt(used)} de ${fmt(total)} • Livre: ${fmt(free)}"
            headerBar.progress = (used * 1000 / total.coerceAtLeast(1)).toInt()
        } catch (e: Exception) {
            headerText.text = "Não consegui ler o armazenamento"
        }
    }

    private fun freeBytes(): Long = try {
        getSystemService(StorageStatsManager::class.java).getFreeBytes(StorageManager.UUID_DEFAULT)
    } catch (e: Exception) { 0L }

    private fun usedBytes(): Long = try {
        val ssm = getSystemService(StorageStatsManager::class.java)
        ssm.getTotalBytes(StorageManager.UUID_DEFAULT) - ssm.getFreeBytes(StorageManager.UUID_DEFAULT)
    } catch (e: Exception) { 0L }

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
        toast("Procure \"LimpaA54\" na lista e ative")
    }

    private fun safeStart(i: Intent) {
        try { startActivity(i) } catch (e: Exception) { toast("Não consegui abrir essa tela 😕") }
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
        if (!Environment.isExternalStorageManager()) { requestAllFiles(); return }
        AppState.scanning = true
        AppState.scanStatus = "Começando…"
        AppState.selected.clear()
        folderNode = null
        showTab(0)
        val roots = storageRoots()
        thread {
            val res = try {
                ScanResult.scan(roots) { msg ->
                    ui.post { AppState.scanStatus = msg; statusView?.text = msg }
                }
            } catch (e: Throwable) {
                null
            }
            ui.post {
                AppState.scan = res
                AppState.scanning = false
                if (res == null) toast("Deu erro no escaneamento, tente de novo")
                showTab(currentTab)
            }
        }
        loadApps(force = true)
    }

    private fun loadApps(force: Boolean = false) {
        if (AppState.appsLoading || !AppScanner.hasUsageAccess(this)) return
        if (!force && AppState.apps != null) return
        AppState.appsLoading = true
        thread {
            val l = try { AppScanner.load(applicationContext) } catch (e: Throwable) { emptyList() }
            ui.post {
                AppState.apps = l
                AppState.appsLoading = false
                if (currentTab == 3 || (currentTab == 0 && !AppState.scanning)) showTab(currentTab)
            }
        }
    }

    // ================= Aba: Resumo =================

    private fun showSummary() {
        val col = vcol(dp(16))
        val sv = ScrollView(this)
        sv.addView(col)
        content.addView(sv)
        val scan = AppState.scan

        if (!Environment.isExternalStorageManager()) {
            col.addView(card {
                it.addView(tv("Passo 1: permitir acesso a todos os arquivos", 16f, TXT, true))
                it.addView(tv("Sem isso o Android não deixa nenhum app enxergar seus arquivos (nem os escondidos). Na tela que abrir, ative \"Permitir gerenciar todos os arquivos\" e volte pra cá.", 13f, SUB))
                it.addView(button("Conceder acesso aos arquivos", true) { requestAllFiles() }, lpTop(10))
            })
        }
        if (!AppScanner.hasUsageAccess(this)) {
            col.addView(card {
                it.addView(tv("Passo 2: ver quanto cada app ocupa", 16f, TXT, true))
                it.addView(tv("Permita o \"Acesso aos dados de uso\" pra mostrar o tamanho de cada app, os dados e o cache escondido deles.\n\nSe aparecer \"configuração restrita\": vá em Configurações → Aplicativos → LimpaA54 → ⋮ (três pontinhos) → \"Permitir configurações restritas\" e tente de novo.", 13f, SUB))
                it.addView(button("Conceder acesso de uso", true) { requestUsage() }, lpTop(10))
            })
        }

        if (AppState.scanning) {
            col.addView(card {
                it.addView(tv("🔍 Escaneando o celular inteiro…", 16f, TXT, true))
                val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    isIndeterminate = true
                    indeterminateTintList = ColorStateList.valueOf(ACCENT)
                }
                it.addView(pb, lpTop(8))
                statusView = tv(AppState.scanStatus, 13f, SUB)
                it.addView(statusView)
                it.addView(tv("Pode levar 1–3 minutos se tiver muita coisa. Não feche o app.", 12f, SUB), lpTop(6))
            })
        } else if (Environment.isExternalStorageManager()) {
            col.addView(button(if (scan == null) "🔍 Escanear o celular inteiro" else "🔄 Escanear de novo", true) { startScan() },
                LinearLayout.LayoutParams(MATCH, dp(54)).apply { bottomMargin = dp(12) })
        }

        // Card do show
        val free = freeBytes()
        col.addView(card {
            it.addView(tv("🎤 Pro show", 16f, TXT, true))
            val min4k = free / (360L * 1024 * 1024)
            val minFhd = free / (130L * 1024 * 1024)
            val photos = free / (4L * 1024 * 1024)
            it.addView(tv("Livre agora: ${fmt(free)}\n≈ $min4k min de vídeo em 4K (30fps)\n≈ $minFhd min em Full HD (30fps)\n≈ ${fmtN(photos.toInt())} fotos", 14f, TXT), lpTop(6))
            it.addView(tv("Estimativas aproximadas. Dica: na Câmera → ⚙️ ative \"Vídeos de alta eficiência\" (HEVC): os vídeos ficam quase com metade do tamanho.", 12f, SUB), lpTop(6))
        })

        if (scan != null) {
            val live = scan.live()
            val byCat = HashMap<Cat, Long>()
            var hidden = 0L
            for (f in live) {
                byCat[f.cat] = (byCat[f.cat] ?: 0L) + f.size
                if (f.insideHidden()) hidden += f.size
            }
            val used = usedBytes().coerceAtLeast(1)
            val apps = AppState.apps
            val appsTotal = apps?.sumOf { it.total } ?: 0L
            val internalFiles = scan.roots.firstOrNull()?.size ?: 0L

            col.addView(card { c ->
                c.addView(tv("O que está ocupando espaço", 16f, TXT, true))
                c.addView(tv("Toque numa linha pra ver os itens e apagar.", 12f, SUB))
                val rows = ArrayList<Triple<Row, Long, Int>>()
                if (apps != null) {
                    rows.add(Triple(Row("Apps (instalação + dados + cache)", emoji = "📱", onClick = { showTab(3) }), appsTotal, 0xFF5C6BC0.toInt()))
                } else if (AppScanner.hasUsageAccess(this)) {
                    rows.add(Triple(Row("Apps (calculando…)", emoji = "📱", onClick = { showTab(3) }), 0L, 0xFF5C6BC0.toInt()))
                } else {
                    rows.add(Triple(Row("Apps (precisa do Passo 2)", emoji = "📱", onClick = { requestUsage() }), 0L, 0xFF5C6BC0.toInt()))
                }
                for (cat in Cat.values()) {
                    rows.add(Triple(Row(cat.label, emoji = cat.emoji, onClick = { fileFilter = cat; showTab(1) }), byCat[cat] ?: 0L, cat.color))
                }
                rows.add(Triple(Row("…desses, escondidos", emoji = "👻", onClick = { showTab(4) }), hidden, 0xFF78909C.toInt()))
                if (apps != null) {
                    val sys = (used - appsTotal - internalFiles).coerceAtLeast(0)
                    rows.add(Triple(Row("Sistema Android e outros (não dá pra apagar)", emoji = "⚙️"), sys, 0xFF546E7A.toInt()))
                }
                for ((r, size, color) in rows.sortedByDescending { it.second }) {
                    c.addView(statRow(r.emoji, r.title, size, size.toFloat() / used, color, r.onClick))
                }
                c.addView(tv("${fmtN(live.size)} arquivos encontrados.", 12f, SUB), lpTop(8))
            })

            val junk = scan.junkGroups()
            val junkTotal = junk.sumOf { it.total }
            if (junkTotal > 0) {
                col.addView(card {
                    it.addView(tv("👻 Lixo e escondidos: ${fmt(junkTotal)}", 16f, TXT, true))
                    it.addView(tv(junk.filter { g -> g.total > 0 }.sortedByDescending { g -> g.total }.take(5)
                        .joinToString("\n") { g -> "${g.emoji} ${g.title}: ${fmt(g.total)}" }, 13f, SUB), lpTop(4))
                    it.addView(button("Ver e limpar", true) { showTab(4) }, lpTop(10))
                })
            }
        }

        col.addView(card {
            it.addView(tv("💡 Outros lugares que pesam muito", 16f, TXT, true))
            it.addView(tv(
                "• Lixeira da Galeria: Galeria → ☰ → Lixeira → Esvaziar (fica 30 dias guardado!)\n" +
                    "• WhatsApp: Configurações → Armazenamento e dados → Gerenciar armazenamento\n" +
                    "• Google Fotos: Perfil → \"Liberar espaço\" (apaga o que já tem backup)\n" +
                    "• Spotify / YouTube / Netflix: downloads offline\n" +
                    "• Cache de apps (Instagram, TikTok, Chrome): aba Apps → toque no app → Limpar cache\n" +
                    "• Jogos que você não joga mais: aba Apps → Desinstalar",
                13f, SUB), lpTop(6))
            it.addView(button("Abrir armazenamento do Samsung", false) {
                safeStart(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
            }, lpTop(10))
        })
    }

    private fun statRow(emoji: String, label: String, size: Long, fraction: Float, color: Int, onClick: (() -> Unit)?): View {
        val v = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(4))
            if (onClick != null) {
                setOnClickListener { onClick() }
                background = ripple()
            }
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(tv("$emoji  $label", 14f, TXT), LinearLayout.LayoutParams(0, WRAP, 1f))
        top.addView(tv(fmt(size), 14f, TXT, true))
        v.addView(top)
        v.addView(bar(fraction, color), LinearLayout.LayoutParams(MATCH, dp(6)).apply { topMargin = dp(4) })
        return v
    }

    // ================= Aba: Arquivos =================

    private fun needScan(): Boolean {
        if (AppState.scan != null && !AppState.scanning) return true
        val col = vcol(dp(24)).apply { gravity = Gravity.CENTER }
        if (AppState.scanning) {
            col.addView(tv("Escaneando… aguarde 🔍", 16f, TXT, true).apply { gravity = Gravity.CENTER })
            statusView = tv(AppState.scanStatus, 13f, SUB).apply { gravity = Gravity.CENTER }
            col.addView(statusView)
        } else {
            col.addView(tv("Primeiro escaneie o celular", 16f, TXT, true).apply { gravity = Gravity.CENTER })
            col.addView(button("🔍 Escanear agora", true) { startScan() }, lpTop(12))
        }
        content.addView(col)
        return false
    }

    private fun showFiles() {
        if (!needScan()) return
        val scan = AppState.scan!!
        val col = vcol(0)
        content.addView(col)
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val chips = LinearLayout(this).apply { setPadding(dp(12), 0, dp(12), dp(4)) }
        chips.addView(chip("Todos", fileFilter == null) { fileFilter = null; showTab(1) })
        for (c in Cat.values()) chips.addView(chip("${c.emoji} ${c.label}", fileFilter == c) { fileFilter = c; showTab(1) })
        hs.addView(chips)
        col.addView(hs)

        val all = scan.live().let { l -> fileFilter?.let { f -> l.filter { it.cat == f } } ?: l }
        val total = all.sumOf { it.size }
        val top = all.sortedByDescending { it.size }.take(500)
        col.addView(info("${fmtN(all.size)} arquivos • ${fmt(total)}" +
            (if (all.size > 500) " — mostrando os 500 maiores" else "") +
            "\nToque pra ver o conteúdo • caixinha (ou segurar) pra marcar"))
        val max = (top.firstOrNull()?.size ?: 1L).coerceAtLeast(1)
        col.addView(list(top.map { fileRow(it, max) }), LinearLayout.LayoutParams(MATCH, 0, 1f))
    }

    private fun fileRow(f: FileEntry, max: Long) = Row(
        title = f.name,
        subtitle = "${prettyPath(f.parent.path)} • ${date(f.modified)}" + (if (f.insideHidden()) " • 👻 escondido" else ""),
        size = f.size, key = f.path, emoji = f.cat.emoji,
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

        val rows = ArrayList<Row>()
        if (node == null) {
            col.addView(info("Escolha onde olhar. Toque numa pasta pra entrar, segure pra renomear/mover. Toque num arquivo pra ver o conteúdo."))
            val max = (scan.roots.maxOfOrNull { it.size } ?: 1L).coerceAtLeast(1)
            for (r in scan.roots) {
                rows.add(Row(r.name, "${fmtN(r.count)} arquivos", r.size, emoji = "💾",
                    fraction = r.size.toFloat() / max, onClick = { folderNode = r; showTab(2) }))
            }
        } else {
            val bar = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), 0, dp(12), dp(6))
            }
            bar.addView(button("⬆ Voltar", false) { folderNode = node.parent; showTab(2) })
            bar.addView(tv("  ${prettyPath(node.path)}\n  ${fmt(node.size)} • ${fmtN(node.count)} arquivos", 12f, SUB).apply {
                maxLines = 3; ellipsize = TextUtils.TruncateAt.START
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
            col.addView(bar)
            val max = node.size.coerceAtLeast(1)
            if (node.locked) {
                rows.add(Row("🔒 Pasta bloqueada pelo Android",
                    "O Android não deixa nenhum app ver dentro desta pasta (dados de apps/jogos). O tamanho dela aparece na aba Apps.",
                    header = true, onClick = { showTab(3) }))
            }
            for (d in node.dirs.filter { !it.deleted }) {
                val emoji = when {
                    d.locked -> "🔒"
                    d.hidden -> "👻"
                    else -> "📁"
                }
                val sub = if (d.locked) "Bloqueada pelo Android — veja na aba Apps" else
                    "${fmtN(d.count)} arquivos" + (if (d.hidden) " • escondida" else "")
                rows.add(Row(d.name, sub, d.size, key = if (d.locked) null else d.path, emoji = emoji,
                    fraction = d.size.toFloat() / max, onClick = { folderNode = d; showTab(2) },
                    expand = d.path, expandDir = true, longExpands = true))
            }
            for (f in node.files.filter { !it.deleted }) {
                rows.add(Row(f.name, date(f.modified) + (if (f.hidden) " • 👻 escondido" else ""), f.size, key = f.path,
                    emoji = f.cat.emoji, fraction = f.size.toFloat() / max, barColor = f.cat.color,
                    expand = f.path))
            }
            rows.sortByDescending { it.size }
            if (rows.isEmpty()) rows.add(Row("Pasta vazia", emoji = "📭"))
        }
        col.addView(list(rows), LinearLayout.LayoutParams(MATCH, 0, 1f))
    }

    // ================= Aba: Apps =================

    private fun showApps() {
        if (!AppScanner.hasUsageAccess(this)) {
            val col = vcol(dp(24))
            col.addView(tv("Ver o tamanho de cada app", 16f, TXT, true))
            col.addView(tv("Pra mostrar quanto cada app ocupa (incluindo dados e cache que ficam escondidos em Android/data), permita o \"Acesso aos dados de uso\".\n\nSe aparecer \"configuração restrita\": Configurações → Aplicativos → LimpaA54 → ⋮ → \"Permitir configurações restritas\".", 13f, SUB), lpTop(6))
            col.addView(button("Conceder acesso de uso", true) { requestUsage() }, lpTop(12))
            content.addView(ScrollView(this).apply { addView(col) })
            return
        }
        val apps = AppState.apps
        if (apps == null) {
            val col = vcol(dp(24)).apply { gravity = Gravity.CENTER }
            col.addView(tv("Calculando o tamanho dos apps… ⏳", 16f, TXT, true).apply { gravity = Gravity.CENTER })
            content.addView(col)
            loadApps()
            return
        }
        val col = vcol(0)
        content.addView(col)
        val ctr = LinearLayout(this).apply { setPadding(dp(12), 0, dp(12), dp(4)) }
        ctr.addView(chip(if (showSystemApps) "✅ Apps do sistema" else "⬜ Apps do sistema", showSystemApps) {
            showSystemApps = !showSystemApps; showTab(3)
        })
        ctr.addView(chip(if (appSortByUse) "Ordem: menos usados" else "Ordem: maiores", true) {
            appSortByUse = !appSortByUse; showTab(3)
        })
        col.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(ctr) })

        val shown = apps.filter { showSystemApps || !it.system }.let { l ->
            if (appSortByUse) l.sortedWith(compareBy<AppInfo> { it.lastUsed }.thenByDescending { it.total }) else l
        }
        val cacheTotal = shown.sumOf { it.cacheBytes }
        col.addView(info("${shown.size} apps • ${fmt(shown.sumOf { it.total })} (cache: ${fmt(cacheTotal)})\nToque num app pra limpar cache/dados ou desinstalar."))
        val max = (shown.maxOfOrNull { it.total } ?: 1L).coerceAtLeast(1)
        val now = System.currentTimeMillis()
        val rows = shown.map { a ->
            val used = if (a.lastUsed <= 0) "sem uso registrado" else {
                val days = (now - a.lastUsed) / 86_400_000L
                if (days <= 0) "usado hoje" else "usado há $days dias"
            }
            Row(a.label + (if (a.system) " (sistema)" else ""),
                "App ${fmt(a.appBytes)} • Dados ${fmt(a.dataBytes - a.cacheBytes)} • Cache ${fmt(a.cacheBytes)}\n$used",
                a.total, icon = { appIcon(a.pkg) }, fraction = a.total.toFloat() / max, barColor = 0xFF5C6BC0.toInt(),
                onClick = { appDialog(a) })
        }
        col.addView(list(rows), LinearLayout.LayoutParams(MATCH, 0, 1f))
    }

    private fun appIcon(pkg: String): Drawable? = iconCache.getOrPut(pkg) {
        try { packageManager.getApplicationIcon(pkg) } catch (e: Exception) { null }
    }

    private fun appDialog(a: AppInfo) {
        AlertDialog.Builder(this)
            .setTitle(a.label)
            .setMessage(
                "Total: ${fmt(a.total)}\n• App: ${fmt(a.appBytes)}\n• Dados: ${fmt(a.dataBytes - a.cacheBytes)}\n• Cache: ${fmt(a.cacheBytes)}\n\n" +
                    "\"Limpar cache\" é seguro: não apaga login, conversas nem fotos.\n" +
                    "\"Limpar dados\" reseta o app (como se fosse recém-instalado).\n\n" +
                    "O Android não deixa nenhum app limpar o cache dos outros sozinho, então vou abrir a tela do app: toque em Armazenamento → Limpar cache."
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

    // ================= Aba: Lixo e escondidos =================

    private fun showJunk() {
        if (!needScan()) return
        val scan = AppState.scan!!
        val col = vcol(0)
        content.addView(col)
        val groups = scan.junkGroups().filter { it.items.isNotEmpty() }
        col.addView(info("Coisas escondidas ou esquecidas que ocupam espaço. Toque no título de um grupo pra marcar tudo dele. Toque num item pra ver o conteúdo; caixinha (ou segurar) pra marcar."))
        val rows = ArrayList<Row>()
        if (groups.none { it.total > 0 }) rows.add(Row("Nenhum lixo encontrado 🎉", emoji = "✨"))
        for (g in groups) {
            rows.add(Row("${g.title} (${g.items.size})", g.desc + "\n👉 Toque aqui pra marcar/desmarcar o grupo todo",
                g.total, emoji = g.emoji, header = true, onClick = { toggleGroup(g) }))
            for (it in g.items.take(300)) {
                rows.add(Row(it.title, it.sub, it.size, key = it.path, emoji = it.emoji,
                    expand = it.path, expandDir = it.isDir))
            }
            if (g.items.size > 300) rows.add(Row("… e mais ${g.items.size - 300} itens (entram quando você marca o grupo)", emoji = "➕"))
        }
        rows.add(Row("🔒 O que o Android esconde de TODOS os apps", "Isso nenhum app consegue apagar direto, mas dá pra limpar assim:", header = true))
        rows.add(Row("Android/data e Android/obb", "Dados de apps e jogos. O tamanho aparece em cada app na aba Apps (Dados). Toque pra ver.", emoji = "🎮", onClick = { showTab(3) }))
        rows.add(Row("Cache dos apps", "Aba Apps → toque no app → Limpar cache. Instagram, TikTok, Chrome e Spotify costumam ter GBs.", emoji = "🧊", onClick = { showTab(3) }))
        rows.add(Row("Lixeira da Galeria Samsung", "Galeria → ☰ (menu) → Lixeira → Esvaziar. Fotos e vídeos apagados ficam 30 dias ocupando espaço! Toque pra abrir a Galeria.", emoji = "🖼️", onClick = { openGallery() }))
        rows.add(Row("Lixeira do Meus Arquivos", "Meus Arquivos → ⋮ → Lixeira → Esvaziar.", emoji = "📂", onClick = { openApp("com.sec.android.app.myfiles") }))
        rows.add(Row("Sistema Android", "O próprio Android e atualizações. Não dá pra apagar.", emoji = "⚙️"))
        rows.add(Row("Armazenamento do Samsung", "Abre a tela de armazenamento das Configurações.", emoji = "🛠️", onClick = { safeStart(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)) }))
        col.addView(list(rows), LinearLayout.LayoutParams(MATCH, 0, 1f))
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
        if (i != null) safeStart(i) else toast("App não encontrado")
    }

    private fun openGallery() {
        val i = packageManager.getLaunchIntentForPackage("com.sec.android.gallery3d")
            ?: Intent(Intent.ACTION_VIEW).setType("image/*")
        safeStart(i)
    }

    // ================= Detalhes / abrir =================

    private fun openFile(path: String) {
        val uri = FileShareProvider.uriFor(path)
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, FileShareProvider.mimeOf(File(path).name))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(Intent.createChooser(i, "Abrir com"))
        } catch (e: Exception) {
            toast("Nenhum app consegue abrir esse arquivo")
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
        if (AppState.selected.isEmpty()) { selBar.visibility = View.GONE; return }
        val eff = effectiveSelection()
        val total = eff.sumOf { AppState.selected[it] ?: 0L }
        selText.text = "${eff.size} marcado(s) • ${fmt(total)}"
        selBar.visibility = View.VISIBLE
    }

    private fun confirmDelete() {
        val scan = AppState.scan ?: return
        val paths = effectiveSelection()
        if (paths.isEmpty()) return
        val total = paths.sumOf { AppState.selected[it] ?: 0L }
        val preview = paths.take(8).joinToString("\n") { "• " + prettyPath(it) } +
            (if (paths.size > 8) "\n… e mais ${paths.size - 8}" else "")
        AlertDialog.Builder(this)
            .setTitle("Apagar ${paths.size} item(ns)?")
            .setMessage("Vai liberar ~${fmt(total)}.\n\n⚠️ É PERMANENTE: não vai pra lixeira.\n\n$preview")
            .setPositiveButton("Apagar") { _, _ -> doDelete(scan, paths) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun doDelete(scan: ScanResult, paths: List<String>) {
        val before = freeBytes()
        val dlg = AlertDialog.Builder(this).setMessage("Apagando… 🗑️").setCancelable(false).show()
        val sizes = HashMap(AppState.selected)
        thread {
            val r = try { scan.deletePaths(applicationContext, paths, sizes) } catch (e: Throwable) { DeleteResult(0, paths.size, 0, paths) }
            ui.post {
                dlg.dismiss()
                AppState.selected.clear()
                val gained = (freeBytes() - before).coerceAtLeast(0)
                var msg = "Apagados: ${r.ok}\nLiberado: ~${fmt(maxOf(r.freed, gained))} 🤘"
                if (r.failed > 0) msg += "\n\nNão consegui apagar ${r.failed}:\n" + r.failedPaths.take(5).joinToString("\n") { "• " + prettyPath(it) }
                AlertDialog.Builder(this).setTitle("Pronto!").setMessage(msg).setPositiveButton("OK", null).show()
                showTab(currentTab)
            }
        }
    }

    // ================= Lista =================

    private fun list(rows: List<Row>): ListView {
        val lv = ListView(this)
        lv.divider = ColorDrawable(0xFF20202A.toInt())
        lv.dividerHeight = 1
        lv.selector = ColorDrawable(0)
        lv.isFastScrollEnabled = rows.size > 60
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
                return buildRow(r)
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
            setPadding(dp(10), dp(10), dp(14), dp(10))
            if (r.header) setBackgroundColor(CARD2)
            minimumHeight = dp(56)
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
        } else {
            h.addView(View(this), LinearLayout.LayoutParams(dp(6), 1))
        }
        val iconFn = r.icon
        if (iconFn != null) {
            val iv = ImageView(this).apply { setImageDrawable(iconFn()) }
            h.addView(iv, LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(10) })
        } else if (r.emoji.isNotEmpty()) {
            h.addView(tv(r.emoji, 22f, TXT), LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(10) })
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(tv(r.title, if (r.header) 15f else 14f, TXT, r.header).apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.MIDDLE
        })
        if (r.subtitle.isNotEmpty()) texts.addView(tv(r.subtitle, 12f, SUB).apply {
            maxLines = if (r.header) 6 else 3; ellipsize = TextUtils.TruncateAt.END
        })
        if (r.fraction >= 0) texts.addView(bar(r.fraction, r.barColor), LinearLayout.LayoutParams(MATCH, dp(4)).apply { topMargin = dp(5) })
        h.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (r.size >= 0) h.addView(tv(fmt(r.size), 14f, if (r.header) ACCENT else TXT, true).apply {
            setPadding(dp(8), 0, 0, 0)
        })

        h.background = if (r.header) ColorDrawable(CARD2) else ripple()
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

        // Linha aberta: linha + visualizador embaixo
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF12121A.toInt())
        }
        wrap.addView(h)
        wrap.addView(buildPanel(r))
        expandedView = wrap
        expandedCb = cb
        return wrap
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

    /** Rola a lista pra mostrar o visualizador aberto inteiro (ou pelo menos o topo dele). */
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
        expandedSelBtn?.text = if (key in AppState.selected) "☑️ Desmarcar" else "⬜ Marcar p/ apagar"
    }

    private fun buildPanel(r: Row): View {
        val path = r.expand!!
        val f = File(path)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(12))
        }
        val body = FrameLayout(this).apply { background = rounded(0xFF08080C.toInt(), 10); setPadding(dp(10), dp(10), dp(10), dp(10)) }
        body.addView(tv("Carregando… ⏳", 13f, SUB))
        panel.addView(body, LinearLayout.LayoutParams(MATCH, WRAP))
        panel.addView(tv("${prettyPath(path)}\n${fmt(r.size.coerceAtLeast(0))} • modificado em ${date(f.lastModified())}", 11f, SUB).apply {
            setPadding(dp(2), dp(8), dp(2), dp(4))
        })

        val acts = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        acts.addView(button("✏️ Renomear", false) { renameDialog(path) })
        acts.addView(button("📦 Mover/copiar", false) {
            pickDestination("Mover/copiar \"${f.name}\"") { dest, move -> runTransfer(listOf(path), dest, move) }
        })
        if (!r.expandDir) acts.addView(button("↗ Abrir em outro app", false) { openFile(path) })
        if (r.expandDir && currentTab != 2) acts.addView(button("📁 Abrir pasta", false) {
            AppState.scan?.dirIndex?.get(path)?.let { folderNode = it; showTab(2) }
        })
        if (!r.expandDir && currentTab != 2) acts.addView(button("📁 Ver na pasta", false) {
            AppState.scan?.fileIndex?.get(path)?.parent?.let { folderNode = it; showTab(2) }
        })
        r.key?.let { key ->
            val b = button("", false) { toggle(key, r.size) }
            expandedSelBtn = b
            refreshSelBtn(r)
            acts.addView(b)
        }
        panel.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(acts) })

        fillPreview(body, f, r.expandDir)
        return panel
    }

    private fun msgView(s: String) = tv(s, 13f, SUB)

    /** Monta o conteúdo do visualizador. Trabalho pesado em segundo plano; a view é montada na tela. */
    private fun fillPreview(body: FrameLayout, f: File, isDir: Boolean) {
        val owner = expandedRow
        fun show(make: () -> View) {
            if (expandedRow !== owner) return
            body.removeAllViews()
            body.addView(try { make() } catch (e: Throwable) { msgView("Não consegui mostrar: ${e.message}") })
            ensureExpandedVisible()
        }
        if (isDir) { show { dirPreview(f) }; return }
        val cat = Cat.of(f.name)
        val ext = extOf(f.name)
        when {
            cat == Cat.AUDIO -> { show { audioPreview(body, f) }; return }
            cat == Cat.VIDEO -> thread {
                val thumb = try { ThumbnailUtils.createVideoThumbnail(f, Size(960, 540), null) } catch (e: Throwable) { null }
                ui.post { show { videoPreview(body, f, thumb) } }
            }
            cat == Cat.IMAGE -> thread {
                val d = try { decodeImage(f) } catch (e: Throwable) { null }
                ui.post { show { if (d == null) msgView("Não consegui abrir essa imagem") else imageView(d) } }
            }
            ext == "pdf" -> thread {
                val res = try { renderPdf(f) } catch (e: Throwable) { null }
                ui.post {
                    show {
                        if (res == null) msgView("Não consegui abrir esse PDF") else LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(tv("Página 1 de ${res.second}", 12f, SUB))
                            addView(imageView(android.graphics.drawable.BitmapDrawable(resources, res.first)), lpTop(6))
                        }
                    }
                }
            }
            cat == Cat.APK -> thread {
                val txt = apkInfo(f)
                ui.post { show { apkView(f, txt) } }
            }
            ext in setOf("zip", "obb", "jar", "cbz", "epub") -> thread {
                val txt = try {
                    ZipFile(f).use { z ->
                        val names = z.entries().asSequence().take(25).map { (if (it.isDirectory) "📁 " else "• ") + it.name }.toList()
                        "📦 ${fmtN(z.size())} itens dentro:\n" + names.joinToString("\n") + (if (z.size() > 25) "\n…" else "")
                    }
                } catch (e: Throwable) { "Não consegui ler o conteúdo desse arquivo compactado." }
                ui.post { show { monoView(txt) } }
            }
            else -> thread {
                val txt = try {
                    if (FileOps.isTextLike(f)) {
                        val t = FileOps.tailLines(f, 25)
                        if (t.isEmpty()) "(arquivo vazio)" else t
                    } else null
                } catch (e: Throwable) { null }
                ui.post {
                    show {
                        if (txt == null) msgView("Sem pré-visualização pra esse tipo de arquivo (.${ext.ifEmpty { "?" }}).\nUse \"Abrir em outro app\" se quiser ver.")
                        else LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(tv("📝 Últimas 25 linhas:", 12f, SUB))
                            addView(monoView(txt), lpTop(6))
                        }
                    }
                }
            }
        }
    }

    private fun imageView(d: Drawable) = ImageView(this).apply {
        adjustViewBounds = true
        maxHeight = dp(460)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setImageDrawable(d)
        if (d is AnimatedImageDrawable) d.start()
    }

    private fun monoView(txt: String) = TextView(this).apply {
        text = txt
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTextColor(0xFFCDE7CD.toInt())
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

    private class ApkTxt(val label: String, val text: String, val icon: Drawable?)

    @Suppress("DEPRECATION")
    private fun apkInfo(f: File): ApkTxt {
        val pm = packageManager
        val pi = try { pm.getPackageArchiveInfo(f.path, 0) } catch (e: Throwable) { null }
        val ai = pi?.applicationInfo ?: return ApkTxt(f.name, "Instalador (não consegui ler os detalhes; pode ser .apks/.xapk).", null)
        ai.sourceDir = f.path
        ai.publicSourceDir = f.path
        val label = try { ai.loadLabel(pm).toString() } catch (e: Throwable) { pi.packageName }
        val icon = try { ai.loadIcon(pm) } catch (e: Throwable) { null }
        val inst = try { pm.getPackageInfo(pi.packageName, 0).versionName } catch (e: Throwable) { null }
        val t = "Versão do instalador: ${pi.versionName}\n" +
            if (inst != null) "✅ Já está instalado (versão $inst): esse instalador pode ser apagado." else "Não está instalado no celular."
        return ApkTxt(label, t, icon)
    }

    private fun apkView(f: File, a: ApkTxt) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        a.icon?.let { addView(ImageView(this@MainActivity).apply { setImageDrawable(it) }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(12) }) }
        val col = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(a.label, 15f, TXT, true))
        col.addView(tv(a.text, 12f, SUB))
        addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
    }

    private fun dirPreview(f: File): View {
        val node = AppState.scan?.dirIndex?.get(f.path)?.takeIf { !it.deleted }
        if (node?.locked == true) return msgView("🔒 Pasta bloqueada pelo Android. O tamanho dela aparece na aba Apps.")
        val lines = ArrayList<String>()
        val total: String
        if (node != null) {
            total = "📁 ${fmtN(node.count)} arquivos • ${fmt(node.size)}"
            val items = node.dirs.filter { !it.deleted }.map { Triple("📁", it.name, it.size) } +
                node.files.filter { !it.deleted }.map { Triple(it.cat.emoji, it.name, it.size) }
            items.sortedByDescending { it.third }.take(12).forEach { lines.add("${it.first} ${it.second} — ${fmt(it.third)}") }
            if (items.size > 12) lines.add("… e mais ${items.size - 12} itens")
        } else {
            val kids = f.listFiles()?.toList() ?: emptyList()
            total = "📁 ${kids.size} itens"
            kids.sortedBy { it.name.lowercase() }.take(12).forEach { lines.add((if (it.isDirectory) "📁 " else "• ") + it.name) }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(total, 13f, TXT, true))
            addView(tv(if (lines.isEmpty()) "(vazia)" else "O que tem dentro (maiores primeiro):\n" + lines.joinToString("\n"), 12f, SUB), lpTop(4))
        }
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
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, 0) }
        val play = tv("⏸", 26f, TXT).apply { setPadding(dp(4), 0, dp(10), 0) }
        val sb = SeekBar(this).apply {
            progressTintList = ColorStateList.valueOf(ACCENT)
            thumbTintList = ColorStateList.valueOf(ACCENT)
        }
        val time = tv("0:00 / 0:00", 12f, SUB)
        play.setOnClickListener { toggle(); play.text = if (isPlaying()) "⏸" else "▶️" }
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) seek(p) }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        row.addView(play)
        row.addView(sb, LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(time)
        mediaTick = {
            val d = dur()
            if (d > 0) { sb.max = d; sb.progress = pos() }
            time.text = "${mmss(pos())} / ${mmss(d)}"
            play.text = if (isPlaying()) "⏸" else "▶️"
        }
        ui.removeCallbacks(ticker)
        ui.post(ticker)
        return row
    }

    private fun audioPreview(body: FrameLayout, f: File): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv("🎵 ${f.name}", 14f, TXT, true))
        col.addView(button("▶️ Tocar aqui", true) {
            stopMedia()
            val mp = MediaPlayer()
            try {
                mp.setDataSource(f.path)
                mp.prepare()
                mp.start()
            } catch (e: Throwable) {
                mp.release(); toast("Não consegui tocar esse áudio"); return@button
            }
            mediaPlayer = mp
            col.removeAllViews()
            col.addView(tv("🎵 ${f.name}", 14f, TXT, true))
            col.addView(mediaControls(
                isPlaying = { try { mp.isPlaying } catch (e: Throwable) { false } },
                toggle = { try { if (mp.isPlaying) mp.pause() else mp.start() } catch (_: Throwable) {} },
                pos = { try { mp.currentPosition } catch (e: Throwable) { 0 } },
                dur = { try { mp.duration } catch (e: Throwable) { 0 } },
                seek = { try { mp.seekTo(it) } catch (_: Throwable) {} },
            ))
        }, lpTop(8))
        return col
    }

    private fun videoPreview(body: FrameLayout, f: File, thumb: Bitmap?): View {
        val aspect = if (thumb != null && thumb.height > 0) thumb.width.toFloat() / thumb.height else 16f / 9
        val frame = FrameLayout(this)
        if (thumb != null) frame.addView(imageView(android.graphics.drawable.BitmapDrawable(resources, thumb)),
            FrameLayout.LayoutParams(MATCH, WRAP))
        else frame.addView(msgView("🎬 ${f.name}"))
        val playBtn = button("▶️ Tocar aqui", true) {}
        frame.addView(playBtn, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(frame) }
        playBtn.setOnClickListener {
            stopMedia()
            val w = (body.width - body.paddingLeft - body.paddingRight).takeIf { it > 0 } ?: (resources.displayMetrics.widthPixels - dp(44))
            val h = (w / aspect).toInt().coerceAtMost(dp(480))
            val vv = VideoView(this)
            videoView = vv
            col.removeAllViews()
            val holder = FrameLayout(this)
            holder.addView(vv, FrameLayout.LayoutParams(MATCH, h, Gravity.CENTER))
            col.addView(holder, LinearLayout.LayoutParams(MATCH, h))
            col.addView(mediaControls(
                isPlaying = { vv.isPlaying },
                toggle = { if (vv.isPlaying) vv.pause() else vv.start() },
                pos = { vv.currentPosition },
                dur = { vv.duration.coerceAtLeast(0) },
                seek = { vv.seekTo(it) },
            ))
            vv.setOnErrorListener { _, _, _ -> toast("Não consegui tocar esse vídeo aqui; tente \"Abrir em outro app\""); true }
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
                    toast("Renomeado para \"${t.name}\" ✅")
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

    /** Seletor de pasta de destino (memória interna ou cartão SD), com "criar pasta nova". */
    private fun pickDestination(title: String, onPick: (File, Boolean) -> Unit) {
        val vols = storageRoots()
        val sd = vols.firstOrNull { it.first.startsWith("Cartão") }
        var volRoot = (sd ?: vols.first()).second
        var cur = volRoot

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), 0) }
        val volRow = LinearLayout(this)
        val volChips = ArrayList<Pair<TextView, File>>()
        val pathTv = tv("", 13f, TXT, true).apply { setPadding(0, dp(8), 0, dp(4)) }
        val lv = ListView(this)
        lateinit var refresh: () -> Unit
        for ((label, dir) in vols) {
            val c = chip(if (label.startsWith("Cartão")) "💾 Cartão de memória" else "📱 Memória interna", false) {
                volRoot = dir; cur = dir; refresh()
            }
            volChips.add(c to dir)
            volRow.addView(c)
        }
        box.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(volRow) })
        if (sd == null) box.addView(tv("Nenhum cartão de memória encontrado. Coloque o cartão e escaneie de novo.", 12f, SUB).apply { setPadding(0, dp(6), 0, 0) })
        box.addView(pathTv)
        box.addView(lv, LinearLayout.LayoutParams(MATCH, dp(320)))

        refresh = {
            volChips.forEach { (c, d) -> styleChip(c, d == volRoot) }
            pathTv.text = "📍 " + prettyPath(cur.absolutePath)
            val items = ArrayList<Pair<String, () -> Unit>>()
            if (cur != volRoot) items.add("⬆  Voltar" to { cur.parentFile?.let { cur = it }; refresh() })
            items.add("➕  Criar pasta nova aqui" to {
                newFolderDialog(cur) { created -> cur = created; refresh() }
            })
            val subs = cur.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name.lowercase() } ?: emptyList()
            for (d in subs) items.add((if (d.name.startsWith(".")) "👻  " else "📁  ") + d.name to { cur = d; refresh() })
            lv.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, items.map { it.first })
            lv.setOnItemClickListener { _, _, pos, _ -> items[pos].second() }
        }
        refresh()

        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("Mover aqui") { _, _ -> onPick(cur, true) }
            .setNeutralButton("Copiar aqui") { _, _ -> onPick(cur, false) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun newFolderDialog(parent: File, onCreated: (File) -> Unit) {
        val et = nameInput("Nova pasta", false)
        val dlg = AlertDialog.Builder(this)
            .setTitle("Nome da pasta nova")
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
                    !d.mkdirs() -> et.error = "Não consegui criar aqui"
                    else -> { dlg.dismiss(); onCreated(d) }
                }
            }
        }
        dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg.show()
    }

    private fun moveSelected() {
        val paths = effectiveSelection()
        if (paths.isEmpty()) return
        pickDestination("Mover/copiar ${paths.size} item(ns)") { dest, move -> runTransfer(paths, dest, move) }
    }

    private fun runTransfer(paths: List<String>, dest: File, move: Boolean) {
        collapse()
        currentAdapter?.notifyDataSetChanged()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(16), dp(20), dp(8)) }
        val label = tv("Preparando…", 13f, TXT)
        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progressTintList = ColorStateList.valueOf(ACCENT)
        }
        box.addView(label)
        box.addView(pb, lpTop(10))
        val dlg = AlertDialog.Builder(this).setTitle(if (move) "Movendo… 📦" else "Copiando… 📋").setView(box).setCancelable(false).show()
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
                    val t = FileOps.transfer(src, dest, move) { done, total ->
                        val now = System.currentTimeMillis()
                        if (now - last > 150) {
                            last = now
                            ui.post {
                                label.text = "(${i + 1}/${paths.size}) ${src.name}\n${fmt(done)} de ${fmt(total)}"
                                pb.progress = (done * 1000 / total.coerceAtLeast(1)).toInt()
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
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                dlg.dismiss()
                var msg = "${if (move) "Movidos" else "Copiados"}: $ok (${fmt(bytes)})\nPara: ${prettyPath(dest.absolutePath)}"
                if (errors.isNotEmpty()) msg += "\n\n⚠️ Não deu certo com ${errors.size}:\n" + errors.take(5).joinToString("\n") { "• $it" }
                AlertDialog.Builder(this).setTitle(if (errors.isEmpty()) "Pronto! ✅" else "Terminou com avisos")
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

    private fun tv(text: String, sp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun info(text: String) = tv(text, 12f, SUB).apply { setPadding(dp(16), dp(4), dp(16), dp(8)) }

    private fun bar(fraction: Float, color: Int) = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 1000
        progress = (fraction.coerceIn(0f, 1f) * 1000).toInt().let { if (fraction > 0 && it < 8) 8 else it }
        progressTintList = ColorStateList.valueOf(color)
        progressBackgroundTintList = ColorStateList.valueOf(TRACK)
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }

    private fun chip(text: String, active: Boolean, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        layoutParams = LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(8) }
        setOnClickListener { onClick() }
        styleChip(this, active)
    }

    private fun styleChip(t: TextView, active: Boolean) {
        t.background = rounded(if (active) ACCENT else CARD, 18)
        t.setTextColor(if (active) 0xFFFFFFFF.toInt() else TXT)
    }

    private fun button(text: String, primary: Boolean, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(0xFFFFFFFF.toInt())
        background = rounded(if (primary) ACCENT else 0xFF33333F.toInt(), 12)
        setPadding(dp(16), dp(11), dp(16), dp(11))
        layoutParams = LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(6) }
        setOnClickListener { onClick() }
    }

    private fun vcol(pad: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pad, if (pad == 0) 0 else dp(4), pad, pad)
    }

    private fun card(fill: (LinearLayout) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(CARD, 14)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) }
        fill(this)
    }

    private fun lpTop(top: Int) = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(top) }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
