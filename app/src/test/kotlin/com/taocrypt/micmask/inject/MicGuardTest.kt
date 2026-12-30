package com.taocrypt.micmask.inject

import com.taocrypt.micmask.inject.MicGuard.State.*
import org.junit.Assert.*
import org.junit.Test

/** Kill switch "Never my real voice": the rules on a phone made of maps, which answers like Android's `cmd appops` */
class MicGuardTest {
    private class Phone {
        val uid = HashMap<GuardApp, String>(); val pkg = HashMap<GuardApp, String>()
        val installed = HashSet<GuardApp>()
        var file: String? = null
        /** Everything that changed something, in order */
        val log = ArrayList<String>()
        var refuse = false; var refusePkg = false; var hideUid = false; var broken = false
        var fileAtFirstSet: String? = null

        fun mode(a: GuardApp) = uid[a] ?: pkg[a] ?: "allow"
        fun hears(a: GuardApp) = mode(a) != "ignore" && mode(a) != "deny"
        fun sh(c: String): String {
            if (broken) return "ERR no shell"
            if (c.startsWith("rm -f ${MicGuardRules.FILE}")) { file = null; log += "file removed"; return "" }
            if (c.startsWith("[ -d ")) {
                file = Regex("'([^']+)'").findAll(c.substringAfter("printf '%s\\n' ")).joinToString("\n") { it.groupValues[1] } + "\n"; log += "file"
                return ""
            }
            return c.split("; ").joinToString("") { one(it.trim()) }
        }
        fun one(c: String): String {
            if (c.startsWith("echo ")) return c.removePrefix("echo ") + "\n"
            if (c.startsWith("cat ")) return file.orEmpty()
            val m = Regex("""cmd appops (get|set) --user (\d+) (--uid )?(\S+) RECORD_AUDIO ?([a-z0-9]*) 2>&1""").matchEntire(c) ?: error("unexpected command: $c")
            val a = GuardApp(m.groupValues[4], m.groupValues[2].toInt()); val mode = m.groupValues[5]
            if (a !in installed) return "Error: No UID for ${a.pkg} in user ${a.user}\n"
            if (m.groupValues[1] == "get") {
                val u = uid[a]?.takeIf { !hideUid }?.let { "Uid mode: RECORD_AUDIO: ${name(it)}\n" }.orEmpty()
                val p = pkg[a]?.let { "RECORD_AUDIO: ${name(it)}; time=+1m3s ago; duration=+2s\n" }.orEmpty()
                return (u + p).ifEmpty { "No operations.\nDefault mode: allow\n" }
            }
            if (fileAtFirstSet == null) fileAtFirstSet = file ?: "none"
            if (refuse || refusePkg && m.groupValues[3].isEmpty()) return ""
            if (m.groupValues[3].isNotEmpty()) { if (mode == "allow") uid.remove(a) else uid[a] = mode } else { if (mode == "allow") pkg.remove(a) else pkg[a] = mode }
            log += "${a.pkg} ${if (m.groupValues[3].isNotEmpty()) "uid" else "pkg"} $mode"
            return ""
        }
        private fun name(m: String) = if (m.all { it.isDigit() }) "mode=$m" else m
    }

    private val wa = GuardApp("com.whatsapp", 0)
    private val tg = GuardApp("org.telegram.messenger", 0)
    private val clone = GuardApp("com.whatsapp", 999)
    private fun phone(vararg a: GuardApp) = Phone().apply { installed += a }

