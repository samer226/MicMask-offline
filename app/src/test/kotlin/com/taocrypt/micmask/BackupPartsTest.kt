package com.taocrypt.micmask

import com.taocrypt.micmask.backup.BackupCodec
import com.taocrypt.micmask.backup.BackupFolder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files

class BackupPartsTest {
    private val prefs = mapOf("micmask" to mapOf<String, Any?>("ai_gain" to 1f, "user_presets_1" to "[]", "mic_presets" to "[]", "mic_in" to "1,2", "backup_tree" to "content://x"), "live" to mapOf<String, Any?>("vcfg:a" to "x", "voice" to "a"))

    private fun pack(parts: Set<String>, roots: Collection<String> = emptyList(), files: List<BackupCodec.FileItem> = emptyList()): BackupCodec.Unpacked {
        val o = ByteArrayOutputStream(); BackupCodec.pack(o, "2", 1, 1L, "x", prefs, files, roots, parts)
        val d = Files.createTempDirectory("parts").toFile()
        return BackupCodec.unpack(ByteArrayInputStream(o.toByteArray()), d).also { d.deleteRecursively() }
    }

    @Test fun eachHalfOnlyHoldsItsOwnSettings() {
        val s = pack(setOf(BackupCodec.SETTINGS)); assertEquals(setOf(BackupCodec.SETTINGS), s.manifest.parts)
        assertEquals(setOf("ai_gain", "mic_in"), s.prefs.getValue("micmask").keys); assertEquals(setOf("voice"), s.prefs.getValue("live").keys)
        val p = pack(setOf(BackupCodec.PRESETS)); assertEquals(setOf("user_presets_1", "mic_presets"), p.prefs.getValue("micmask").keys); assertEquals(setOf("vcfg:a"), p.prefs.getValue("live").keys)
        assertTrue(pack(emptySet()).prefs.values.all { it.isEmpty() })
    }

    @Test fun theVoiceprintStaysOutUnlessItsFolderIsAskedFor() {
        val f = Files.createTempFile("vp", ".bin").toFile().apply { writeBytes(ByteArray(8)) }
        val item = listOf(BackupCodec.FileItem("voiceprint", "voiceprint.bin", f))
        assertTrue("voiceprint" !in pack(setOf(BackupCodec.SETTINGS), listOf("sounds"), item).manifest.roots)
        assertEquals(1, pack(setOf(BackupCodec.SETTINGS), listOf("voiceprint"), item).manifest.roots.getValue("voiceprint").files); f.delete()
    }

    @Test fun sectionsPickTheClosestName() {
        fun of(k: String, f: String = "micmask") = BackupCodec.Section.of(f, k)
        assertEquals(BackupCodec.Section.SOUND, of("ai_mic")); assertEquals(BackupCodec.Section.SOUND, of("ai_dn_in")); assertEquals(BackupCodec.Section.AI, of("ai_gain"))
        assertEquals(BackupCodec.Section.VOICE, of("fx")); assertEquals(BackupCodec.Section.SPEECH, of("ttsSpeed")); assertEquals(BackupCodec.Section.LOOK, of("glass", "ui")); assertEquals(null, of("voice"))
    }

    @Test fun onlyOurOldBackupsAreRemoved() {
        val ours = (1..7).map { "MicMask-settings-2026121$it-120000.zip" }
        assertEquals(listOf(ours[1], ours[0]), BackupFolder.obsolete(ours.shuffled(java.util.Random(1)) + listOf("MicMask-presets-20200101-000000.zip", "MicMask-settings-mine.zip", "photo.jpg"), "settings"))
        assertTrue(BackupFolder.obsolete(ours.take(5), "settings").isEmpty())
    }

    @Test fun recordingsComeBackFromTheirWavFile() {
        val pcm = ByteArray(1000) { it.toByte() }; val i = ByteArrayInputStream(BackupFolder.wavHeader(pcm.size, SoundBoard.SR) + pcm)
        assertTrue(BackupFolder.pcmOf(i)); assertArrayEquals(pcm, i.readBytes())
        assertFalse(BackupFolder.pcmOf(ByteArrayInputStream(BackupFolder.wavHeader(10, 16000) + pcm))); assertFalse(BackupFolder.pcmOf(ByteArrayInputStream(ByteArray(20))))
    }
}
