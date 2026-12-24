package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.ZipFile

class VoiceWeightTest {
    /** Every type of voice the app can make from a .pth file, from the templates it ships with */
    @Test fun everyVoiceTypeIsRecognised() {
        val want = mapOf("v1_32k" to VoiceWeight.LIGHT, "v1_48k" to VoiceWeight.LIGHT, "v2_32k" to VoiceWeight.MEDIUM, "v1_40k" to VoiceWeight.HEAVY, "v2_40k" to VoiceWeight.HEAVY, "v2_48k" to VoiceWeight.HEAVY)
        val seen = ZipFile("src/main/assets/pthkit.zip").use { z -> z.entries().asSequence().filter { it.name.endsWith(".onnx") }
            .associate { e -> e.name to VoiceWeight.of(ModelCheck.upsampling(ByteBuffer.wrap(z.getInputStream(e).use { it.readBytes() }))) } }
        assertTrue(seen.size >= 12)
        assertEquals(seen.keys.associateWith { want.getValue(it.take(6)) }, seen)
    }

    @Test fun otherFilesHaveNoLabel() {
        assertEquals(null, VoiceWeight.of(ModelCheck.upsampling(ByteBuffer.wrap(ByteArray(5000) { (it * 7).toByte() }))))
        assertEquals("not there", null, VoiceWeight.of(File("no such voice.onnx")))
    }
}