    @Test fun parsesWhatAndroidPrints() {
        assertEquals(OpModes("foreground", "allow"), MicGuardRules.parse("Uid mode: RECORD_AUDIO: foreground\nRECORD_AUDIO: allow; time=+2h ago; duration=+3s"))
        assertEquals(OpModes("foreground", "allow"), MicGuardRules.parse("Uid mode: RECORD_AUDIO: foreground"))
        assertEquals(OpModes(null, "ignore"), MicGuardRules.parse("RECORD_AUDIO: ignore; rejectTime=+5m ago"))
        assertEquals(OpModes(null, "allow"), MicGuardRules.parse("No operations.\nDefault mode: allow"))
        assertEquals(OpModes(null, "allow"), MicGuardRules.parse("No operations."))
        assertEquals("a mode without a name is set by its number", OpModes(null, "5"), MicGuardRules.parse("RECORD_AUDIO: mode=5; time=+1s ago"))
        assertTrue(OpModes("ignore", "allow").silent)
        assertFalse("the uid mode wins", OpModes("foreground", "ignore").silent)
        for (bad in listOf("", "ERR no shell", "Error: No UID for com.whatsapp in user 0", "java.lang.SecurityException: Shell does not have permission", "Unknown operation string: X",
            "RECORD_AUDIO_HOTWORD: allow", "RECORD_AUDIO: rubbish")) assertNull(bad, MicGuardRules.parse(bad))
    }

    @Test fun phoneAndEmergencyAppsAreNeverTouched() {
        val spec = listOf("com.android.phone", "com.google.android.dialer", "com.android.server.telecom", "com.samsung.android.incallui", "com.android.emergency", "com.google.android.apps.safetyhub",
            "com.sec.android.app.safetyassistance", "com.oneplus.sos", "com.android.systemui", "com.taocrypt.micmask", "bad;rm -rf", "com.whatsapp").joinToString(",") { "$it@0" }
        assertEquals(listOf(wa), MicGuardRules.apps(spec))
        assertEquals("also not from the file", setOf(wa), MicGuardRules.load("com.android.phone 0 - allow\ncom.whatsapp 0 foreground allow\nrubbish\ncom.x;reboot 0 - allow\ncom.y 0 - allow;reboot").keys)
        assertEquals(listOf(wa, clone), MicGuardRules.apps("com.whatsapp@0,com.whatsapp@999,com.whatsapp"))
    }

    @Test fun uidModeForeground() {
        val p = phone(wa).apply { uid[wa] = "foreground" }
        val g = MicGuard(p::sh)
        assertEquals(mapOf(wa to SILENT), g.apply(listOf(wa), emptySet()))
        assertEquals("ignore", p.uid[wa]); assertNull("the package mode wouldn't count", p.pkg[wa])
        assertEquals("the original is on disk before anything changes", "com.whatsapp 0 foreground allow", p.fileAtFirstSet!!.trim())
        assertEquals(mapOf(wa to OPEN), g.apply(listOf(wa), setOf(wa)))
        assertEquals("foreground", p.uid[wa])
        assertEquals(mapOf(wa to SILENT), g.apply(listOf(wa), emptySet()))
        assertTrue("switched off", g.apply(emptyList(), emptySet()).isEmpty())
        assertEquals("foreground", p.uid[wa]); assertNull(p.file); assertEquals("", g.notes)
    }

    @Test fun packageModeAndNeverSet() {
        val p = phone(wa, tg).apply { pkg[tg] = "foreground" }
        val g = MicGuard(p::sh)
        assertEquals(mapOf(wa to SILENT, tg to SILENT), g.apply(listOf(wa, tg), emptySet()))
        assertEquals("ignore", p.pkg[wa]); assertNull(p.uid[wa]); assertEquals("ignore", p.pkg[tg])
        g.apply(emptyList(), emptySet())
        assertNull("never set = Android's default again, not the mode called default", p.pkg[wa]); assertEquals("foreground", p.pkg[tg]); assertNull(p.file)
    }

    @Test fun packageModeThatDoesNotWorkFallsBackToTheUid() {
        val p = phone(wa).apply { refusePkg = true }
        val g = MicGuard(p::sh)
        assertEquals(mapOf(wa to SILENT), g.apply(listOf(wa), emptySet()))
        assertEquals("ignore", p.uid[wa])
        g.apply(emptyList(), emptySet())
        assertTrue(p.hears(wa)); assertNull(p.uid[wa]); assertNull(p.file)
    }

