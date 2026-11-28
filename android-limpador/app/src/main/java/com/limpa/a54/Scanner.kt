package com.limpa.a54

import android.content.Context
import android.media.MediaScannerConnection
import android.os.SystemClock
import android.provider.MediaStore
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

val PT_BR: Locale = Locale.forLanguageTag("pt-BR")

fun fmt(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var v = bytes / 1024.0
    var i = 0
    while (v >= 1024 && i < units.size - 1) { v /= 1024; i++ }
    return String.format(PT_BR, if (v >= 100) "%.0f %s" else "%.1f %s", v, units[i])
}

fun fmtN(n: Int): String = String.format(PT_BR, "%,d", n)

fun date(ms: Long): String =
    if (ms <= 0) "?" else SimpleDateFormat("dd/MM/yyyy", PT_BR).format(Date(ms))

private val SD_REGEX = Regex("^/storage/([0-9A-Fa-f]{4}-[0-9A-Fa-f]{4})")

fun prettyPath(p: String): String {
    if (p.startsWith("/storage/emulated/0")) return "Interno" + p.removePrefix("/storage/emulated/0")
    val m = SD_REGEX.find(p)
    if (m != null) return "Cartão SD" + p.substring(m.value.length)
    return p
}

fun extOf(name: String): String {
    val dot = name.lastIndexOf('.')
    return if (dot < 0 || dot == name.length - 1) "" else name.substring(dot + 1).lowercase()
}

enum class Cat(val label: String, val icon: Int, val color: Int) {
    VIDEO("Vídeos", R.drawable.ic_video, 0xFFF2685E.toInt()),
    IMAGE("Imagens", R.drawable.ic_image, 0xFFF5B748.toInt()),
    AUDIO("Áudio", R.drawable.ic_audio, 0xFFB07CF0.toInt()),
    DOC("Documentos", R.drawable.ic_doc, 0xFF4FA3F7.toInt()),
    APK("Instaladores APK", R.drawable.ic_apk, 0xFF5BCB8A.toInt()),
    ARCHIVE("Compactados", R.drawable.ic_archive, 0xFF3CC6C9.toInt()),
    OTHER("Outros", R.drawable.ic_file, 0xFF8A93A6.toInt());

    companion object {
        private val map = HashMap<String, Cat>().apply {
            "mp4 mkv mov avi 3gp 3g2 webm m4v ts mts m2ts wmv flv mpg mpeg".split(" ").forEach { put(it, VIDEO) }
            "jpg jpeg png gif webp heic heif bmp dng raw tif tiff svg ico".split(" ").forEach { put(it, IMAGE) }
            "mp3 m4a aac wav flac ogg opus amr wma mid midi 3ga awb".split(" ").forEach { put(it, AUDIO) }
            "pdf doc docx xls xlsx ppt pptx txt odt ods odp csv rtf epub md hwp".split(" ").forEach { put(it, DOC) }
            "apk apks xapk apkm".split(" ").forEach { put(it, APK) }
            "zip rar 7z tar gz tgz bz2 xz obb".split(" ").forEach { put(it, ARCHIVE) }
        }

        fun of(name: String): Cat = map[extOf(name)] ?: OTHER
    }
}

class DirNode(val path: String, val name: String, val parent: DirNode?) {
    var size = 0L
    var count = 0
    val dirs = ArrayList<DirNode>()
    val files = ArrayList<FileEntry>()
    var deleted = false
    var locked = false
    val hidden: Boolean get() = name.startsWith(".")

    fun insideHidden(): Boolean {
        var p: DirNode? = this
        while (p != null) {
            if (p.hidden) return true
            p = p.parent
        }
        return false
    }

    fun hasAncestor(pred: (DirNode) -> Boolean): Boolean {
        var p = parent
        while (p != null) {
            if (pred(p)) return true
            p = p.parent
        }
        return false
    }

    fun isUnderAndroidDir(): Boolean = path.contains("/Android/")
}

class FileEntry(val path: String, val name: String, val size: Long, val modified: Long, val parent: DirNode) {
    val cat = Cat.of(name)
    var deleted = false
    val hidden: Boolean get() = name.startsWith(".")
    fun insideHidden() = hidden || parent.insideHidden()
}

class JunkItem(val path: String, val title: String, val sub: String, val size: Long, val icon: Int, val isDir: Boolean)

class JunkGroup(val icon: Int, val color: Int, val title: String, val desc: String, val items: List<JunkItem>) {
    val total: Long = items.sumOf { it.size }
}

class DeleteResult(val ok: Int, val failed: Int, val freed: Long, val failedPaths: List<String>)

