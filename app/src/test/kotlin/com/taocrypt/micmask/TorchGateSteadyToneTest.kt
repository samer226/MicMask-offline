package com.taocrypt.micmask

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Test

/** A steady tone (mains hum, whine) that begins after noise reduction has started must still be pressed down within seconds. */
class TorchGateSteadyToneTest {
    private fun rms(x: FloatArray) = sqrt(x.sumOf { it.toDouble() * it } / x.size)
    private val n = 14400                       // 0.3 s blocks, as when running live
    private val blockSec = n / 48000.0
    private val limitSec = 9.0                  // STEADY_SEC (5 s) + time to rise and smooth

    /** When (in seconds since the tone began) output / input RMS first stays below 0.3; null if never */
    private fun suppressTime(tone: (Double) -> Double, seconds: Double, gate: TorchGate, random: Random): Pair<Double?, List<Double>> {
        val ratios = mutableListOf<Double>()
        val blocks = (seconds / blockSec).toInt()
        for (b in 0 until blocks) {
            val x = FloatArray(n) { i -> (tone((b * n + i) / 48000.0) + (random.nextFloat() - .5f) * .001f).toFloat() }
            ratios += rms(gate.process(x)) / rms(x)
        }
        val idx = ratios.indices.firstOrNull { i -> i + 3 <= ratios.size && ratios.subList(i, i + 3).all { it < .3 } }
        return (idx?.let { (it + 1) * blockSec }) to ratios
    }

    private fun warmGate(random: Random) = TorchGate().also { g ->
        repeat(8) { g.process(FloatArray(n) { (random.nextFloat() - .5f) * .001f }) }
    }

    private val hum = { t: Double ->
        .05 * sin(2 * PI * 120 * t) + .03 * sin(2 * PI * 240 * t) + .02 * sin(2 * PI * 360 * t) + .01 * sin(2 * PI * 480 * t)
    }
    private val whine = { t: Double -> .02 * sin(2 * PI * 3000 * t) }

    @Test fun humAfterStartIsSuppressed() {
        val random = Random(120)
        val gate = warmGate(random)
        val (t, r) = suppressTime(hum, 20.0, gate, random)
        println("STEADY hum suppressedAt=${t}s first=${r.first()} at5s=${r[16]} at8s=${r[26]} last=${r.last()}")
        check(t != null && t <= limitSec) { "120 Hz hum not suppressed within ${limitSec}s: $t" }
        check(r.takeLast(10).all { it < .3 }) { "hum came back: ${r.takeLast(10)}" }
        // Once the hum is learned, a voice at other frequencies still gets through
        val voice = FloatArray(n) { i ->
            val t2 = i / 48000.0
            (hum(t2) + .12 * sin(2 * PI * 200 * t2) + .06 * sin(2 * PI * 400 * t2) + .03 * sin(2 * PI * 800 * t2)).toFloat()
        }
        val voiceOnly = FloatArray(n) { i -> val t2 = i / 48000.0; (.12 * sin(2 * PI * 200 * t2) + .06 * sin(2 * PI * 400 * t2) + .03 * sin(2 * PI * 800 * t2)).toFloat() }
        val out = gate.process(voice)
        val kept = rms(out) / rms(voiceOnly)
        println("STEADY voiceOverLearnedHum kept=$kept")
        check(kept > .7) { "voice over learned hum suppressed: $kept" }
    }

    @Test fun whineAfterStartIsSuppressed() {
        val random = Random(3000)
        val gate = warmGate(random)
        val (t, r) = suppressTime(whine, 20.0, gate, random)
        println("STEADY whine suppressedAt=${t}s first=${r.first()} at5s=${r[16]} at8s=${r[26]} last=${r.last()}")
        check(t != null && t <= limitSec) { "3 kHz whine not suppressed within ${limitSec}s: $t" }
        check(r.takeLast(10).all { it < .3 }) { "whine came back: ${r.takeLast(10)}" }
    }

    @Test fun toneIsNotLearnedBeforeSteadyWindow() {
        // Nothing is learned within the first STEADY_SEC of a tone: shorter voiced parts never become noise
        val random = Random(7)
        val gate = warmGate(random)
        val (_, r) = suppressTime(hum, TorchGate.STEADY_SEC - 1.0, gate, random)
        println("STEADY early ratios min=${r.min()}")
        check(r.all { it > .8 }) { "tone attenuated before steady window: ${r.min()}" }
    }
}
