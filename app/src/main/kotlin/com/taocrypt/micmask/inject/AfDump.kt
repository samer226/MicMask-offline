package com.taocrypt.micmask.inject

/**
 * test19: parse the effect chains of record threads (Input thread) in `dumpsys media.audio_flinger`: which effects each session has (name / UUID / TYPE / enabled),
 * and the thread's input device. Used to check whether 'captured backing sent to mic sounds bad' is because the system attached AEC / NS / AGC preprocessing to the target recording app's session.
 * The output format differs slightly between Android versions; parsed loosely by keywords here, unrecognized lines are skipped. Pure Kotlin (JVM unit test AfDumpTest).
 */
object AfDump {
    class Effect(val name: String, val uuid: String, val type: String, val enabled: Boolean?) {
        /** Classify by TYPE (or name): AEC / NS / AGC / other */
        val kind: String get() = when {
            type.equals(TYPE_AEC, true) || name.contains("echo", true) -> "AEC"
            type.equals(TYPE_NS, true) || name.contains("noise", true) -> "NS"
            type.equals(TYPE_AGC, true) || name.contains("gain", true) -> "AGC"
            else -> "?"
        }
        override fun toString() = "$name[$kind ${if (enabled == null) "?" else if (enabled) "on" else "off"} uuid=$uuid]"
    }
    class Session(val session: Int, val device: String, val effects: List<Effect>)

    /** android.media.audiofx.AudioEffect.EFFECT_TYPE_AEC / NS / AGC (public constants as strings) */
    const val TYPE_AEC = "7b491460-8d4d-11e0-bd61-0002a5d5c51b"
    const val TYPE_NS = "58b4b260-8e06-11e0-aa8e-0002a5d5c51b"
    const val TYPE_AGC = "0a8abfe0-654c-11e0-ba26-0002a5d5c51b"

    private val SESSION_RE = Regex("""\(session\s+(\d+)\)|effects for session\s+(\d+)|Effect Chain .*?session\s*[:=]?\s*(\d+)""", RegexOption.IGNORE_CASE)
    private val UUID_RE = Regex("""[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}""")

    /** Parse only Input thread sections (effects in playback threads are ignored); returns session → info (same session merged) */
    fun parse(text: String): Map<Int, Session> {
        val out = LinkedHashMap<Int, Session>()
        var inInput = false
        var device = ""
        var sess = -1
        var effs = ArrayList<Effect>()
        // fields of the current effect
        var name: String? = null; var uuid = ""; var type = ""; var enabled: Boolean? = null; var inEffect = false
        var enIdx = -1; var enCol = -1
        fun flushEffect() {
            if (inEffect && sess >= 0) effs += Effect(name ?: "?", uuid, type, enabled)
            inEffect = false; name = null; uuid = ""; type = ""; enabled = null; enIdx = -1
        }
        fun flushSession() {
            flushEffect()
            if (sess >= 0) {
                val prev = out[sess]
                out[sess] = Session(sess, device.ifEmpty { prev?.device.orEmpty() }, (prev?.effects ?: emptyList()) + effs)
            }
            sess = -1; effs = ArrayList()
        }
        for (raw in text.lines()) {
            val l = raw.trim()
            if (l.isEmpty()) continue
            if (raw.startsWith("Output thread") || raw.startsWith("Input thread") || raw.startsWith("MMAP")) {
                flushSession()
                inInput = raw.startsWith("Input thread"); device = ""
                continue
            }
            if (!inInput) continue
            if (l.startsWith("Input device:", true) || l.startsWith("Input devices:", true)) {
                device = l.substringAfter(':').trim(); continue
            }
            val sm = SESSION_RE.find(l)
            if (sm != null && (l.startsWith("Effect Chain", true) || l.contains("effects for session", true))) {
                val n = sm.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.toIntOrNull() ?: continue
                if (n != sess) { flushSession(); sess = n }
                continue
            }
            if (l.startsWith("Effect ID", true)) { flushEffect(); inEffect = true; continue }
            if (!inEffect) continue
            if (enIdx == -2) {
                // line below the header = values: Session State Registered Enabled Suspended
                val t = l.split(Regex("\\s+"))
                enabled = t.getOrNull(enCol)?.let { v -> when (v.lowercase()) { "y", "yes", "1", "true" -> true; "n", "no", "0", "false" -> false; else -> null } }
                enIdx = -1; continue
            }
            if (l.contains("Enabled") && l.contains("Session")) {
                enCol = l.trimEnd(':').split(Regex("\\s+")).indexOf("Enabled"); enIdx = -2; continue
            }
            when {
                l.startsWith("- UUID:", true) -> uuid = UUID_RE.find(l)?.value.orEmpty()
                l.startsWith("- TYPE:", true) -> type = UUID_RE.find(l)?.value.orEmpty()
                l.startsWith("- name:", true) -> name = l.substringAfter(':').trim()
            }
        }
        flushSession()
        return out
    }

    /** One log line: session, source, device, effects */
    fun describe(s: Session?, session: Int, source: Int, pkg: String): String =
        "$pkg session=$session source=${sourceName(source)} device=${s?.device?.ifEmpty { "?" } ?: "?"} effects=${s?.effects?.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "none (or not listed by dumpsys)"}"

    fun sourceName(src: Int): String = when (src) {
        0 -> "DEFAULT"; 1 -> "MIC"; 5 -> "CAMCORDER"; 6 -> "VOICE_RECOGNITION"; 7 -> "VOICE_COMMUNICATION"; 9 -> "UNPROCESSED"; 10 -> "VOICE_PERFORMANCE"
        else -> src.toString()
    }
}
