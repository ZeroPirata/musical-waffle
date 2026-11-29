package com.limpa.a54

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class FileOpsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(parent: File, name: String, content: String) =
        File(parent, name).apply { parentFile?.mkdirs(); writeText(content) }

    @Test fun tailReturnsLast25Lines() {
        val f = file(tmp.root, "app.log", (1..1000).joinToString("\n") { "linha $it" } + "\n")
        val lines = FileOps.tailLines(f, 25).split("\n")
        assertEquals(25, lines.size)
        assertEquals("linha 976", lines.first())
        assertEquals("linha 1000", lines.last())
    }

    @Test fun tailOfHugeFileSkipsPartialFirstLine() {
        val f = file(tmp.root, "big.txt", (1..20000).joinToString("\n") { "x".repeat(20) + it })
        val lines = FileOps.tailLines(f, 25).split("\n")
        assertEquals(25, lines.size)
        assertTrue(lines.last().endsWith("20000"))
    }

    @Test fun tailShortFile() {
        assertEquals("a\nb", FileOps.tailLines(file(tmp.root, "s.txt", "a\r\nb\r\n")))
    }

    @Test fun textDetection() {
        assertTrue(FileOps.isTextLike(file(tmp.root, "x.log", "oi")))
        assertTrue(FileOps.isTextLike(file(tmp.root, "semextensao", "texto puro\naqui")))
        val bin = File(tmp.root, "dado.bin").apply { writeBytes(byteArrayOf(0, 1, 2, 3, 0, 5)) }
        assertFalse(FileOps.isTextLike(bin))
        assertFalse(FileOps.isTextLike(file(tmp.root, "foto.jpg", "fake")))
    }

    @Test fun uniqueTargetAddsNumber() {
        file(tmp.root, "IMG.jpg", "1")
        file(tmp.root, "IMG (1).jpg", "2")
        assertEquals("IMG (2).jpg", FileOps.uniqueTarget(File(tmp.root, "IMG.jpg")).name)
    }

    @Test fun renameWorksAndRejectsBadNames() {
        val f = file(tmp.root, "20231105_221133_feio.mp4", "v")
        val t = FileOps.rename(f, "Viagem praia 2023.mp4")
        assertTrue(t.exists()); assertFalse(f.exists())
        try { FileOps.rename(t, "a/b"); fail() } catch (e: IOException) {}
        file(tmp.root, "outro.mp4", "x")
        try { FileOps.rename(t, "outro.mp4"); fail() } catch (e: IOException) {}
    }

    @Test fun copyFolderKeepsOriginal() {
        val src = File(tmp.root, "src/Fotos")
        file(src, "a.jpg", "aaaa"); file(src, "sub/b.jpg", "bb")
        val dest = tmp.newFolder("sd")
        val t = FileOps.transfer(src, dest, move = false) { _, _ -> }
        assertTrue(File(src, "a.jpg").exists())
        assertEquals("bb", File(t, "sub/b.jpg").readText())
        assertEquals(6, FileOps.sizeOf(t))
    }

    @Test fun moveFile() {
        val f = file(tmp.root, "in/v.mp4", "video")
        val dest = tmp.newFolder("sd2")
        val t = FileOps.transfer(f, dest, move = true) { _, _ -> }
        assertFalse(f.exists())
        assertEquals("video", t.readText())
    }

    @Test fun cannotMoveFolderIntoItself() {
        val d = File(tmp.root, "pasta").apply { mkdirs() }
        file(d, "x.txt", "1")
        try { FileOps.transfer(d, File(d, "dentro"), move = true) { _, _ -> }; fail() } catch (e: IOException) {}
        assertTrue(File(d, "x.txt").exists())
    }

    @Test fun scanTreeUpdatesOnMoveAndRename() {
        val root = tmp.newFolder("storage")
        file(root, "DCIM/Camera/a.mp4", "1234567890")
        file(root, ".escondida/b.bin", "12345")
        file(root, "Download/c.apk", "123")
        val res = ScanResult()
        val node = DirNode(root.absolutePath, "Memória interna", null)
        res.roots.add(node); res.dirIndex[node.path] = node
        res.walk(root, node)
        assertEquals(18L, node.size)
        assertEquals(3, node.count)

        // renomear arquivo
        val a = File(root, "DCIM/Camera/a.mp4")
        val renamed = FileOps.rename(a, "Viagem.mp4")
        res.removePath(a.absolutePath); res.addPath(renamed.absolutePath)
        assertEquals(18L, node.size)
        assertEquals(1, res.live().count { it.name == "Viagem.mp4" })
        assertEquals(10L, res.dirIndex[File(root, "DCIM").absolutePath]!!.size)

        // mover pasta para uma pasta nova (que ainda não estava na árvore)
        val dest = File(root, "Guardados/Novos").apply { mkdirs() }
        val moved = FileOps.transfer(File(root, ".escondida"), dest, move = true) { _, _ -> }
        res.removePath(File(root, ".escondida").absolutePath); res.addPath(moved.absolutePath)
        assertEquals(18L, node.size)
        assertEquals(5L, res.dirIndex[File(root, "Guardados").absolutePath]!!.size)
        assertEquals(3, res.live().size)

        // grupos de lixo enxergam o APK
        assertTrue(res.junkGroups().first { it.title.startsWith("Instaladores") }.items.isNotEmpty())
    }

    @Test fun saveAndLoadKeepsTheWholeAnalysis() {
        val root = tmp.newFolder("vol")
        val big = "x".repeat(300_000)
        file(root, "DCIM/Camera/a.mp4", big)
        file(root, "DCIM/Camera/b.mp4", big)
        file(root, ".oculta/x.bin", "123")
        File(root, "Vazia").mkdirs()
        val res = ScanResult.scan(listOf("Memória interna" to root)) {}
        res.scanTime = 1234L
        res.removePath(File(root, ".oculta/x.bin").absolutePath) // excluídos não voltam
        val f = File(tmp.root, "scan.bin")
        res.save(f)
        val back = ScanResult.load(f)!!
        assertEquals(1234L, back.scanTime)
        assertEquals(res.roots[0].size, back.roots[0].size)
        assertEquals(600_000L, back.roots[0].size)
        assertEquals(2, back.live().size)
        assertTrue(back.dirIndex.containsKey(File(root, "Vazia").absolutePath))
        assertEquals(File(root, "DCIM/Camera/a.mp4").absolutePath, back.fileIndex[File(root, "DCIM/Camera/a.mp4").absolutePath]!!.path)
        assertEquals(2, back.dupGroups.single().size) // duplicados preservados
    }

    @Test fun loadOfMissingOrCorruptFileIsNull() {
        assertEquals(null, ScanResult.load(File(tmp.root, "nao-existe.bin")))
        val bad = file(tmp.root, "ruim.bin", "lixo")
        assertEquals(null, ScanResult.load(bad))
    }

    @Test fun captureTimeFromCameraNames() {
        val c = java.util.Calendar.getInstance()
        c.timeInMillis = FileOps.captureTime("20231105_221133.mp4", 0)
        assertEquals(2023, c.get(java.util.Calendar.YEAR)); assertEquals(10, c.get(java.util.Calendar.MONTH)); assertEquals(22, c.get(java.util.Calendar.HOUR_OF_DAY))
        c.timeInMillis = FileOps.captureTime("IMG-20240214-WA0003.jpg", 0)
        assertEquals(2024, c.get(java.util.Calendar.YEAR)); assertEquals(1, c.get(java.util.Calendar.MONTH)); assertEquals(14, c.get(java.util.Calendar.DAY_OF_MONTH))
        assertEquals(777L, FileOps.captureTime("foto_sem_data.jpg", 777L))
        assertEquals(555L, FileOps.captureTime("f85c0a25-ae97-4ccd-96c9.jpg", 555L))
    }

    @Test fun planNamesNumbersByCaptureDate() {
        val plan = FileOps.planNames(listOf(
            "20231105_221502.mp4" to 0L,   // 2º
            "20231105_221133.mp4" to 0L,   // 1º
            "IMG_20231106_010000.jpg" to 0L, // 3º
        ), "Show Banda", withDate = true)
        assertEquals(listOf(1, 0, 2), plan.map { it.first })
        assertEquals(listOf("Show Banda_001_2023-11-05.mp4", "Show Banda_002_2023-11-05.mp4", "Show Banda_003_2023-11-06.jpg"), plan.map { it.second })
        val noDate = FileOps.planNames(listOf("a.jpg" to 1L, "b.png" to 2L), " Viagem/2024 ", withDate = false)
        assertEquals(listOf("Viagem-2024_001.jpg", "Viagem-2024_002.png"), noDate.map { it.second })
    }

    @Test fun transferWithNewNameIntoNewFolder() {
        val f = file(tmp.root, "DCIM/20231105_221133.mp4", "video")
        val dest = File(tmp.root, "Shows/Banda")
        val t = FileOps.transfer(f, dest, move = true, name = "Banda_001_2023-11-05.mp4") { _, _ -> }
        assertEquals(File(dest, "Banda_001_2023-11-05.mp4"), t)
        assertFalse(f.exists()); assertEquals("video", t.readText())
        // renomear na mesma pasta também funciona
        val t2 = FileOps.transfer(t, dest, move = true, name = "Outro.mp4") { _, _ -> }
        assertEquals("Outro.mp4", t2.name)
    }
}
