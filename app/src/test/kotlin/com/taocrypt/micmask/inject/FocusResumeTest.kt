package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** test20: "Keep backing track from being interrupted" takes effect early (preset / restore bookkeeping, learned recording apps) and trigger conditions of the fallback auto resume */
class FocusResumeTest {
    private val aweme = "com.ss.android.ugc.aweme"
    private val qq = "com.tencent.mobileqq"
    private val music = "com.netease.cloudmusic"

    @Test fun presetBeforeMicOpen() {
        val l = FocusLedger()
        // nobody recording, still change the built-in / learned / specified targets first
        val pre = l.presetPkgs(listOf(qq, "com.android.phone"))
        assertTrue(aweme in pre); assertTrue(qq in pre); assertFalse("排除电话", "com.android.phone" in pre)
        var p = l.plan(true, emptyList(), 0, pre)
        assertEquals(setOf(aweme, qq), p.set.toSet())
        assertTrue(l.applied(aweme, "default", 0)); l.applied(qq, "allow", 0)
        // while in effect: preset packages are not restored for "no recording for over 15 s"
        p = l.plan(true, emptyList(), FocusRules.GRACE_MS * 10, pre)
        assertTrue(p.empty)
        // switch off / voice changer stopped / capture switched away (active = false) → preset ones are also restored to original values
        p = l.plan(false, emptyList(), FocusRules.GRACE_MS * 11, pre)
        assertEquals(listOf(aweme to "default", qq to "allow"), p.restore)
        p.restore.forEach { l.restored(it.first) }
        assertTrue(l.orig.isEmpty())
        // learned recording apps are kept (take effect early next time)
        assertTrue(aweme in l.learned && qq in l.learned)
    }

    @Test fun learnedFromRecordingAndPersist() {
        val l = FocusLedger()
        val wx = "com.tencent.mm"
        var p = l.plan(true, listOf(wx), 0, l.presetPkgs(emptyList()))
        assertTrue(wx in p.set)
        assertTrue("新学到", l.applied(wx, "default", 0))
        assertFalse("已学过", l.applied(wx, "default", 1))
        // when the recorder is not in the preset it is still restored after the 15 s grace, but the learned list stays
        l.applied(aweme, "default", 0)
        p = l.plan(true, emptyList(), FocusRules.GRACE_MS + 2, emptyList())
        assertEquals(setOf(wx, aweme), p.restore.map { it.first }.toSet())
        // next time: learned ones go into the preset
        val txt = l.serializeLearned()
        val n = FocusLedger(); assertEquals(2, n.loadLearned(txt + "\nbad pkg\n\n"))
        assertTrue(wx in n.presetPkgs(emptyList()))
        // unrestored records on disk also count as learned when merged
        val k = FocusLedger(); k.merge("com.tencent.mobileqq\tallow\n")
        assertTrue(qq in k.learned)
        // upper limit
        val c = FocusLedger(); for (i in 0 until FocusRules.MAX_LEARNED + 5) c.learn("com.x.app$i")
        assertEquals(FocusRules.MAX_LEARNED, c.learned.size); assertFalse("com.x.app0" in c.learned)
        assertFalse(c.learn("com.android.dialer"))
    }

    @Test fun resumeOnlyInWindowAfterMicOpenAndWasPlaying() {
        val w = ResumeWatch(3000)
        val ex = setOf(aweme)
        // playing, target has not opened the mic
        assertTrue(w.step(true, 0, 0, 0, setOf(music), emptySet(), ex).isEmpty())
        // target opens the mic (recording count 0→1), already paused at the same moment
        assertEquals(listOf(music), w.step(true, 500, 1, 0, emptySet(), setOf(music), ex))
        assertEquals(setOf(music), w.candidates)
        // the same mic opening does not trigger twice
        assertTrue(w.step(true, 1000, 1, 0, emptySet(), setOf(music), ex).isEmpty())
    }

    @Test fun resumeByModeAndWindowLimit() {
        val w = ResumeWatch(3000)
        w.step(true, 0, 0, 0, setOf(music), emptySet(), emptySet())
        // audio mode 0 → 3 = mic opened; still playing within the window
        assertTrue(w.step(true, 500, 0, 3, setOf(music), emptySet(), emptySet()).isEmpty())
        // paused only after 3 s → ignore
        assertTrue(w.step(true, 3600, 0, 3, emptySet(), setOf(music), emptySet()).isEmpty())
        // paused within the window → resume (another mic opening)
        val v = ResumeWatch(3000)
        v.step(true, 0, 0, 0, setOf(music), emptySet(), emptySet())
        v.step(true, 500, 0, 2, setOf(music), emptySet(), emptySet())
        assertEquals(listOf(music), v.step(true, 3400, 0, 2, emptySet(), setOf(music), emptySet()))
    }

    @Test fun noResumeForManualPauseOrNotPlayingOrDisabled() {
        // the user paused it (target did not open the mic)
        val w = ResumeWatch()
        w.step(true, 0, 0, 0, setOf(music), emptySet(), emptySet())
        assertTrue(w.step(true, 500, 0, 0, emptySet(), setOf(music), emptySet()).isEmpty())
        assertTrue(w.step(true, 1000, 0, 0, emptySet(), setOf(music), emptySet()).isEmpty())
        // was already paused before the mic opened
        val a = ResumeWatch()
        a.step(true, 0, 0, 0, emptySet(), setOf(music), emptySet())
        assertTrue(a.step(true, 500, 1, 0, emptySet(), setOf(music), emptySet()).isEmpty())
        // players of the target itself (the side opening the mic) do not count
        val b = ResumeWatch()
        b.step(true, 0, 0, 0, setOf(aweme), emptySet(), emptySet())
        assertTrue(b.step(true, 500, 1, 0, emptySet(), setOf(aweme), setOf(aweme)).isEmpty())
        // switch off / not capturing
        val c = ResumeWatch()
        c.step(false, 0, 0, 0, setOf(music), emptySet(), emptySet())
        assertTrue(c.step(false, 500, 1, 0, emptySet(), setOf(music), emptySet()).isEmpty())
        // another stream while already recording (1→2) does not count as opening the mic
        val d = ResumeWatch()
        d.step(true, 0, 1, 0, setOf(music), emptySet(), emptySet())
        assertTrue(d.step(true, 500, 2, 0, emptySet(), setOf(music), emptySet()).isEmpty())
    }
}
