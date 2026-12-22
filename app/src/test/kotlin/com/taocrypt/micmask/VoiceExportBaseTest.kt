package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** round7 (item 5): files chosen by pitch algorithm when a voice is exported with "Include the base models" */
class VoiceExportBaseTest {
    private val H = "hubert_dyn8.onnx"; private val R = "rmvpe_q8.onnx"; private val F = "fcpe_q8.onnx"
    private fun pick(fcpe: Boolean, have: Set<String>) = VoiceExportBase.pick(fcpe, { it in have }, H, R, F)

    @Test fun rmvpeOnlyHubertRmvpe() {
        val p = pick(false, setOf(H, R, F))
        assertEquals(listOf(H, R), p.names)
        assertFalse(p.fcpeMissing)
    }

    @Test fun fcpeAddsFcpeKeepsRmvpe() {
        val p = pick(true, setOf(H, R, F))
        assertEquals(listOf(H, F, R), p.names)
        assertFalse(p.fcpeMissing)
    }

    @Test fun fcpeSelectedButNotDownloaded() {
        val p = pick(true, setOf(H, R))
        assertEquals(listOf(H, R), p.names)
        assertTrue(p.fcpeMissing)
    }

    @Test fun missingBaseFilesSkipped() {
        assertEquals(listOf(F), pick(true, setOf(F)).names)
        assertEquals(emptyList<String>(), pick(false, emptySet()).names)
    }
}
