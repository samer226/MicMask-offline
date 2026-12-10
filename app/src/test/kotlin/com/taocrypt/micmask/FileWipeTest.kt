package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** Privacy wipe helper: deletes nested files, keeps the folder and the [keep] file, never follows a symlink out of the folder */
class FileWipeTest {
    @Test fun deletesNestedKeepsFolderAndKeepFile() {
        val d = Files.createTempDirectory("wipe").toFile()
        val keep = d.resolve("current.log").apply { writeText("k") }
        d.resolve("a.wav").writeText("a")
        d.resolve("sub/b.wav").apply { parentFile.mkdirs(); writeText("b") }
        assertEquals(2, deleteContents(d, keep))
        assertTrue(d.isDirectory && keep.isFile)
        assertEquals(listOf("current.log"), d.list()!!.toList())
        d.deleteRecursively()
    }

    @Test fun missingFolderIsZero() {
        assertEquals(0, deleteContents(Files.createTempDirectory("wipe").toFile().resolve("nope")))
    }

    @Test fun symlinkedFolderIsNotFollowed() {
        val outside = Files.createTempDirectory("outside").toFile().apply { resolve("x.wav").writeText("x") }
        val d = Files.createTempDirectory("wipe").toFile()
        val link = runCatching { Files.createSymbolicLink(d.toPath().resolve("link"), outside.toPath()) }.getOrNull() ?: return   // no symlink rights (Windows)
        deleteContents(d)
        assertFalse(Files.exists(link, java.nio.file.LinkOption.NOFOLLOW_LINKS))
        assertTrue(outside.resolve("x.wav").isFile)
        d.deleteRecursively(); outside.deleteRecursively()
    }
}
