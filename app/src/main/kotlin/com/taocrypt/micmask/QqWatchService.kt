package com.taocrypt.micmask

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File

/**
 * Watches QQ and automatically plays out the pending voice message when QQ enters recording state.
 *
 * ## Why accessibility is required
 *
 * Without root there is no API to query "who is using the microphone right now", nor to get another App's internal state.
 * An accessibility service is the **only** legitimate way to sense "QQ is recording" without extra user action
 * (`CAPTURE_AUDIO_OUTPUT` is a signature permission, and `AudioPlaybackCapture` excludes voice).
 *
 * ## ⚠️ Why poll instead of only listening to events (lesson learned from testing)
 *
 * The first version only subscribed to `TYPE_WINDOW_STATE_CHANGED / TYPE_WINDOW_CONTENT_CHANGED`.
 * Testing showed: events arrive when entering a chat, but **no event at all after the record button is pressed** —
 * QQ's recording panel is a custom-drawn View that neither changes the accessibility node tree nor sends events.
 * So it now **actively polls** `rootInActiveWindow`: every 400 ms while QQ is in the foreground,
 * dropping to 3 s when it is not, to save power. The event callback is kept (it can wake things up early), but the criterion only trusts the poll result.
 *
 * ## ⚠️ "Hold to talk" cannot be the criterion
 *
 * Testing showed that once QQ switches to voice input mode, "hold to talk" is shown **all the time** (even before pressing).
 * Using it as the criterion would play the audio as soon as the user switches to voice mode, before recording starts, and it would be finished by the time the button is really pressed.
 * So only text that "appears only after pressing" is used (see `RECORD_HINTS`); `IDLE_HINTS` is for logging only.
 *
 * ## Diagnostic switch
 *
 * Put `qq_dump.txt` (content `1`) in the external directory and this service will write the text read from the QQ UI into logcat,
 * to confirm what the current QQ version actually exposes and which criterion to use:
 *
 * ```
 * adb shell "echo -n 1 > /sdcard/Android/data/com.taocrypt.micmask/files/qq_dump.txt"
 * adb logcat -s MicMask:* | grep "QqWatch"
 * ```
 *
 * ## Permission
 *
 * This service must be enabled manually in system "Settings → Accessibility"; the App cannot grant it silently.
 */
class QqWatchService : AccessibilityService() {

    companion object {
        private const val TAG = "QqWatch"
        private const val QQ = "com.tencent.mobileqq"

        /** Poll interval while QQ is in the foreground; the recording panel sends no events, so polling is the only way */
        private const val POLL_FAST_MS = 400L
        /** Poll interval while QQ is not in the foreground (saves power) */
        private const val POLL_SLOW_MS = 3000L
        /** Do not trigger again within the same recording */
        private const val COOLDOWN_MS = 4000L
        /** Dump throttle */
        private const val DUMP_THROTTLE_MS = 1200L

        /**
         * Text that "appears only after pressing" = actually recording. Any hit triggers playout.
         *
         * These are wordings seen across versions/skins; keeping extra ones does no harm (better to over-match).
         */
        private val RECORD_HINTS = listOf(
            "松开 发送", "松开,发送", "松开发送", "松手发送", "松开结束",
            "手指上滑", "上滑取消", "取消发送", "正在录音", "录音中",
        )

        /**
         * Text that exists merely from "switching to voice input mode" — **must not trigger**,
         * used only to tell "pressed / not pressed" apart in the log.
         */
        private val IDLE_HINTS = listOf(
            "按住说话", "按住 说话", "点击录音", "开始录音", "按住变声",
        )

        @Volatile
        var running = false
            private set
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastTrigger = 0L
    private var lastHint = ""
    private var lastDump = 0L
    private var dumpCheckedAt = 0L
    private var dumpOn = false

    private val poll = object : Runnable {
        override fun run() {
            val delay = try {
                tick()
            } catch (t: Throwable) {
                L.w("$TAG poll error: ${t.message}")
                POLL_SLOW_MS
            }
            handler.postDelayed(this, delay)
        }
    }

    override fun onServiceConnected() {
        L.init(applicationContext)
        I18n.init(applicationContext)
        super.onServiceConnected()
        running = true
        // The service may have been started by the system on its own (the App process was already reclaimed),
        // in which case pendingFile is empty → the persisted state must be read back here.
        VoiceSender.bind(this)
        L.i("$TAG accessibility service connected armed=${VoiceSender.armed} pending=${VoiceSender.pendingFile?.name}")
        handler.post(poll)
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacks(poll)
        super.onDestroy()
    }

    override fun onInterrupt() {}

    /** The event callback is only used to "check once in passing", not as the sole criterion (QQ sends no events while recording) */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg == QQ) handler.post { runCatching { tick() } }
    }

    /** Check the current screen once; returns the next poll interval */
    private fun tick(): Long {
        val root = rootInActiveWindow
        if (root == null) return POLL_SLOW_MS
        val isQq = root.packageName?.toString() == QQ
        if (!isQq) return POLL_SLOW_MS

        val texts = ArrayList<String>()
        collectTexts(root, texts, 0)

        if (dumpWanted()) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastDump > DUMP_THROTTLE_MS) {
                lastDump = now
                L.i("$TAG DUMP n=${texts.size} :: ${texts.take(40).joinToString(" | ")}")
                L.i(
                    "$TAG DUMP hit=${matchHint(texts)} idle=${IDLE_HINTS.any { h -> texts.any { it.contains(h) } }} " +
                        "armed=${VoiceSender.armed} pending=${VoiceSender.pendingFile?.name}"
                )
            }
        }

        if (VoiceSender.armed && VoiceSender.pendingFile != null) {
            val hit = matchHint(texts)
            if (hit != null) {
                val now = SystemClock.elapsedRealtime()
                if (!(hit == lastHint && now - lastTrigger < COOLDOWN_MS)) {
                    lastHint = hit
                    lastTrigger = now
                    L.i("$TAG detected QQ recording state (hit '$hit') → auto playout")
                    VoiceSender.playNow(this)
                }
            }
        }
        return POLL_FAST_MS
    }

    private fun matchHint(texts: List<String>): String? {
        for (t in texts) for (h in RECORD_HINTS) if (t.contains(h)) return h
        return null
    }

    /** Whether `qq_dump.txt` in the external directory contains 1 (the disk is re-read only every 2 s) */
    private fun dumpWanted(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now - dumpCheckedAt > 2000L) {
            dumpCheckedAt = now
            dumpOn = runCatching {
                File(getExternalFilesDir(null), "qq_dump.txt").let { it.exists() && it.readText().trim() == "1" }
            }.getOrDefault(false)
        }
        return dumpOn
    }

    private fun collectTexts(node: AccessibilityNodeInfo?, out: ArrayList<String>, depth: Int) {
        if (node == null || depth > 12 || out.size > 400) return
        node.text?.toString()?.let { if (it.isNotBlank()) out.add(it) }
        node.contentDescription?.toString()?.let { if (it.isNotBlank()) out.add(it) }
        for (i in 0 until node.childCount) {
            collectTexts(node.getChild(i), out, depth + 1)
        }
    }
}