class ScanResult {
    val roots = ArrayList<DirNode>()
    val files = ArrayList<FileEntry>()
    val fileIndex = HashMap<String, FileEntry>()
    val dirIndex = HashMap<String, DirNode>()
    var dupGroups: List<List<FileEntry>> = emptyList()
    var progress: ((String) -> Unit)? = null
    private var lastPost = 0L

    fun live(): List<FileEntry> = files.filter { !it.deleted }

    private fun post(msg: String) {
        val now = SystemClock.uptimeMillis()
        if (now - lastPost > 200) {
            lastPost = now
            progress?.invoke(msg)
        }
    }

    fun walk(dir: File, node: DirNode) {
        val restricted = node.parent?.name == "Android" && (node.name == "data" || node.name == "obb")
        if (restricted) node.locked = true
        val list = try { dir.listFiles() } catch (e: Exception) { null }
        if (list == null) { node.locked = true; return }
        for (f in list) {
            try {
                if (Files.isSymbolicLink(f.toPath())) continue
            } catch (e: Exception) { continue }
            if (f.isDirectory) {
                val child = DirNode(f.absolutePath, f.name, node)
                node.dirs.add(child)
                dirIndex[child.path] = child
                walk(f, child)
                node.size += child.size
                node.count += child.count
            } else {
                val e = FileEntry(f.absolutePath, f.name, f.length(), f.lastModified(), node)
                node.files.add(e)
                files.add(e)
                fileIndex[e.path] = e
                node.size += e.size
                node.count++
                post("${fmtN(files.size)} arquivos lidos…\n${prettyPath(dir.absolutePath)}")
            }
        }
    }

    // ---------- Duplicados ----------

    private fun quickHash(f: FileEntry): String? = try {
        val md = MessageDigest.getInstance("MD5")
        RandomAccessFile(f.path, "r").use { raf ->
            val chunk = 64 * 1024
            val buf = ByteArray(chunk)
            if (f.size <= chunk * 3L) {
                var n: Int
                while (raf.read(buf).also { n = it } > 0) md.update(buf, 0, n)
            } else {
                for (pos in longArrayOf(0L, f.size / 2, f.size - chunk)) {
                    raf.seek(pos)
                    raf.readFully(buf)
                    md.update(buf)
                }
            }
        }
        md.update(f.size.toString().toByteArray())
        md.digest().joinToString("") { "%02x".format(it) }
    } catch (e: Exception) { null }

    fun findDuplicates() {
        val cands = files.filter { it.size >= 256 * 1024 }.groupBy { it.size }.values.filter { it.size > 1 }
        val out = ArrayList<List<FileEntry>>()
        cands.forEachIndexed { i, g ->
            post("Procurando arquivos duplicados… ${i + 1}/${cands.size}")
            for ((h, list) in g.groupBy { quickHash(it) }) {
                if (h != null && list.size > 1) out.add(list.sortedBy { it.modified })
            }
        }
        dupGroups = out.sortedByDescending { it[0].size * (it.size - 1) }
    }

    // ---------- Lixo e escondidos ----------

