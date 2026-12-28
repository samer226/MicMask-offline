package com.taocrypt.micmask

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/** Push to talk with a button of the phone or of a wired headset: which presses are ours. [talk] = the button went down or up */
class KeyTalk(private val talk: (Boolean) -> Unit) {
    private var held = 0

    /** True = keep the press to ourselves: the volume stays as it is, the headset button doesn't hang up. [on] = push to talk is waiting for [key] right now */
    fun press(code: Int, down: Boolean, key: Int, on: Boolean): Boolean {
        if (down) {
            if (held != 0) return code == held   // a held button repeats
            if (!on || code !in codes(key)) return false
            held = code; talk(true); return true
        }
        if (held == 0 || code != held) return false
        held = 0; talk(false); return true   // ours to the end, even if push to talk was switched off meanwhile
    }

    /** The release may never arrive (screen off, service switched off): close the microphone now */
    fun letGo() { if (held != 0) { held = 0; talk(false) } }

    companion object {
        /** 1 volume down, 2 volume up, 3 the button of a wired headset */
        fun codes(key: Int): Set<Int> = when (key) {
            1 -> setOf(KeyEvent.KEYCODE_VOLUME_DOWN)
            2 -> setOf(KeyEvent.KEYCODE_VOLUME_UP)
            3 -> setOf(KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE)
            else -> emptySet()
        }
    }
}

/**
 * The only way to notice a button while another app is in front. Asks for button presses and nothing else (key_talk_config.xml): no window content, no events,
 * so it can't see what is on the screen. Presses are neither stored nor logged.
 */
class KeyTalkService : AccessibilityService() {
    private val keys = VoiceKey.Buttons({ down -> MainViewModel.current?.talk(down) }, { MainViewModel.current?.switchVoiceKey() })
    private val screenOff = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { keys.letGo() } }
    private var listening = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (!listening) { registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF)); listening = true }
        MainViewModel.current?.refreshKeyTalk()
    }

    override fun onKeyEvent(e: KeyEvent): Boolean {
        val st = MainViewModel.current?.state?.value
        return keys.press(e.keyCode, e.action == KeyEvent.ACTION_DOWN, st?.pttKey ?: 0, st != null && (st.ptt || st.sendLater) && st.liveOn,
            st?.voiceKey ?: 0, st != null && st.liveOn && st.liveMode <= 1)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() { keys.letGo() }
    override fun onDestroy() { keys.letGo(); if (listening) unregisterReceiver(screenOff); super.onDestroy() }
}
