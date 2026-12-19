package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The download page names every file the app imports, and the pieces it leads to are joined again */
class ModelLinksTest {
    private val page = File("src/main/assets/model-links.md").readText()
    private val links = page.lines().filter { it.startsWith("http") }

    @Test fun everyImportableFileIsOnThePage() = assertEquals(emptyList<String>(),
        (listOf(ModelStore.HUBERT, ModelStore.RMVPE, ModelStore.FCPE, SpeakerEmbedder.MODEL, QnnPack.AAR_NAME) + AlkoveStore.FILES).filter { f -> links.none { f in it } })

    @Test fun linksCanBePasted() = assertEquals(emptyList<String>(), links.filter { !Regex("https://[!-~]+").matches(it) })

    @Test fun linkedPiecesAreComplete() {
        val names = links.filter { "?name=" in it }.map { it.substringAfter("?name=") }
        // the last piece is the small one
        val last = names.groupBy { it.dropLast(2) }.values.map { it.max() }
        val g = Pieces.group(names.shuffled(), { it }, { if (it in last) 5L else 16L })
        assertEquals(setOf(ModelStore.HUBERT, ModelStore.RMVPE), g.keys)
        assertEquals(names, g.getValue(ModelStore.HUBERT)!! + g.getValue(ModelStore.RMVPE)!!)
    }

    @Test fun missingPiecesAreNoticed() {
        fun ok(vararg f: Pair<String, Long>) = Pieces.group(f.toList(), { it.first }, { it.second }).values.single() != null
        assertTrue(ok("tts__vits.onnx.p00" to 16L, "tts__vits.onnx.p01" to 3L))
        assertTrue(ok("a.onnx.p01 (1)" to 3L, "a.onnx.p00.bin" to 16L, "a.onnx (2).p00" to 16L))
        assertTrue(!ok("a.onnx.p00" to 16L, "a.onnx.p02" to 3L))   // middle
        assertTrue(!ok("a.onnx.p01" to 16L, "a.onnx.p02" to 3L))   // first
        assertTrue(!ok("a.onnx.p00" to 16L, "a.onnx.p01" to 16L))  // last
        assertTrue(!ok("a.onnx.p00" to 16L, "a.onnx.p01" to 9L, "a.onnx.p02" to 3L))   // broken download
        assertEquals(0, Pieces.group(listOf("my.p40.pth", "a.onnx", "b.zip"), { it }, { 1L }).size)
    }
}