    fun junkGroups(): List<JunkGroup> {
        val liveDirs = dirIndex.values.filter { !it.deleted }
        val liveFiles = live()
        val groups = ArrayList<JunkGroup>()

        fun dirItem(d: DirNode, icon: Int) =
            JunkItem(d.path, d.name, "${fmtN(d.count)} arq · ${prettyPath(d.parent?.path ?: d.path)}", d.size, icon, true)

        fun fileItem(f: FileEntry, icon: Int, extra: String = "") =
            JunkItem(f.path, f.name, "${prettyPath(f.parent.path)} · ${date(f.modified)}$extra", f.size, icon, false)

        // 1. Lixeiras escondidas
        val trashNames = setOf(".trash", ".trashes", ".recycle", ".recyclebin", "recycle bin", ".recycle bin",
            "lixeira", ".lixeira", ".trashbin", ".deleted", "recentlydeleted", ".recentlydeleted")
        val trash = ArrayList<JunkItem>()
        liveDirs.filter { it.name.lowercase() in trashNames && it.size > 0 && !it.hasAncestor { a -> a.name.lowercase() in trashNames } }
            .sortedByDescending { it.size }.forEach { trash.add(dirItem(it, R.drawable.ic_delete_sweep)) }
        liveFiles.filter { it.name.startsWith(".trashed-") || it.name.startsWith(".pending-") }
            .sortedByDescending { it.size }.forEach { trash.add(fileItem(it, R.drawable.ic_delete_sweep)) }
        groups.add(JunkGroup(R.drawable.ic_delete_sweep, 0xFFF0566A.toInt(), "Lixeiras ocultas",
            "Itens excluídos que continuam ocupando espaço (arquivos .trashed-, pastas .Trash).", trash))

        // 2. Miniaturas e cache
        val cacheNames = setOf(".thumbnails", "thumbnails", ".thumbnail", ".thumbs", "thumbs", ".thumbcache",
            ".cache", "cache", "caches", ".tmp", "tmp", "temp", ".temp", ".logs", "logs", "log")
        val caches = liveDirs.filter { it.name.lowercase() in cacheNames && it.size > 0 && !it.hasAncestor { a -> a.name.lowercase() in cacheNames } }
            .sortedByDescending { it.size }.map { dirItem(it, R.drawable.ic_broom) }
        groups.add(JunkGroup(R.drawable.ic_broom, 0xFFF5B748.toInt(), "Miniaturas e cache",
            "Pastas de miniaturas, cache e temp. Seguras de remover: os apps recriam o necessário.", caches))

        // 3. Mídia de WhatsApp / Telegram
        val msg = ArrayList<JunkItem>()
        for (d in liveDirs) {
            if (d.name == "Media" && d.parent?.name?.startsWith("WhatsApp") == true) {
                d.dirs.filter { !it.deleted && it.size > 0 }.forEach { msg.add(dirItem(it, R.drawable.ic_chat)) }
            } else if (d.name.equals("Telegram", true) && !d.hasAncestor { it.name.equals("Telegram", true) }) {
                d.dirs.filter { !it.deleted && it.size > 0 }.forEach { msg.add(dirItem(it, R.drawable.ic_send)) }
            }
        }
        msg.sortByDescending { it.size }
        groups.add(JunkGroup(R.drawable.ic_chat, 0xFF5BCB8A.toInt(), "Mídias de mensageiros",
            "WhatsApp e Telegram: vídeos, fotos, áudios, status (.Statuses) e figurinhas. \"Sent\" contém o que foi enviado.", msg))

        // 4. Duplicados
        val dups = ArrayList<JunkItem>()
        for (g in dupGroups) {
            val l = g.filter { !it.deleted }
            if (l.size < 2) continue
            val original = l[0]
            l.drop(1).forEach { dups.add(fileItem(it, R.drawable.ic_copy, "\ncópia de ${prettyPath(original.path)}")) }
        }
        dups.sortByDescending { it.size }
        groups.add(JunkGroup(R.drawable.ic_copy, 0xFF4FA3F7.toInt(), "Arquivos duplicados",
            "Mesmo conteúdo em mais de um lugar. O mais antigo (original) fica fora da lista.", dups))

        // 5. Instaladores APK
        val apks = liveFiles.filter { it.cat == Cat.APK }.sortedByDescending { it.size }.map { fileItem(it, R.drawable.ic_apk) }
        groups.add(JunkGroup(R.drawable.ic_apk, 0xFF5BCB8A.toInt(), "Instaladores APK",
            "Arquivos de instalação. Com o app já instalado, o instalador é dispensável.", apks))

        // 6. Pastas escondidas
        val hiddenDirs = liveDirs.filter {
            it.hidden && it.size > 0 && !it.locked && it.parent?.insideHidden() != true &&
                it.name.lowercase() !in cacheNames && it.name.lowercase() !in trashNames
        }.sortedByDescending { it.size }.map { dirItem(it, R.drawable.ic_hidden) }
        groups.add(JunkGroup(R.drawable.ic_hidden, 0xFFB07CF0.toInt(), "Pastas ocultas",
            "Nome começa com ponto; invisíveis no Meus Arquivos. Algumas guardam configurações de apps: remova as que reconhecer.", hiddenDirs))

        // 7. Arquivos escondidos
        val hiddenFiles = liveFiles.filter {
            it.hidden && it.size > 0 && !it.parent.insideHidden() &&
                !it.name.startsWith(".trashed-") && !it.name.startsWith(".pending-")
        }.sortedByDescending { it.size }.map { fileItem(it, R.drawable.ic_hidden) }
        groups.add(JunkGroup(R.drawable.ic_hidden, 0xFFB07CF0.toInt(), "Arquivos ocultos", "Arquivos com nome iniciado por ponto, fora de pastas ocultas.", hiddenFiles))

        // 8. Logs e temporários
        val junkExt = setOf("log", "tmp", "temp", "bak", "old", "dmp", "chck", "crdownload", "part", "partial", "download", "trace")
        val logs = liveFiles.filter { extOf(it.name) in junkExt }.sortedByDescending { it.size }.map { fileItem(it, R.drawable.ic_log) }
        groups.add(JunkGroup(R.drawable.ic_log, 0xFF8A93A6.toInt(), "Logs e temporários",
            "Arquivos .log, .tmp, .bak e downloads incompletos (.crdownload, .part).", logs))

        // 9. Pastas vazias
        val std = setOf("Android", "DCIM", "Download", "Pictures", "Music", "Movies", "Documents", "Alarms",
            "Notifications", "Ringtones", "Podcasts", "Audiobooks", "Recordings")
        val empties = liveDirs.filter { d ->
            val p = d.parent
            d.count == 0 && !d.locked && p != null && !d.isUnderAndroidDir() &&
                !(p.parent == null && d.name in std) && (p.count > 0 || p.parent == null)
        }.sortedBy { it.path }.map { dirItem(it, R.drawable.ic_folder_open) }
        groups.add(JunkGroup(R.drawable.ic_folder_open, 0xFF8A93A6.toInt(), "Pastas vazias", "Ocupam espaço desprezível; removê-las só organiza.", empties))

        return groups
    }

