package com.limpa.a54

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date

object FileOps {
    private val TEXT_EXT = setOf(
        "txt", "log", "md", "csv", "json", "xml", "html", "htm", "ini", "cfg", "conf", "properties",
        "srt", "vtt", "sub", "yml", "yaml", "js", "css", "kt", "java", "py", "sh", "bat", "trace", "lrc", "nfo", "tsv", "sql"
    )

    /** Texto conhecido pela extensão, ou arquivo sem extensão conhecida que "parece" texto. */
    fun isTextLike(f: File): Boolean {
        val ext = extOf(f.name)
        if (ext in TEXT_EXT) return true
        if (Cat.of(f.name) != Cat.OTHER) return false
        return try {
            RandomAccessFile(f, "r").use { raf ->
                val buf = ByteArray(minOf(1024L, raf.length()).toInt())
                if (buf.isEmpty()) return false
                raf.readFully(buf)
                var bad = 0
                for (b in buf) {
                    val c = b.toInt() and 0xFF
                    if (c == 0) return false
                    if (c < 9 || (c in 14..31)) bad++
                }
                bad * 20 < buf.size
            }
        } catch (e: Exception) { false }
    }

    /** As últimas [n] linhas, lendo só o final do arquivo (rápido até em log gigante). */
    fun tailLines(f: File, n: Int = 25): String {
        RandomAccessFile(f, "r").use { raf ->
            val len = raf.length()
            val start = maxOf(0L, len - 64 * 1024)
            raf.seek(start)
            val buf = ByteArray((len - start).toInt())
            raf.readFully(buf)
            var lines = String(buf, Charsets.UTF_8).replace("\r\n", "\n").split('\n')
            if (start > 0 && lines.isNotEmpty()) lines = lines.drop(1)
            while (lines.isNotEmpty() && lines.last().isEmpty()) lines = lines.dropLast(1)
            return lines.takeLast(n).joinToString("\n") { if (it.length > 400) it.take(400) + "…" else it }
        }
    }

    fun sizeOf(f: File): Long =
        if (f.isDirectory) f.listFiles()?.sumOf { sizeOf(it) } ?: 0L else f.length()

    fun countFiles(f: File): Int =
        if (f.isDirectory) f.listFiles()?.sumOf { countFiles(it) } ?: 0 else 1