    @Test fun onlyWhatWasReadBackCountsAsProtected() {
        val p = phone(wa).apply { uid[wa] = "foreground"; refuse = true }
        val g = MicGuard(p::sh)
        assertEquals("the phone ignores the command", mapOf(wa to FAILED), g.apply(listOf(wa), emptySet()))
        p.refuse = false; p.broken = true
        assertEquals("no shell", mapOf(wa to FAILED), g.apply(listOf(wa), emptySet()))
        p.broken = false
        assertEquals(mapOf(wa to SILENT, tg to GONE), g.apply(listOf(wa, tg), emptySet()))
        p.refuse = true
        assertEquals("the microphone couldn't be given back", mapOf(wa to STUCK), g.apply(emptyList(), emptySet()))
        assertNotNull("so it stays noted for the next try", p.file)
        p.refuse = false
        assertTrue(g.apply(emptyList(), emptySet()).isEmpty()); assertEquals("foreground", p.uid[wa]); assertNull(p.file)
    }

    @Test fun crashAndRestart() {
        val p = phone(wa).apply { uid[wa] = "foreground" }
        MicGuard(p::sh).apply(listOf(wa), emptySet())
        // a new process: silent already, and the original must not become `ignore`
        val g = MicGuard(p::sh)
        assertEquals(mapOf(wa to SILENT), g.apply(listOf(wa), emptySet()))
        assertEquals("com.whatsapp 0 foreground allow", g.notes)
        // the file is lost, the app has a copy
        p.file = null
        assertEquals(mapOf(wa to SILENT), MicGuard(p::sh).apply(listOf(wa), emptySet(), "com.whatsapp 0 foreground allow"))
        assertEquals("com.whatsapp 0 foreground allow", p.file!!.trim())
        // MicMask was uninstalled while it was on and installed again: nothing is wanted, the file is still there
        assertTrue(MicGuard(p::sh).apply(emptyList(), emptySet()).isEmpty())
        assertEquals("foreground", p.uid[wa]); assertNull(p.file)
    }

    @Test fun androidOrTheUserChangesThePermission() {
        val p = phone(wa).apply { uid[wa] = "ignore" }   // no microphone permission yet
        val g = MicGuard(p::sh)
        assertEquals(mapOf(wa to SILENT), g.apply(listOf(wa), emptySet()))
        assertEquals(mapOf(wa to NO_PERMISSION), g.apply(listOf(wa), setOf(wa)))
        p.uid[wa] = "foreground"   // granted meanwhile, or synchronized after a restart
        assertEquals(mapOf(wa to SILENT), g.apply(listOf(wa), emptySet()))
        assertEquals("ignore", p.uid[wa]); assertEquals("com.whatsapp 0 foreground allow", g.notes)
        g.apply(emptyList(), emptySet()); assertEquals("foreground", p.uid[wa])
    }

    @Test fun removedAppGetsItsMicrophoneBackAndClonesAreSeparate() {
        val p = phone(wa, tg, clone).apply { uid[wa] = "foreground"; uid[tg] = "foreground"; uid[clone] = "foreground" }
        val g = MicGuard(p::sh)
        g.apply(listOf(wa, tg, clone), emptySet())
        assertEquals(mapOf(tg to SILENT, clone to SILENT), g.apply(listOf(tg, clone), emptySet()))
        assertTrue(p.hears(wa)); assertFalse(p.hears(clone)); assertFalse(p.hears(tg)); assertFalse(wa.pkg + " 0" in p.file!!)
        p.installed -= tg   // uninstalled, then switched off
        assertTrue(g.apply(emptyList(), emptySet()).isEmpty()); assertTrue(p.hears(clone)); assertNull(p.file)
    }

    @Test fun passesThroughBinder() {
        val m = mapOf(wa to OPEN, clone to FAILED)
        assertEquals(m, MicGuard.decode(MicGuard.encode(m)))
        assertTrue(MicGuard.decode("").isEmpty())
    }

    @Test fun realMicrophones() {
        for (t in listOf(15, 3, 7, 22, 26, 11)) assertTrue(MicGuardRules.realMic(t))
        for (t in listOf(25, 0, null)) assertFalse(MicGuardRules.realMic(t))
    }

