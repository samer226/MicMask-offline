package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** test19: mixer "SFX" page: tab / view values, SFX list mapping (grouping, sound packs only, floating window display switch), empty state, highlight */
class ConsoleSfxTest {
    private fun snd(pack: String, name: String, bytes: Long = 0): SoundBoard.Sound {
        val f = File.createTempFile("csfx", ".pcm").apply { deleteOnExit(); if (bytes > 0) writeBytes(ByteArray(bytes.toInt())) }
        return SoundBoard.Sound(pack, name, f)
    }
    private val sounds = listOf(snd("效果包", "大笑", 48000L * 2 * 3), snd("本地", "歌"), snd("主播常用", "叮"), snd("效果包", "鼓掌"), snd("主播常用", "哇"))

    @Test fun pageAndView() {
        assertEquals(0, ConsoleSfx.page(0)); assertEquals(1, ConsoleSfx.page(1)); assertEquals(2, ConsoleSfx.page(2))
        assertEquals(0, ConsoleSfx.page(3)); assertEquals(0, ConsoleSfx.page(-1))
        assertEquals(ConsoleSfx.VIEW_GRID, ConsoleSfx.view(0)); assertEquals(ConsoleSfx.VIEW_LIST, ConsoleSfx.view(1)); assertEquals(ConsoleSfx.VIEW_GRID, ConsoleSfx.view(7))
        assertEquals(ConsoleSfx.VIEW_LIST, ConsoleSfx.nextView(ConsoleSfx.VIEW_GRID)); assertEquals(ConsoleSfx.VIEW_GRID, ConsoleSfx.nextView(ConsoleSfx.VIEW_LIST))
        // key name shared with the old master / backing tabs: cm_page
        assertEquals("cm_page", ConsoleSfx.PAGE_KEY)
    }

    @Test fun sectionsGroupedSkipLocal() {
        val secs = ConsoleSfx.sections(sounds, playing = "主播常用/叮", packsOff = emptySet(), hideOff = true)
        assertEquals(listOf("效果包", "主播常用"), secs.map { it.pack })
        assertTrue(secs[0].preset); assertFalse(secs[1].preset)
        assertEquals(listOf("大笑", "鼓掌"), secs[0].entries.map { it.name })
        assertEquals(listOf("叮", "哇"), secs[1].entries.map { it.name })
        assertEquals("0:03", secs[0].entries[0].dur)
        assertTrue(secs[1].entries[0].playing); assertFalse(secs[1].entries[1].playing)
        assertTrue(secs.flatMap { it.entries }.none { it.id.startsWith("本地/") })
    }

    @Test fun packsOffOnlyInFloat() {
        val off = setOf("主播常用")
        assertEquals(listOf("效果包"), ConsoleSfx.sections(sounds, null, off, hideOff = true).map { it.pack })
        assertEquals(listOf("效果包", "主播常用"), ConsoleSfx.sections(sounds, null, off, hideOff = false).map { it.pack })
    }

    @Test fun emptyStates() {
        assertEquals(ConsoleSfx.Empty.NO_SOUNDS, ConsoleSfx.empty(emptyList(), emptySet(), true))
        assertEquals(ConsoleSfx.Empty.NO_SOUNDS, ConsoleSfx.empty(listOf(snd("本地", "歌")), emptySet(), true))
        assertEquals(ConsoleSfx.Empty.ALL_HIDDEN, ConsoleSfx.empty(sounds, setOf("效果包", "主播常用"), true))
        assertEquals(ConsoleSfx.Empty.NONE, ConsoleSfx.empty(sounds, setOf("效果包", "主播常用"), false))
        assertEquals(ConsoleSfx.Empty.NONE, ConsoleSfx.empty(sounds, emptySet(), true))
    }

    @Test fun signatureAndQuick() {
        val a = ConsoleSfx.signature(sounds, emptySet(), ConsoleSfx.VIEW_GRID)
        assertEquals(a, ConsoleSfx.signature(sounds, emptySet(), ConsoleSfx.VIEW_GRID))
        assertNotEquals(a, ConsoleSfx.signature(sounds, emptySet(), ConsoleSfx.VIEW_LIST))
        assertNotEquals(a, ConsoleSfx.signature(sounds, setOf("主播常用"), ConsoleSfx.VIEW_GRID))
        assertNotEquals(a, ConsoleSfx.signature(sounds.dropLast(1), emptySet(), ConsoleSfx.VIEW_GRID))
        // local audio changes do not affect the SFX page
        assertEquals(a, ConsoleSfx.signature(sounds.filter { it.pack != "本地" }, emptySet(), ConsoleSfx.VIEW_GRID))
        assertTrue(ConsoleSfx.quickOn(sounds, "效果包/大笑"))
        assertFalse(ConsoleSfx.quickOn(sounds, null))
        assertFalse(ConsoleSfx.quickOn(sounds, "本地/歌"))
    }
}
