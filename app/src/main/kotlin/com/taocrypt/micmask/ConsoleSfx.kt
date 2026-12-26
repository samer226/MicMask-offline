package com.taocrypt.micmask

/**
 * test19: pure rules for the mixer 'SFX' page (third tab of the mixer floating window; since test20 the in-app mixer card no longer has a 'Sound Pack' section)
 * (no Android API and no tr() calls, JVM unit test ConsoleSfxTest).
 *
 * No new data source: it is [UiState.sounds] of the Sound Pack feature ([SoundBoard.list], files/sounds/<group>/), only the 'Sound Pack' section
 * (groups other than 'Local'; local audio does not count as a Sound Pack). Tap an item = [MainViewModel.playSound] (same as tapping a sound in the main voice changing floating window or "Send to mic" on the app's Sound Pack page:
 * sent into the microphone, the one being sent is highlighted, tap it again to stop).
 *
 * Persistence (Prefs.main): current floating window tab cm_page (0 Main / 1 Backing track / 2 SFX), card / list cm_sfx_view (shared by floating window and app card),
 * 'Sound Pack' section expanded in the app card cm_sfx_open.
 */
object ConsoleSfx {
    const val PAGE_MAIN = 0
    const val PAGE_ACC = 1
    const val PAGE_SFX = 2
    const val PAGE_KEY = "cm_page"
    const val VIEW_KEY = "cm_sfx_view"
    /** test19 expanded state of the 'Sound Pack' section in the app card; unused since test20 removed the section */
    const val OPEN_KEY = "cm_sfx_open"
    const val VIEW_GRID = 0
    const val VIEW_LIST = 1
    /** items per row in the floating window card view */
    const val GRID_COLS = 3

    /** stored tab value → valid tab (old versions only had 0 / 1, out of range goes back to Main) */
    fun page(raw: Int): Int = if (raw in PAGE_MAIN..PAGE_SFX) raw else PAGE_MAIN
    fun view(raw: Int): Int = if (raw == VIEW_LIST) VIEW_LIST else VIEW_GRID
    fun nextView(v: Int): Int = if (view(v) == VIEW_GRID) VIEW_LIST else VIEW_GRID

    class Entry(val id: String, val name: String, val dur: String, val playing: Boolean)
    /** [preset] = preset SFX group (directory "效果包", shown in the UI as "Preset SFX") */
    class Section(val pack: String, val preset: Boolean, val entries: List<Entry>)

    enum class Empty { NONE, NO_SOUNDS, ALL_HIDDEN }

    fun isSfx(s: SoundBoard.Sound) = s.pack != SfxGroups.LOCAL

    fun dur(ms: Long): String { val d = (ms / 1000).coerceAtLeast(0); return "%d:%02d".format(d / 60, d % 60) }

    /**
     * Sounds grouped (keeping their order in [sounds]). [hideOff] = floating window: groups with 'show in floating window' turned off on the Sound Pack page (packsOff) are not listed,
     * same as the main voice changing floating window; the app card lists all (same as the app's Sound Pack page).
     */
    fun sections(sounds: List<SoundBoard.Sound>, playing: String?, packsOff: Set<String>, hideOff: Boolean): List<Section> =
        sounds.filter { isSfx(it) && !(hideOff && it.pack in packsOff) }.groupBy { it.pack }.map { (pack, list) ->
            Section(pack, pack == SfxGroups.FX, list.map { Entry(it.id, it.name, dur(it.durMs), it.id == playing) })
        }

    /** empty state: no sounds at all → guide to import; some exist but their groups are all hidden from the floating window → hint to enable (only [hideOff]) */
    fun empty(sounds: List<SoundBoard.Sound>, packsOff: Set<String>, hideOff: Boolean): Empty {
        val all = sounds.filter(::isSfx)
        return when {
            all.isEmpty() -> Empty.NO_SOUNDS
            hideOff && all.all { it.pack in packsOff } -> Empty.ALL_HIDDEN
            else -> Empty.NONE
        }
    }

    /** rebuild the floating window items only when the list changes (highlight drawn separately, no rebuild) */
    fun signature(sounds: List<SoundBoard.Sound>, packsOff: Set<String>, view: Int): String =
        sounds.filter(::isSfx).joinToString(",") { it.id } + "|" + packsOff.sorted().joinToString(",") + "|" + view(view)

    /** a sound is being sent to mic (test19 used it to highlight the 'Sound Pack' quick key; test20 removed that key from the quick row, the check is kept) */
    fun quickOn(sounds: List<SoundBoard.Sound>, playing: String?): Boolean = playing != null && sounds.any { it.id == playing && isSfx(it) }
}