    // ---------- Apagar ----------

    private fun propagate(start: DirNode?, ds: Long, dc: Int) {
        var x = start
        while (x != null) { x.size += ds; x.count += dc; x = x.parent }
    }

    private fun markDeleted(n: DirNode) {
        n.deleted = true
        n.files.forEach { it.deleted = true }
        n.dirs.forEach { markDeleted(it) }
    }

    private fun removeFile(e: FileEntry) {
        if (e.deleted) return
        e.deleted = true
        e.parent.files.remove(e)
        propagate(e.parent, -e.size, -1)
    }

    private fun removeDir(n: DirNode) {
        if (n.deleted) return
        markDeleted(n)
        n.parent?.dirs?.remove(n)
        propagate(n.parent, -n.size, -n.count)
    }

    private fun refreshDir(n: DirNode) {
        val parent = n.parent ?: return
        removeDir(n)
        val fresh = DirNode(n.path, n.name, parent)
        walk(File(n.path), fresh)
        parent.dirs.add(fresh)
        dirIndex[fresh.path] = fresh
        propagate(parent, fresh.size, fresh.count)
    }

    /** Tira um caminho (arquivo ou pasta) da árvore, ex: depois de mover ou renomear. */
    fun removePath(p: String) {
        synchronized(this) {
            fileIndex[p]?.takeIf { !it.deleted }?.let { removeFile(it); return }
            dirIndex[p]?.takeIf { !it.deleted && it.parent != null }?.let { removeDir(it) }
        }
    }

    /** Coloca na árvore um caminho que passou a existir (arquivo movido, copiado, renomeado...). */
    fun addPath(p: String) {
        synchronized(this) {
            if (roots.none { p.startsWith(it.path + "/") }) return
            if (fileIndex[p]?.deleted == false || dirIndex[p]?.deleted == false) return
            val f = File(p)
            val parentPath = f.parent ?: return
            val parentNode = dirIndex[parentPath]?.takeIf { !it.deleted }
            if (parentNode == null) { addPath(parentPath); return } // ler a pasta-mãe já inclui este item
            if (f.isDirectory) {
                val n = DirNode(p, f.name, parentNode)
                walk(f, n)
                parentNode.dirs.add(n)
                dirIndex[p] = n
                propagate(parentNode, n.size, n.count)
            } else if (f.exists()) {
                val e = FileEntry(p, f.name, f.length(), f.lastModified(), parentNode)
                parentNode.files.add(e)
                files.add(e)
                fileIndex[p] = e
                propagate(parentNode, e.size, 1)
            }
        }
    }

    fun deletePaths(ctx: Context, paths: List<String>, sizes: Map<String, Long>): DeleteResult {
        synchronized(this) {
            var ok = 0
            var failed = 0
            var freed = 0L
            val failedPaths = ArrayList<String>()
            val scanAfter = ArrayList<String>()
            for (p in paths) {
                val f = File(p)
                val isDir = f.isDirectory
                if (isDir) {
                    val before = dirIndex[p]?.size ?: sizes[p] ?: 0L
                    f.deleteRecursively()
                    val node = dirIndex[p]
                    if (!f.exists()) {
                        node?.let { removeDir(it) }
                        ok++; freed += before
                    } else {
                        failed++; failedPaths.add(p)
                        node?.let { refreshDir(it) }
                        val after = dirIndex[p]?.size ?: before
                        freed += (before - after).coerceAtLeast(0)
                    }
                } else {
                    val size = fileIndex[p]?.size ?: sizes[p] ?: f.length()
                    if (f.delete() || !f.exists()) {
                        fileIndex[p]?.let { removeFile(it) }
                        ok++; freed += size
                        scanAfter.add(p)
                    } else {
                        failed++; failedPaths.add(p)
                    }
                }
                cleanupMediaStore(ctx, p, isDir)
            }
            if (scanAfter.isNotEmpty()) {
                try { MediaScannerConnection.scanFile(ctx, scanAfter.toTypedArray(), null, null) } catch (_: Exception) {}
            }
            return DeleteResult(ok, failed, freed, failedPaths)
        }
    }

