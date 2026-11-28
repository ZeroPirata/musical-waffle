package com.limpa.a54

import android.app.Activity
import android.app.AlertDialog
import android.app.usage.StorageStatsManager
import android.content.Intent
import android.content.res.ColorStateList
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
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(CARD2)
            setPadding(dp(14), dp(8), dp(10), dp(8))
            visibility = View.GONE
        }
        selText = tv("", 14f, TXT, true)
        selBar.addView(selText, LinearLayout.LayoutParams(0, WRAP, 1f))
        selBar.addView(button("Desmarcar", false) {
            AppState.selected.clear(); updateSelBar(); currentAdapter?.notifyDataSetChanged()
        })
        selBar.addView(button("🗑 Apagar", true) { confirmDelete() })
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
        content.removeAllViews()
        currentAdapter = null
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
            "\nToque pra marcar • segure pra ver detalhes/abrir"))
        val max = (top.firstOrNull()?.size ?: 1L).coerceAtLeast(1)
        col.addView(list(top.map { fileRow(it, max) }), LinearLayout.LayoutParams(MATCH, 0, 1f))
    }

    private fun fileRow(f: FileEntry, max: Long) = Row(
        title = f.name,
        subtitle = "${prettyPath(f.parent.path)} • ${date(f.modified)}" + (if (f.insideHidden()) " • 👻 escondido" else ""),
        size = f.size, key = f.path, emoji = f.cat.emoji,
        fraction = f.size.toFloat() / max, barColor = f.cat.color,
        onLong = { pathDetails(f.path, f.size, false) },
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
            col.addView(info("Escolha onde olhar. Toque numa pasta pra entrar; marque a caixinha pra apagar."))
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
                    onLong = { pathDetails(d.path, d.size, true) }))
            }
            for (f in node.files.filter { !it.deleted }) {
                rows.add(Row(f.name, date(f.modified) + (if (f.hidden) " • 👻 escondido" else ""), f.size, key = f.path,
                    emoji = f.cat.emoji, fraction = f.size.toFloat() / max, barColor = f.cat.color,
                    onLong = { pathDetails(f.path, f.size, false) }))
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
        col.addView(info("Coisas escondidas ou esquecidas que ocupam espaço. Toque no título de um grupo pra marcar tudo dele, ou marque item por item."))
        val rows = ArrayList<Row>()
        if (groups.none { it.total > 0 }) rows.add(Row("Nenhum lixo encontrado 🎉", emoji = "✨"))
        for (g in groups) {
            rows.add(Row("${g.title} (${g.items.size})", g.desc + "\n👉 Toque aqui pra marcar/desmarcar o grupo todo",
                g.total, emoji = g.emoji, header = true, onClick = { toggleGroup(g) }))
            for (it in g.items.take(300)) {
                rows.add(Row(it.title, it.sub, it.size, key = it.path, emoji = it.emoji,
                    onLong = { pathDetails(it.path, it.size, it.isDir) }))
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

    private fun pathDetails(path: String, size: Long, isDir: Boolean) {
        val f = File(path)
        val b = AlertDialog.Builder(this)
            .setTitle(f.name)
            .setMessage("${if (isDir) "Pasta" else "Arquivo"}: ${prettyPath(path)}\n\nTamanho: ${fmt(size)}\nModificado: ${date(f.lastModified())}")
            .setNegativeButton("Fechar", null)
        val selected = path in AppState.selected
        b.setPositiveButton(if (selected) "Desmarcar" else "Marcar p/ apagar") { _, _ -> toggle(path, size) }
        if (!isDir) b.setNeutralButton("Abrir") { _, _ -> openFile(path) }
        else b.setNeutralButton("Ver pasta") { _, _ -> AppState.scan?.dirIndex?.get(path)?.let { folderNode = it; showTab(2) } }
        b.show()
    }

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
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?) = buildRow(rows[position])
        }
        lv.adapter = ad
        currentAdapter = ad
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
            if (oc != null) oc()
            else if (key != null) { toggle(key, r.size); cb?.isChecked = key in AppState.selected }
        }
        r.onLong?.let { ol -> h.setOnLongClickListener { ol(); true } }
        return h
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
