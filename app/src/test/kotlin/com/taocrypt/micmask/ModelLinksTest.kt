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
        (listOf(ModelStore.HUBERT, ModelStore.RMVPE, ModelStore.FCPE, SpeakerEmbedder.MODEL, QnnPack.AAR_NAME) + AlkoveStore.FILES + Mv2Import.ALL.map { it.name })
            .filter { f -> links.none { f in it } })

    /** A file from another source is only recognised if the page's link ends in the name the import knows */
    @Test fun otherSourcesKeepTheNamesTheImportKnows() {
        assertEquals(emptyList<String>(), ModelStore.ALIASES.keys.filter { a -> links.none { it.endsWith("/$a") } })
        assertEquals((Mv2Import.STREAM + Mv2Import.SPEAKER).toSet(), links.filter { "MeanVC2-ONNX/resolve" in it }.map { Mv2Import.identify(it) }.toSet())
    }

    /** The buttons in the app open the file that the page describes */
    @Test fun theStarterFileIsOnThePage() = assertEquals(1, links.count { it == com.taocrypt.micmask.ui2.AboutLinks.STARTER })

    @Test fun linksCanBePasted() = assertEquals(emptyList<String>(), links.filter { !Regex("https://[!-~]+").matches(it) })

    @Test fun linkedPiecesAreComplete() {
        val names = links.filter { "?name=" in it && ".onnx.p" in it }.map { it.substringAfter("?name=") }
        // the last piece is the small one
        val last = names.groupBy { it.substringBeforeLast(".p") }.values.map { it.max() }
        val g = Pieces.group(names.shuffled(), { it }, { if (it in last) 5L else 16L })
        assertEquals(setOf(ModelStore.HUBERT, ModelStore.RMVPE, "lavasr_v2.int8.onnx", "lavasr_v2.fp16.onnx"), g.keys)
        assertEquals(names.toSet(), g.values.flatMap { it!! }.toSet())
        assertTrue(g.values.all { it == it!!.sorted() })
    }

    @Test fun missingPiecesAreNoticed() {
        fun ok(vararg f: Pair<String, Long>) = Pieces.group(f.toList(), { it.first }, { it.second }).values.single() != null
        assertTrue(ok("tts__vits.onnx.p00" to 16L, "tts__vits.onnx.p01" to 3L))
        assertTrue(ok("a.onnx.p01 (1)" to 3L, "a.onnx.p00.bin" to 16L, "a.onnx (2).p00" to 16L))
        assertTrue(ok("meanvc2__sr__lavasr_v2.int8.onnx.p000" to 16L, "meanvc2__sr__lavasr_v2.int8.onnx.p001" to 3L))
        assertTrue(!ok("a.onnx.p00" to 16L, "a.onnx.p02" to 3L))   // middle
        assertTrue(!ok("a.onnx.p01" to 16L, "a.onnx.p02" to 3L))   // first
        assertTrue(!ok("a.onnx.p00" to 16L, "a.onnx.p01" to 16L))  // last
        assertTrue(!ok("a.onnx.p00" to 16L, "a.onnx.p01" to 9L, "a.onnx.p02" to 3L))   // broken download
        assertEquals(0, Pieces.group(listOf("my.p40.pth", "a.onnx", "b.zip"), { it }, { 1L }).size)
    }
}
