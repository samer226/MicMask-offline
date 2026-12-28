package com.taocrypt.micmask

/** A button that switches between two voices, beside push to talk (both through [KeyTalk] and KeyTalkService) */
object VoiceKey {
    /** Buttons left for it: push to talk keeps its own while it is in use */
    fun free(pttKey: Int, pttInUse: Boolean): List<Int> = listOf(1, 2, 3).filter { !pttInUse || it != pttKey }

    /** Which voice a press goes to: 0 = [a], 1 = [b]; null = two voices aren't chosen */
    fun next(current: String, a: String, b: String): Int? = if (a.isEmpty() || b.isEmpty()) null else if (current == a) 1 else 0

    /** Both features on one service; push to talk goes first */
    class Buttons(talk: (Boolean) -> Unit, switch: () -> Unit) {
        private val ptt = KeyTalk(talk)
        private val voice = KeyTalk { down -> if (down) switch() }
        fun press(code: Int, down: Boolean, pttKey: Int, pttOn: Boolean, voiceKey: Int, voiceOn: Boolean) =
            ptt.press(code, down, pttKey, pttOn) || voice.press(code, down, voiceKey, voiceOn)
        fun letGo() { ptt.letGo(); voice.letGo() }
    }
}
