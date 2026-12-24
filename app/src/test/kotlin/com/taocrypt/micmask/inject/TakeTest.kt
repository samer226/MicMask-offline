package com.taocrypt.micmask.inject

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TakeTest {
    /** As MicInjector.takeStop does it */
    private fun all(t: Take): ShortArray { val out = java.io.ByteArrayOutputStream(); while (true) { val p = t.read(out.size() / 2); if (p.isEmpty()) break; assertTrue("fits into one transaction", p.size <= Take.PART * 2); out.write(p) }
        return ShortArray(out.size() / 2).also { java.nio.ByteBuffer.wrap(out.toByteArray()).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) } }

    @Test fun aSentenceComesBackWhole() {
        val said = ShortArray(Take.PART * 2 + 481) { (it * 31 % 65536 - 32768).toShort() }
        val t = Take(said.size + 1000)
        said.toList().chunked(480).forEach { t.feed(it.toShortArray(), it.size) }
        assertArrayEquals(said, all(t))
    }

    @Test fun nothingIsRecordedAfterTheEndOrBeyondTheLimit() {
        val t = Take(1000); repeat(5) { t.feed(ShortArray(480) { 7 }, 480) }
        assertEquals(1000, all(t).size)
        val u = Take(1000); u.feed(ShortArray(480), 480); u.read(0); u.feed(ShortArray(480), 480)
        assertEquals(480, u.size)
    }

    @Test fun nothingSaidIsEmpty() = assertEquals(0, all(Take(1000)).size)
}