    /** "foto.jpg" -> "foto (1).jpg" se já existir no destino. */
    fun uniqueTarget(t: File): File {
        if (!t.exists()) return t
        val name = t.name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0 && !t.isDirectory) name.substring(0, dot) else name
        val ext = if (dot > 0 && !t.isDirectory) name.substring(dot) else ""
        var i = 1
        while (true) {
            val c = File(t.parentFile, "$base ($i)$ext")
            if (!c.exists()) return c
            i++
        }
    }

    fun validName(name: String): String? = when {
        name.isBlank() -> "O nome não pode ficar vazio"
        name.contains('/') || name.contains('\u0000') -> "O nome não pode ter \"/\""
        name == "." || name == ".." -> "Nome inválido"
        name.toByteArray().size > 255 -> "Nome comprido demais"
        else -> null
    }

    fun rename(src: File, newName: String): File {
        validName(newName)?.let { throw IOException(it) }
        val target = File(src.parentFile, newName)
        if (target.exists()) throw IOException("Já existe um item com esse nome aqui")
        if (!src.renameTo(target)) throw IOException("O Android não deixou renomear")
        return target
    }

    /**
     * Move ou copia [src] (arquivo ou pasta) para dentro de [destDir].
     * Move entre cartão e memória = copia, confere o tamanho e só então apaga o original.
     */
    fun transfer(src: File, destDir: File, move: Boolean, name: String = src.name, progress: (Long, Long) -> Unit): File {
        if (!src.exists()) throw IOException("O item não existe mais")
        val srcPath = src.absolutePath
        val destPath = destDir.absolutePath
        if (destPath == srcPath || destPath.startsWith("$srcPath/")) throw IOException("Não dá pra colocar uma pasta dentro dela mesma")
        if (src.parentFile?.absolutePath == destPath && move && name == src.name) throw IOException("O item já está nessa pasta")
        if (!destDir.exists() && !destDir.mkdirs()) throw IOException("Não consegui criar a pasta de destino")

        val target = uniqueTarget(File(destDir, name))
        if (move && src.renameTo(target)) return target // mesma memória: instantâneo

        val total = sizeOf(src)
        val avail = destDir.usableSpace.takeIf { it > 0 } ?: Long.MAX_VALUE
        if (total > avail) throw IOException("Sem espaço no destino: precisa de ${fmt(total)}, tem ${fmt(avail)}")

        var done = 0L
        val buf = ByteArray(1024 * 1024)
        fun copy(s: File, t: File) {
            if (s.isDirectory) {
                if (!t.exists() && !t.mkdirs()) throw IOException("Não consegui criar ${t.name}")
                s.listFiles()?.forEach { copy(it, File(t, it.name)) }
            } else {
                s.inputStream().use { input ->
                    t.outputStream().use { out ->
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            progress(done, total)
                        }
                        out.fd.sync()
                    }
                }
            }
            t.setLastModified(s.lastModified())
        }
        try {
            copy(src, target)
        } catch (e: Exception) {
            target.deleteRecursively() // não deixa cópia pela metade
            throw if (e is IOException) e else IOException(e.message ?: "Erro ao copiar")
        }
        if (sizeOf(target) != total) {
            target.deleteRecursively()
            throw IOException("A cópia não bateu com o original; nada foi apagado")
        }
        if (move) {
            src.deleteRecursively()
            if (src.exists()) throw IOException("Copiado, mas não consegui apagar o original")
        }
        return target
    }

    /** Lista de arquivos (até [limit]) para avisar a Galeria das mudanças. */
    fun listForMediaScan(f: File, limit: Int = 3000): List<String> {
        val out = ArrayList<String>()
        fun walk(x: File) {
            if (out.size >= limit) return
            if (x.isDirectory) x.listFiles()?.forEach { walk(it) } else out.add(x.absolutePath)
        }
        walk(f)
        return out
    }

    private val NAME_DATE = Regex("(?<![0-9])(20[0-9]{2})[-_.]?([01][0-9])[-_.]?([0-3][0-9])(?:[-_ T.]?([0-2][0-9])[-_.]?([0-5][0-9])[-_.]?([0-5][0-9]))?")

    /** Data de captura: lida do nome (IMG_20231105_221133, VID-20240101-WA0001…) ou, senão, a data de modificação. */
    fun captureTime(name: String, modified: Long): Long {
        val m = NAME_DATE.find(name) ?: return modified
        val (y, mo, d) = Triple(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        if (mo !in 1..12 || d !in 1..31) return modified
        val c = Calendar.getInstance()
        c.clear()
        c.set(y, mo - 1, d, m.groupValues[4].toIntOrNull() ?: 0, m.groupValues[5].toIntOrNull() ?: 0, m.groupValues[6].toIntOrNull() ?: 0)
        return c.timeInMillis
    }

    fun cleanPrefix(p: String) = p.trim().replace('/', '-').replace(Regex("\\s+"), " ")

    /**
     * Novos nomes para um lote: PREFIXO_001_2024-11-05.ext, numerados pela data de captura (mais antigo = 001).
     * Recebe (nome, dataDeModificação) e devolve os índices na ordem final com o nome novo.
     */
    fun planNames(files: List<Pair<String, Long>>, prefix: String, withDate: Boolean): List<Pair<Int, String>> {
        val pre = cleanPrefix(prefix)
        val order = files.indices.sortedWith(compareBy({ captureTime(files[it].first, files[it].second) }, { files[it].first }))
        val w = maxOf(3, files.size.toString().length)
        val fmt = SimpleDateFormat("yyyy-MM-dd", PT_BR)
        return order.mapIndexed { n, i ->
            val (name, mod) = files[i]
            val ext = extOf(name)
            val sb = StringBuilder(pre).append('_').append((n + 1).toString().padStart(w, '0'))
            if (withDate) sb.append('_').append(fmt.format(Date(captureTime(name, mod))))
            if (ext.isNotEmpty()) sb.append('.').append(ext)
            i to sb.toString()
        }
    }
}
