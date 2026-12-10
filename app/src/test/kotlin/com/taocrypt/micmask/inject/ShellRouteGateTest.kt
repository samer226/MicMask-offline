package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellRouteGateTest {
    private class Mem(var v: String? = null) : ShellRouteGate.Store {
        var writes = 0
        override fun get(): String? = v
        override fun set(v: String?) { this.v = v; writes++ }
    }

    private val fp = "HUAWEI/ADY-AL10/HWADY:12/HUAWEIADY-AL10/102.0.0.200C00:user/release-keys"
    private fun k(mode: String, ver: Int = 181, dev: String = fp) = ShellRouteGate.key(dev, mode, ver)

    @Test
    fun recognisesServiceError() {
        assertTrue(ShellRouteGate.isRoutingErr("当前 ROM 的 shell 没有 MODIFY_AUDIO_ROUTING 权限"))
        assertTrue(ShellRouteGate.isRoutingErr("启动失败：当前 ROM 的 shell 没有 MODIFY_AUDIO_ROUTING 权限"))
        assertFalse(ShellRouteGate.isRoutingErr(null))
        assertFalse(ShellRouteGate.isRoutingErr("需要 Android 10 及以上"))
        assertFalse(ShellRouteGate.isRoutingErr("服务没有拿到 Context（Shizuku 版本过低？）"))
    }

    @Test
    fun modeString() {
        assertEquals("shizuku", ShellRouteGate.mode(priv = false, root = false, shm = false))
        assertEquals("root", ShellRouteGate.mode(priv = false, root = true, shm = false))
        assertEquals("shizuku+shm", ShellRouteGate.mode(priv = false, root = false, shm = true))
        assertEquals("priv", ShellRouteGate.mode(priv = true, root = true, shm = false))
        assertTrue(ShellRouteGate.gated("shizuku") && ShellRouteGate.gated("root+shm"))
        assertFalse(ShellRouteGate.gated("priv") || ShellRouteGate.gated("priv+shm"))
    }

    @Test
    fun rememberThenBlockSameKey() {
        val s = Mem()
        assertEquals(ShellRouteGate.Check.NONE, ShellRouteGate.check(s, k("shizuku")))
        ShellRouteGate.remember(s, k("shizuku"))
        // tapping start 43 times in a row: blocked directly each time, the record is unchanged
        val w = s.writes
        repeat(43) { assertEquals(ShellRouteGate.Check.BLOCKED, ShellRouteGate.check(s, k("shizuku"))) }
        assertEquals(w, s.writes)
        assertEquals(k("shizuku"), s.v)
    }

    @Test
    fun clearedWhenModeChanges() {
        val s = Mem(k("shizuku"))
        assertEquals(ShellRouteGate.Check.CLEARED, ShellRouteGate.check(s, k("root")))
        assertNull(s.v)
        // switch back to Shizuku: the record is cleared, detect once again (not blocked)
        assertEquals(ShellRouteGate.Check.NONE, ShellRouteGate.check(s, k("shizuku")))
    }

    @Test
    fun clearedWhenInProcessSinkToggled() {
        val s = Mem(k("shizuku"))
        assertEquals(ShellRouteGate.Check.CLEARED, ShellRouteGate.check(s, k("shizuku+shm")))
        assertNull(s.v)
    }

    @Test
    fun clearedAfterAppUpgradeOrRomUpdate() {
        val s = Mem(k("shizuku", ver = 181))
        assertEquals(ShellRouteGate.Check.CLEARED, ShellRouteGate.check(s, k("shizuku", ver = 182)))
        assertNull(s.v)
        s.v = k("shizuku")
        assertEquals(ShellRouteGate.Check.CLEARED, ShellRouteGate.check(s, k("shizuku", dev = fp.replace("102.0.0.200", "102.0.0.210"))))
        assertNull(s.v)
    }

    @Test
    fun privModeNeverBlockedAndClearsStaleRecord() {
        // in case the priv key was recorded (should not happen), system-permission mode does not block either and clears it
        val s = Mem(k("priv"))
        assertEquals(ShellRouteGate.Check.CLEARED, ShellRouteGate.check(s, k("priv")))
        assertNull(s.v)
        s.v = k("shizuku")
        assertEquals(ShellRouteGate.Check.CLEARED, ShellRouteGate.check(s, k("priv")))
    }

    @Test
    fun manualClearAndPipeInDevice() {
        val s = Mem()
        ShellRouteGate.remember(s, k("root", dev = "a|b"))
        assertEquals(ShellRouteGate.Check.BLOCKED, ShellRouteGate.check(s, k("root", dev = "a|b")))
        ShellRouteGate.clear(s)
        assertNull(s.v)
        assertEquals(ShellRouteGate.Check.NONE, ShellRouteGate.check(s, k("root", dev = "a|b")))
    }

    @Test
    fun manualHasSection() {
        // the manual must have the section title for the dialog's "View instructions" jump
        val f = sequenceOf("docs/manual.md", "../docs/manual.md")
            .map { java.io.File(it) }.firstOrNull { it.isFile } ?: return
        assertTrue(f.readText().contains("### " + ShellRouteGate.MANUAL_HEADING))
    }
}
