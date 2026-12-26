package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** test16: load / state / handoff of the in-app backing preview (does not start an AudioTrack) */
class AccPreviewTest {
    private fun pcm(samples: Int): java.io.File = java.io.File.createTempFile("acc", ".pcm").apply {
        deleteOnExit(); writeBytes(ByteArray(samples * 2) { (it % 7).toByte() })
    }

    @Test fun loadStateAndHandoff() {
        AccPreview.unload()
        assertNull(AccPreview.state())
        val f = pcm(AccPreview.SR * 2)          // 2 s
        assertTrue(AccPreview.load(f))
        assertTrue(AccPreview.loaded)
        val s = AccPreview.state()!!
        assertEquals(2000, s.lenMs); assertEquals(0, s.posMs); assertFalse(s.playing)
        assertTrue(AccPreview.load(f))          // the same file is not reloaded
        assertNull(AccPreview.handoff(f.path))   // not playing → not handed to the injected process to continue
        assertFalse(AccPreview.loaded)
        assertNull(AccPreview.state())
    }

    @Test fun volAndLoopCarryToNewLoad() {
        AccPreview.unload()
        AccPreview.vol = 1.3f; AccPreview.looping = true
        assertTrue(AccPreview.load(pcm(480)))
        assertEquals(10, AccPreview.state()!!.lenMs)
        AccPreview.unload(); AccPreview.vol = 1f; AccPreview.looping = false
    }
}