    /** The shell that waits for the injection process to die; its commands run in the phone when [die] is called */
    private class Dog(val phone: Phone, val script: String) : Process() {
        var told = false; var closed = false
        private val out = object : java.io.OutputStream() { override fun write(b: Int) { told = true }; override fun close() { closed = true } }
        override fun getOutputStream() = out
        override fun getInputStream(): java.io.InputStream = java.io.ByteArrayInputStream(ByteArray(0))
        override fun getErrorStream(): java.io.InputStream = java.io.ByteArrayInputStream(ByteArray(0))
        override fun waitFor() = 0
        override fun exitValue(): Int = if (told) 0 else throw IllegalThreadStateException()
        override fun destroy() {}
        fun die() { if (!told) script.substringAfter("{ ").substringBefore("; }").split("; ").forEach { phone.one(it) } }
    }

    private fun until(what: String, ok: () -> Boolean) { val t = System.nanoTime(); while (!ok()) { if (System.nanoTime() - t > 5_000_000_000L) fail(what); Thread.sleep(10) } }

    @Test fun orderAtStartAndStop() {
        val p = phone(wa, tg).apply { uid[wa] = "foreground"; uid[tg] = "foreground" }
        val dogs = ArrayList<Dog>(); var feed: Set<GuardApp>? = emptySet()
        val h = MicGuardHost(p::sh, { s -> p.log += "dead man's switch"; Dog(p, s).also { dogs += it } }, { _, _ -> }, { feed })
        assertEquals(mapOf(wa to SILENT, tg to SILENT), h.config("com.whatsapp@0,org.telegram.messenger@0", ""))
        assertTrue(dogs.isEmpty()); p.log.clear()
        h.up(); Thread.sleep(300)
        assertTrue("started, but nothing is fed yet", p.log.isEmpty())
        feed = setOf(wa)
        until("fed → open") { wa in h.open }
        assertEquals(listOf("dead man's switch", "com.whatsapp uid foreground"), p.log.toList())
        assertFalse("the voice changer doesn't reach this one", p.hears(tg))
        feed = null; p.log.clear(); Thread.sleep(300)
        assertTrue("the injection is being replaced: no change", p.log.isEmpty() && p.hears(wa))
        h.config("com.whatsapp@0,org.telegram.messenger@0", h.notes)
        assertTrue("the app's regular check changes nothing either", p.log.isEmpty() && dogs.size == 1)
        // the injection goes: silent before down() returns, only then is the switch disarmed
        h.down("stop")
        assertFalse(p.hears(wa)); assertTrue(h.open.isEmpty()); assertTrue(dogs.single().told)
        feed = setOf(wa); Thread.sleep(300)
        assertFalse("and it stays silent until the injection is up again", p.hears(wa))
        h.up(); until("up again") { p.hears(wa) }
        feed = emptySet(); until("on the real microphone or no target any more") { !p.hears(wa) }
    }

    @Test fun injectionProcessDies() {
        val p = phone(wa).apply { uid[wa] = "foreground" }
        val dogs = ArrayList<Dog>()
        val h = MicGuardHost(p::sh, { s -> Dog(p, s).also { dogs += it } }, { _, _ -> }, { setOf(wa) })
        h.config("com.whatsapp@0", ""); h.up(); until("open") { p.hears(wa) }
        dogs.last().die()
        assertFalse(p.hears(wa))
        // the app takes over, later the user switches it off
        val app = MicGuard(p::sh)
        assertEquals(mapOf(wa to SILENT), app.apply(listOf(wa), emptySet()))
        app.apply(emptyList(), emptySet())
        assertEquals("foreground", p.uid[wa]); assertNull(p.file)
    }

    @Test fun switchedOffOrChangedWhileTheVoiceChangerRuns() {
        val p = phone(wa, tg).apply { uid[wa] = "foreground" }
        val h = MicGuardHost(p::sh, { null }, { _, _ -> }, { setOf(wa) })
        h.up()
        assertEquals("chosen in the middle of a call: stays open, silent afterwards", mapOf(wa to OPEN), h.config("com.whatsapp@0", ""))
        h.down("stop"); assertFalse(p.hears(wa))
        h.up(); until("open") { p.hears(wa) }
        assertTrue(h.config("", h.notes).isEmpty()); assertTrue(p.hears(wa)); assertNull(p.file)
        h.down("stop"); assertTrue("switched off: Android's own setting counts again", p.hears(wa))
    }
}
