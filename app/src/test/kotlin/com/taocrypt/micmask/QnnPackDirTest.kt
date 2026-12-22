package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** NPU component download ENOENT: make sure the directory exists before writing the file; if it cannot be created ask the system to rebuild it once; if still failing throw DirUnavailable */
class QnnPackDirTest {
    @Test fun createsMissingDir() {
        val root = Files.createTempDirectory("qnn").toFile()
        val dir = File(root, "files/qnn-2.42.0-V81")
        var recreated = 0
        QnnPack.ensureDir(dir, recreate = { recreated++ })
        assertTrue(dir.isDirectory)
        assertEquals(0, recreated)   // mkdirs succeeds the first time, no rebuild needed
        root.deleteRecursively()
    }

    @Test fun recreateThenRetry() {
        val root = Files.createTempDirectory("qnn").toFile()
        val files = File(root, "files")
        files.writeText("挡路的文件")   // simulate Android/data/<package name>/files being unusable: mkdirs fails
        val dir = File(files, "qnn-2.42.0-V81")
        var recreated = 0
        QnnPack.ensureDir(dir, recreate = { recreated++; files.delete(); files.mkdirs() })   // the system rebuilds the external directory
        assertEquals(1, recreated)
        assertTrue(dir.isDirectory)
        root.deleteRecursively()
    }

    @Test fun failsWithClearMessage() {
        val root = Files.createTempDirectory("qnn").toFile()
        val files = File(root, "files").apply { writeText("x") }
        val dir = File(files, "qnn-2.42.0-V81")
        val logs = mutableListOf<String>()
        try {
            QnnPack.ensureDir(dir, recreate = {}, log = { logs += it }); fail("应抛 DirUnavailable")
        } catch (e: QnnPack.DirUnavailable) {
            assertEquals(false, e.gone)
            assertEquals(dir, e.dir)
            assertEquals("Couldn't create the NPU component folder: ${dir.path} (possibly deleted by a cleaner app, or no permission; restart the app and try again)", e.message)
        }
        assertTrue(logs.isNotEmpty())
        root.deleteRecursively()
    }

    @Test fun dirStateForLog() {
        val s = QnnPack.dirState(File("/nonexistent/qnn"), "mounted")
        assertTrue(s, s.contains(" exists=false") && s.contains("external storage=mounted"))
    }
}
