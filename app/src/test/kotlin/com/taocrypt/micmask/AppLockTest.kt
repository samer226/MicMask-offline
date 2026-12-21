package com.taocrypt.micmask

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockTest {
    @Test fun aNewProcessIsLockedAndOnlyALongAbsenceLocksAgain() {
        assertTrue("new process", AppLock.locked(-1, 5_000))
        assertFalse("in sight", AppLock.locked(0, 5_000))
        assertFalse("back within the grace time", AppLock.locked(1_000, 1_000 + AppLock.GRACE_MS))
        assertTrue("away too long", AppLock.locked(1_000, 1_001 + AppLock.GRACE_MS))
    }
}
