package micmask.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

class F0HabitsTest {
    /** Overlapping blocks like LiveRvc: 40 frames of window, 20 new per block; a 120 Hz voice with ±4 st melody and unvoiced gaps */
    private fun run(amount: Float, shift: Float = 0f): FloatArray {
        val h = F0Habits()
        val all = FloatArray(3000) { i -> if (i % 50 < 8) 0f else 120f * Math.pow(2.0, 4.0 * sin(i * 0.05) / 12).toFloat() }
        val out = ArrayList<Float>()
        var end = 40
        while (end <= all.size) {
            val win = all.copyOfRange(end - 40, end)
            h.map(win, 20, amount, 200f, 1f, shift)
            if (end > 1500) for (i in 20 until 40) out += win[i]
            end += 20
        }
        return out.toFloatArray()
    }
    private fun st(f: Float) = 12f * (ln(f / 100f) / ln(2f))

    @Test fun movesAverageAndSpreadToTarget() {
        val y = run(1f, shift = 3f).filter { it > 0f }.map { st(it) }
        val mean = y.average().toFloat(); val sd = sqrt(y.map { (it - mean) * (it - mean) }.average()).toFloat()
        // the caller adds the 3 st shift afterwards, so the mapped pitch sits 3 st under the target
        assertEquals(st(200f) - 3f, mean, 0.5f)
        assertTrue("spread squeezed toward 1 st: $sd", sd in 0.6f..1.6f)
    }

    @Test fun offLeavesPitchAndUnvoicedAlone() {
        val x = run(0f)
        assertTrue(x.all { it == 0f || it in 90f..160f })
        assertTrue("unvoiced frames stay 0", run(1f).count { it == 0f } == x.count { it == 0f })
    }
}
