package com.limpa.a54

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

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
    fun transfer(src: File, destDir: File, move: Boolean, progress: (Long, Long) -> Unit): File {
        if (!src.exists()) throw IOException("O item não existe mais")
        val srcPath = src.absolutePath
        val destPath = destDir.absolutePath
        if (destPath == srcPath || destPath.startsWith("$srcPath/")) throw IOException("Não dá pra colocar uma pasta dentro dela mesma")
        if (src.parentFile?.absolutePath == destPath && move) throw IOException("O item já está nessa pasta")
        if (!destDir.exists() && !destDir.mkdirs()) throw IOException("Não consegui criar a pasta de destino")

        val target = uniqueTarget(File(destDir, src.name))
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
}