    private fun cleanupMediaStore(ctx: Context, p: String, isDir: Boolean) {
        try {
            val uri = MediaStore.Files.getContentUri("external")
            if (isDir) ctx.contentResolver.delete(uri, "_data LIKE ?", arrayOf("$p/%"))
            ctx.contentResolver.delete(uri, "_data = ?", arrayOf(p))
        } catch (_: Exception) {
        }
    }

    // ---------- Salvar / carregar (sobrevive ao Android fechar o app) ----------

    var scanTime = 0L
    var scanMillis = 0L

    /** Grava a árvore inteira num arquivo binário compacto. */
    fun save(f: File) = synchronized(this) {
        val tmp = File(f.path + ".tmp")
        DataOutputStream(BufferedOutputStream(tmp.outputStream(), 1 shl 16)).use { out ->
            out.writeUTF(MAGIC)
            out.writeLong(scanTime)
            out.writeLong(scanMillis)
            out.writeInt(roots.size)
            fun writeDir(n: DirNode) {
                out.writeBoolean(n.locked)
                val fs = n.files.filter { !it.deleted }
                out.writeInt(fs.size)
                for (e in fs) { out.writeUTF(e.name); out.writeLong(e.size); out.writeLong(e.modified) }
                val ds = n.dirs.filter { !it.deleted }
                out.writeInt(ds.size)
                for (d in ds) { out.writeUTF(d.name); writeDir(d) }
            }
            for (r in roots) { out.writeUTF(r.name); out.writeUTF(r.path); writeDir(r) }
            val groups = dupGroups.map { g -> g.filter { !it.deleted } }.filter { it.size > 1 }
            out.writeInt(groups.size)
            for (g in groups) { out.writeInt(g.size); g.forEach { out.writeUTF(it.path) } }
        }
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    companion object {
        private const val MAGIC = "LIMPA-SCAN-1"

        /** Lê uma análise salva; null se não existir ou estiver corrompida. */
        fun load(f: File): ScanResult? {
            if (!f.exists()) return null
            return try {
                DataInputStream(BufferedInputStream(f.inputStream(), 1 shl 16)).use { inp ->
                    if (inp.readUTF() != MAGIC) return null
                    val res = ScanResult()
                    res.scanTime = inp.readLong()
                    res.scanMillis = inp.readLong()
                    fun readDir(n: DirNode) {
                        n.locked = inp.readBoolean()
                        repeat(inp.readInt()) {
                            val name = inp.readUTF()
                            val e = FileEntry(n.path + "/" + name, name, inp.readLong(), inp.readLong(), n)
                            n.files.add(e); res.files.add(e); res.fileIndex[e.path] = e
                            n.size += e.size; n.count++
                        }
                        repeat(inp.readInt()) {
                            val name = inp.readUTF()
                            val d = DirNode(n.path + "/" + name, name, n)
                            n.dirs.add(d); res.dirIndex[d.path] = d
                            readDir(d)
                            n.size += d.size; n.count += d.count
                        }
                    }
                    repeat(inp.readInt()) {
                        val label = inp.readUTF()
                        val path = inp.readUTF()
                        val r = DirNode(path, label, null)
                        res.roots.add(r); res.dirIndex[path] = r
                        readDir(r)
                    }
                    val groups = ArrayList<List<FileEntry>>()
                    repeat(inp.readInt()) {
                        val g = ArrayList<FileEntry>()
                        repeat(inp.readInt()) { res.fileIndex[inp.readUTF()]?.let { g.add(it) } }
                        if (g.size > 1) groups.add(g)
                    }
                    res.dupGroups = groups
                    res
                }
            } catch (e: Exception) { null }
        }

        fun scan(roots: List<Pair<String, File>>, progress: (String) -> Unit): ScanResult {
            val res = ScanResult()
            res.progress = progress
            for ((label, dir) in roots) {
                val node = DirNode(dir.absolutePath, label, null)
                res.roots.add(node)
                res.dirIndex[node.path] = node
                res.walk(dir, node)
            }
            res.findDuplicates()
            res.progress = null
            return res
        }
    }
}
