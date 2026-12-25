package com.taocrypt.micmask.inject

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// What happens to the finished voice before sounds are mixed in, 10 ms at a time, in every mode: rhythm with breaths, talk time and cover recordings.

/**
 * Settings of the three; as part of the parameters that every mode sends ([FxChain.P_FLOW], [FxChain.P_SPEED]). [rhythm] 0..1, [maxDelay] s, [talk] see [TalkTime.set], [coverAfter] ms without a voice, 0 = only on request;
 * [speed] 1 = as spoken, [air] 0..1 = how many pauses get a breath, [airDb] against the voice. [stutter] belongs to the conditions ([Expression]): read here, but not saved or sent with the rest.
 */
data class FlowCfg(val rhythm: Float = 0f, val maxDelay: Float = 1.5f, val talk: Int = 0, val talkDb: Float = -20f, val talkEvery: Float = 2f, val talkLongest: Float = 10f, val coverAfter: Float = 600f,
                   val speed: Float = 1f, val air: Float = 0f, val airDb: Float = -24f, val stutter: Float = 0f) {
    fun toArray() = floatArrayOf(rhythm, maxDelay, talk.toFloat(), talkDb, talkEvery, talkLongest, coverAfter, speed, air, airDb)
    fun put(p: FloatArray) = put(toArray(), p)
    companion object {
        /** Values at [FxChain.P_FLOW]; later ones follow at [FxChain.P_SPEED] */
        const val SIZE = 7
        private fun put(a: FloatArray, p: FloatArray) { a.copyInto(p, FxChain.P_FLOW, 0, minOf(a.size, SIZE)); if (a.size > SIZE) a.copyInto(p, FxChain.P_SPEED, SIZE, minOf(a.size, SIZE + 3)) }
        fun inside(p: FloatArray): FlowCfg { val a = FxSpec.sanitize(p); val i = FxChain.P_FLOW; val j = FxChain.P_SPEED
            return FlowCfg(a[i], a[i + 1], a[i + 2].toInt(), a[i + 3], a[i + 4], a[i + 5], a[i + 6], a[j], a[j + 1], a[j + 2], a[FxChain.P_STUTTER]) }
        /** As saved in Settings */
        fun of(saved: String?): FlowCfg = inside(FxChain.neutral().also { put(numbers(saved), it) })
    }
}

internal fun rms(x: FloatArray, n: Int, from: Int = 0): Float { var e = 0.0; for (i in from until from + n) e += x[i].toDouble() * x[i]; return sqrt(e / n).toFloat() }

/** How loud the voice and its background are; one call per 10 ms */
class VoiceLevel {
    /** RMS while speaking (0 = nothing heard yet) and in the pauses */
    var voice = 0f; private set
    var floor = 1e-3f; private set
    /** Only background, not the end of a word either */
    fun still(r: Float) = r <= floor * 2f
    fun speech(r: Float) = r > maxOf(voice * 0.12f, floor * 3f, 4e-4f)
    fun feed(r: Float): Boolean {
        floor = minOf(maxOf(r, 1e-6f), floor * 1.003f)
        val s = speech(r)
        if (s) voice = if (voice == 0f) r else if (r > voice * 0.5f) voice + (r - voice) * 0.02f else voice * 0.9995f
        else if (voice > 0f) voice *= 0.99995f
        return s
    }
}

/** Endless background in the colour and level of the voice's own pauses: overlapping random pieces of the quiet blocks heard so far, so it never repeats */
class RoomTone(private val sr: Int, private val rnd: Random) {
    private val ring = FloatArray(sr); private var w = 0; private var have = 0
    private val half = sr / 100; private val win = FloatArray(2 * half) { sin(PI * (it + 0.5) / (2 * half)).toFloat() }
    private var a = 0; private var b = 0; private var pos = half
    fun learn(x: FloatArray, n: Int) { for (i in 0 until n) { ring[w] = x[i]; w = (w + 1) % ring.size }; have = minOf(ring.size, have + n) }
    private fun at(s: Int, i: Int) = ring[(s + i) % ring.size]
    // not the oldest 50 ms: they are overwritten while a piece still sounds
    private fun pick() = if (have <= 12 * half) 0 else (w - have + 5 * half + rnd.nextInt(have - 7 * half) + 2 * ring.size) % ring.size
    fun next(): Float {
        if (have <= 12 * half) return 0f
        if (pos >= half) { pos = 0; a = b; b = pick() }
        return (at(a, half + pos) * win[half + pos] + at(b, pos) * win[pos]).also { pos++ }
    }
}

/**
 * Changes when things are said: longer and shorter pauses between words and sentences, a speed and sound length that keep wandering, another speed altogether, a stutter. Live speech can only be held back, so the
 * delay grows with everything added and shrinks again in the user's own pauses; it never passes [max] seconds. The voice itself is untouched: whole pitch periods are left out or repeated (WSOLA).
 */
class Rhythm(private val sr: Int, seed: Long = System.nanoTime()) {
    private val rnd = Random(seed); private val level = VoiceLevel(); private val tone = RoomTone(sr, rnd); private val breath = Breath(sr, rnd)
    private val q = FloatArray(sr * 8); private var wr = 0L; private var nat = 0L
    private var amount = 0f; private var max = 0; private var on = false
    /** Faster than spoken is only possible with a head start: [lead] samples, built up in every pause and used up while speaking */
    private var speed = 1f; private var lead = 0
    /** A word that sticks begins at [from]: its first [piece] samples are said [times] times more, or it is stretched for [slow] samples */
    private var stutter = 0f; private var from = 0L; private var piece = 0; private var times = 0; private var again = false; private var slow = 0
    private val idle get() = amount == 0f && speed == 1f && stutter == 0f
    private var hold = 0; private var held = 0
    private var quiet = 0; private var talked = 0
    private var rate = 1f; private var phrase = 1f; private var left = 0; private var drift = 0f; private var target = 0f
    private var last = 0f

    fun set(amount: Float, maxSeconds: Float, speed: Float = 1f, stutter: Float = 0f, breaths: Float = 0f, breathDb: Float = -24f) {
        this.amount = amount.coerceIn(0f, 1f); max = (maxSeconds.coerceIn(0.2f, 5f) * sr).toInt(); if (target > max) target = max * 0.5f
        this.speed = if (abs(speed - 1f) < 0.01f) 1f else speed.coerceIn(0.8f, 1.2f); lead = minOf(max * 0.8f, maxOf(0f, this.speed - 1f) * 2.5f * sr).toInt()
        this.stutter = stutter.coerceIn(0f, 1f); breath.set(breaths, breathDb)
    }
    fun reset() { wr = 0; nat = 0; on = false; hold = 0; quiet = 0; talked = 0; drift = 0f; left = 0; rate = 1f; phrase = 1f; target = 0f; last = 0f; times = 0; again = false; slow = 0; breath.reset() }
    /** A whole recording; longer than before by what is added */
    fun offline(x: ShortArray): ShortArray {
        if (idle && !breath.on) return x
        reset(); val n = sr / 100; val b = FloatArray(n); var out = ShortArray(x.size + max + sr); var w = 0; var i = 0
        while (if (idle) i < x.size else nat < x.size) {
            for (k in 0 until n) b[k] = if (i + k < x.size) x[i + k] / 32768f else 0f
            i += n; process(b, n); if (w + n > out.size) out = out.copyOf(out.size * 2)
            for (k in 0 until n) out[w + k] = (b[k].coerceIn(-1f, 1f) * 32767f).toInt().toShort(); w += n
        }
        return out.copyOf(w)
    }
    /** Samples between the microphone side and what is heard now */
    val delay get() = (wr - nat).toInt()

    private fun at(i: Long) = q[Math.floorMod(i, q.size.toLong()).toInt()]
    private fun level(from: Long, n: Int): Float { var e = 0.0; for (i in 0 until n) { val v = at(from + i); e += v.toDouble() * v }; return sqrt(e / n).toFloat() }

    fun process(x: FloatArray, n: Int) { time(x, n); breath.process(x, n) }
    private fun time(x: FloatArray, n: Int) {
        if (!on) { if (idle) return; on = true; wr = 0; nat = 0 }
        for (i in 0 until n) q[((wr + i) % q.size).toInt()] = x[i]
        wr += n
        val r = rms(x, n); if (!level.feed(r) && level.still(r)) tone.learn(x, n)
        if (idle) {   // switched off: back to the present in one soft step
            val from = nat; val to = wr - n; for (i in 0 until n) { val a = (i + 1f) / n; x[i] = at(from + i) * (1 - a) + at(to + i) * a }
            on = false; hold = 0; times = 0; again = false; slow = 0; return
        }
        if (hold > 0) { pause(x, n); return }
        val here = level(nat, n); val speech = level.speech(here); val room = max - delay
        if (speech) {
            if (quiet >= 25) { phrase = 1f + amount * 0.10f * (rnd.nextFloat() * 2 - 1); target = max * amount * (0.1f + 0.5f * rnd.nextFloat()) }
            val word = quiet >= 8; quiet = 0; talked++
            if (word && stutter > 0f && rnd.nextFloat() < 0.85f * stutter) stick(n, room)
        } else quiet++
        if (times > 0 && nat - from >= piece) { if (room > piece + sr / 10) { times--; again = true; later(n, sr * (30 + rnd.nextInt(70)) / 1000) } else times = 0 }
        if (hold > 0) { pause(x, n); return }
        if (!speech && quiet >= 12 && lead - delay >= n) later(n, lead - delay)
        else if (!speech && amount > 0f && talked >= 12 && room > n) {
            val add = when {
                quiet == 3 && rnd.nextFloat() < 0.5f * amount + 0.1f -> 0.06f + 0.24f * rnd.nextFloat() * amount
                quiet == 25 && rnd.nextFloat() < 0.6f * amount + 0.2f -> (0.2f + 0.9f * rnd.nextFloat()) * amount
                else -> 0f
            }
            if (quiet == 25) talked = 0
            if (add > 0f) later(n, minOf((add * sr).toInt(), room))
        }
        // a long pause of the user's own is where the delay shrinks again
        if (!speech && quiet >= 12 && hold == 0 && delay - n > maxOf(target, lead.toFloat()) + n && delay >= 3 * n && !level.speech(level(nat + n, n)) && !level.speech(level(nat + 2 * n, n))) { join(x, n, n.toLong()); return }
        left -= n
        if (left <= 0) { left = sr * (60 + rnd.nextInt(170)) / 1000; rate = speed * (phrase + amount * 0.22f * (rnd.nextFloat() * 2 - 1)) }
        val long = slow > 0 && nat - from >= sr / 25; if (long) slow = if (room > n) slow - n else 0
        val r2 = when { long -> 0.1f; delay > max * 0.85f -> maxOf(rate, if (speed < 1f) 1f else 1.12f); delay < sr / 25 + n -> minOf(rate, 1f); else -> rate }
        drift += (r2 - 1f) * n
        var jump = if (abs(drift) >= sr * 0.004f) bestJump(n) else 0
        // a hiss never repeats itself, so any place will do
        if (long && jump == 0 && drift < -sr * 0.01f) jump = maxOf(-sr / 200 - rnd.nextInt(sr / 40), (from - nat).toInt())
        if (jump != 0) { drift -= jump; join(x, n, jump.toLong()) } else { for (i in 0 until n) x[i] = at(nat + i); nat += n; soften(x, n) }
    }
    private fun later(n: Int, samples: Int) { hold = samples / n * n; held = 0 }
    /** The voice fades out, its background goes on */
    private fun pause(x: FloatArray, n: Int) {
        val fade = sr / 200; if (held == 0) last = if (nat > 0) at(nat - 1) else 0f
        for (i in 0 until n) { val a = minOf(1f, (held + i + 1f) / fade); x[i] = tone.next() * a + last * maxOf(0f, 1f - (held + i + 1f) / fade) }
        held += n; hold -= n; if (hold <= 0) { hold = 0; fadeIn = true; if (again) { again = false; nat = from; quiet = 0; drift = 0f } }
    }
    /** A word begins and sticks: "b-b-ball", "sssun", or nothing comes out for a moment */
    private fun stick(n: Int, room: Int) {
        from = maxOf(0L, nat - n); times = 0; slow = 0; val kind = rnd.nextFloat()
        if (kind < 0.55f) { times = 1 + rnd.nextInt(if (stutter > 0.5f) 4 else 2); piece = sr * (90 + rnd.nextInt(70)) / 1000 }
        else if (kind < 0.8f) slow = sr * (300 + rnd.nextInt(600)) / 1000
        else later(n, minOf(sr * (250 + rnd.nextInt(650)) / 1000, room))
    }
    private var fadeIn = false
    private fun soften(x: FloatArray, n: Int) { if (fadeIn) { fadeIn = false; val f = minOf(n, sr / 200); for (i in 0 until f) { val a = (i + 1f) / f; x[i] = x[i] * a + tone.next() * (1 - a) } } }
    private fun join(x: FloatArray, n: Int, d: Long) { for (i in 0 until n) { val a = (i + 1f) / (n + 1); x[i] = at(nat + i) * (1 - a) + at(nat + d + i) * a }; nat += n + d; soften(x, n) }

    /** Where the sound repeats itself closest to [drift] samples away; 0 = nowhere yet */
    private fun bestJump(n: Int): Int {
        val s = sr / 125; val lo = maxOf(drift.toInt() - s, -minOf(nat, (q.size - sr).toLong() - delay).toInt()); val hi = minOf(drift.toInt() + s, delay - 2 * n)
        var best = 0; var top = -1f; var d = lo
        while (d <= hi) {
            if (abs(d) >= sr / 500 && (d > 0) == (drift > 0)) {
                var c = 0f; var e1 = 1e-9f; var e2 = 1e-9f; var i = 0
                while (i < n) { val a = at(nat + i); val b = at(nat + d + i); c += a * b; e1 += a * a; e2 += b * b; i += 4 }
                val k = c / sqrt(e1 * e2); if (k > top) { top = k; best = d }
            }
            d += 4
        }
        return if (top > 0.8f || abs(drift) > sr * 0.03f && top > 0.3f || !level.speech(level(nat, n))) best else 0
    }
}

/** Soft breaths in the user's pauses, once they have spoken for 1.5 s: air through three resonances, different every time. One ends within 30 ms when the voice goes on */
class Breath(private val sr: Int, private val rnd: Random) {
    private val level = VoiceLevel(); private var often = 0f; private var amp = 0f
    private var talked = 0; private var quiet = 0; private var len = 0; private var pos = 0; private var fade = 0f; private var flutter = 1f
    private val c = FloatArray(3); private val r = FloatArray(3); private val g = FloatArray(3); private val z1 = FloatArray(3); private val z2 = FloatArray(3)
    val on get() = often > 0f
    /** [often]: share of the pauses, 0..1; [db] against the voice */
    fun set(often: Float, db: Float) { this.often = often.coerceIn(0f, 1f); amp = 10f.pow(db / 20f) }
    fun reset() { talked = 0; quiet = 0; len = 0 }
    fun process(x: FloatArray, n: Int) {
        if (!on && len == 0) return
        val speech = level.feed(rms(x, n))
        if (speech) { quiet = 0; talked += n } else quiet += n
        if (len == 0) { if (speech || talked < sr * 1.5 || quiet !in sr / 5 until sr / 5 + n || rnd.nextFloat() >= often) return; start() }
        for (i in 0 until n) {
            fade = (fade + if (speech) -1f / (sr * 0.03f) else 1f / (sr * 0.03f)).coerceIn(0f, 1f)
            val w = rnd.nextFloat() - 0.5f; var y = 0f
            for (k in 0..2) { val v = w + c[k] * z1[k] - r[k] * r[k] * z2[k]; y += (v - z2[k]) * g[k]; z2[k] = z1[k]; z1[k] = v }
            // drawn in slowly, let go quickly
            x[i] += y * flutter * amp * level.voice * fade * sin(PI * (pos / len.toDouble()).pow(1.4)).toFloat()
            if (++pos >= len) { len = 0; return }
        }
        flutter += (0.7f + 0.6f * rnd.nextFloat() - flutter) * 0.2f
        if (speech && fade == 0f) len = 0
    }
    private fun start() {
        len = sr * (280 + rnd.nextInt(320)) / 1000; pos = 0; talked = 0; fade = 0f; flutter = 1f; z1.fill(0f); z2.fill(0f)
        val size = 0.9f + 0.2f * rnd.nextFloat()
        for (k in 0..2) { val hz = HZ[k] * size * (0.95f + 0.1f * rnd.nextFloat()); r[k] = exp(-PI.toFloat() * WIDTH[k] / sr); c[k] = 2 * r[k] * cos(2 * PI * hz / sr).toFloat(); g[k] = LOUD[k] * (0.8f + 0.4f * rnd.nextFloat()) * sqrt(WIDTH[k] / sr) * NORM }
    }
    private companion object {
        /** From recordings of real breaths: strongest near 1.9 kHz, 4 dB less at 500 Hz and 4 kHz. [NORM]: a level of 1 at full strength */
        val HZ = floatArrayOf(520f, 1900f, 3800f); val WIDTH = floatArrayOf(350f, 700f, 1800f); val LOUD = floatArrayOf(0.5f, 1f, 0.6f); const val NORM = 3f
    }
}

/** A recording that can be played in place of the voice. [pcm] 48 kHz */
class Clip(val pcm: ShortArray) {
    /** RMS of its speech */
    val loud: Float
    /** Samples in the middle of its natural pauses, where it may end or begin */
    val pauses: IntArray
    init {
        val h = 480; val r = FloatArray(pcm.size / h) { b -> var e = 0.0; for (i in b * h until (b + 1) * h) { val v = pcm[i] / 32768.0; e += v * v }; sqrt(e / h).toFloat() }
        val s = r.sortedDescending().let { it.take((it.size + 1) / 2) }; loud = if (s.isEmpty()) 0f else sqrt(s.map { it.toDouble() * it }.average()).toFloat()
        val p = ArrayList<Int>(); var run = 0
        for (b in r.indices) if (r[b] < loud * 0.1f) { run++; if (run == 8) p += (b - 3) * h } else run = 0
        pauses = p.toIntArray()
    }
}

/**
 * Cover recordings: while one plays the microphone is off. Starts on request, or when the voice changer has had nothing to play for a while although the user speaks; ends at a natural pause as soon as there
 * is a voice again. Matches the voice's loudness and background, starts and ends softly, varies speed, level and starting point a little, and never plays the same recording twice in a row.
 */
class Cover(private val sr: Int, seed: Long = System.nanoTime()) {
    private val rnd = Random(seed); private val level = VoiceLevel(); private val tone = RoomTone(sr, rnd)
    @Volatile private var clips: List<Clip> = emptyList()
    /** ms without a voice before one starts by itself, 0 = only on request */
    @Volatile var after = 0
    @Volatile private var ask = 0
    private var cur: Clip? = null; private var lastClip: Clip? = null; private var pos = 0.0; private var speed = 1f; private var gain = 1f; private var fade = 0f
    private var manual = false; private var ending = false; private var endAt = Int.MAX_VALUE; private var gapMs = 0; private var wait = 0; private var waited = 0
    @Volatile var active = false; private set
    /** Nothing of the voice is heard: keep it for later. False during the soft start and end, where both sound */
    val holding get() = active && fade >= 1f && !(ending && cur == null)
    val count get() = clips.size

    fun load(c: List<Clip>) { clips = c.filter { it.loud > 0f && it.pcm.size > sr / 2 } }
    /** Starts one, or lets the one playing end at its next pause. False = there is none to play */
    fun request(): Boolean { if (clips.isEmpty() && !active) return false; ask++; return true }
    fun reset() { cur = null; active = false; ask = 0; gapMs = 0; fade = 0f; ending = false }

    /** [missing] = the voice changer has nothing for this block although the user speaks; [ready] = it could go on now */
    fun process(x: FloatArray, n: Int, missing: Boolean, ready: Boolean) {
        val ms = n * 1000 / sr
        if (!active) {
            if (!missing) { gapMs = 0; val r = rms(x, n); if (!level.feed(r) && level.still(r)) tone.learn(x, n) } else gapMs += ms
            val want = ask > 0; ask = 0
            if (!want && (after == 0 || gapMs < after)) return
            if (!next(first = true)) return
            manual = want; active = true; ending = false; fade = 0f; waited = 0
        } else if (ask > 0) { ask = 0; stop() } else if (!manual && ready && !ending) stop()
        val step = 1f / (sr * 0.03f)
        for (i in 0 until n) {
            val c = cur; var y = tone.next()
            if (c != null) {
                y = y * 0.7f + read(c, pos) * gain; pos += speed
                if (pos >= minOf(endAt, c.pcm.size - 2)) { cur = null; if (manual || ending) ending = true else { wait = sr * (300 + rnd.nextInt(800)) / 1000 } }
            } else if (!ending) { waited++; if (wait > 0) wait-- else next(first = false) }
            val up = !(ending && cur == null); fade = (fade + if (up) step else -step).coerceIn(0f, 1f)
            // equal power, because the two sounds are unrelated
            x[i] = x[i] * sqrt(1f - fade) + y * sqrt(fade)
        }
        if (ending && cur == null && fade <= 0f) { active = false; gapMs = 0 }
    }
    private fun stop() { ending = true; cur?.let { c -> endAt = c.pauses.firstOrNull { it > pos + sr * 0.1 } ?: c.pcm.size
        // no pause within 2.5 s: the quietest 50 ms of that time
        if (endAt - pos > sr * 2.5) endAt = (0 until 45).map { (pos + sr * (0.2 + 0.05 * it)).toInt() }.filter { it + sr / 20 < c.pcm.size }.minByOrNull { s -> (s until s + sr / 20 step 8).sumOf { abs(c.pcm[it].toInt()) } } ?: c.pcm.size } }

    private fun next(first: Boolean): Boolean {
        val c = clips.filter { it !== lastClip || (first && clips.size == 1) }.randomOrNull() ?: return false
        cur = c; lastClip = c; endAt = Int.MAX_VALUE
        // begins at the start or, for variety, after one of its pauses if at least 2 s are left
        val starts = c.pauses.filter { it < c.pcm.size - sr * 2 }; pos = if (starts.isEmpty() || rnd.nextInt(3) != 0) 0.0 else starts[rnd.nextInt(starts.size)].toDouble()
        speed = 1f + 0.02f * (rnd.nextFloat() * 2 - 1); gain = (if (level.voice > 0f) (level.voice / c.loud).coerceIn(0.2f, 5f) else 1f) * 10f.pow((rnd.nextFloat() * 2 - 1) / 20f)
        return true
    }
    private fun <T> List<T>.randomOrNull(): T? = if (isEmpty()) null else this[rnd.nextInt(size)]
    companion object {
        /** Four-point interpolation, so that a changed speed doesn't dull the sound */
        internal fun read(c: Clip, p: Double): Float { val i = p.toInt(); val t = (p - i).toFloat(); val a = c.pcm; fun s(k: Int) = a[k.coerceIn(0, a.size - 1)] / 32768f
            val y0 = s(i - 1); val y1 = s(i); val y2 = s(i + 1); val y3 = s(i + 2)
            return y1 + 0.5f * t * (y2 - y0 + t * (2 * y0 - 5 * y1 + 4 * y2 - y3 + t * (3 * (y1 - y2) + y3 - y0))) }
    }
}

/**
 * Talk time: fills the user's pauses so that they seem to keep talking. The murmur is made of short pieces of the changed voice in random order, muffled: the same voice, but no words.
 * Stops as soon as the user speaks and after [longest] seconds in a row.
 */
class TalkTime(private val sr: Int, seed: Long = System.nanoTime()) {
    private val rnd = Random(seed); private val level = VoiceLevel()
    private val heard = FloatArray(sr * 12); private var w = 0; private var have = 0
    @Volatile private var clips: List<Clip> = emptyList()
    private var mode = 0; private var amp = 0f; private var every = 2f; private var longest = 10f
    private var idle = 0f; private var filled = 0f; private var due = 0f; private var fade = 0f
    private var clip: Clip? = null; private var pos = 0.0; private var last: Clip? = null; private var murmur = 0
    private val g = sr / 10; private val starts = IntArray(2); private var gp = 0; private val gl = FloatArray(2); private var lp1 = 0f; private var lp2 = 0f; private val k = 1f - exp(-2 * PI.toFloat() * 700f / sr)

    fun load(c: List<Clip>) { clips = c.filter { it.loud > 0f } }
    /** [mode] 0 = off, 1 = murmur, 2 = own recordings, 3 = both; [db] against the voice; [every] = seconds of silence before it starts */
    fun set(mode: Int, db: Float, every: Float, longest: Float) { this.mode = mode; amp = 10f.pow(db / 20f); this.every = every; this.longest = longest }
    fun reset() { clip = null; murmur = 0; fade = 0f; idle = 0f; filled = 0f; have = 0 }

    fun process(x: FloatArray, n: Int) {
        if (mode == 0) return
        val sec = n / sr.toFloat()
        if (level.feed(rms(x, n))) { // remember how the voice sounds, and give way to it
            for (i in 0 until n) { heard[w] = x[i]; w = (w + 1) % heard.size }; have = minOf(heard.size, have + n)
            idle = 0f; filled = 0f; due = every * (0.7f + 0.6f * rnd.nextFloat())
        } else {
            idle += sec
            if (clip == null && murmur <= 0 && idle >= due && filled < longest && level.voice > 0f) start()
        }
        val playing = idle > 0f && (clip != null || murmur > 0)
        if (!playing && fade <= 0f) { clip = null; murmur = 0; return }
        val step = 1f / (sr * 0.06f)
        for (i in 0 until n) {
            val c = clip; var y = 0f
            if (c != null) { y = Cover.read(c, pos) * level.voice / c.loud; pos += 1.0; if (pos >= c.pcm.size - 2) clip = null } else if (have > sr) y = grain()
            fade = (fade + if (playing && (clip != null || murmur-- > 0) && filled < longest) step else -step).coerceIn(0f, 1f)
            x[i] += y * amp * fade
        }
        filled += sec
        if (fade <= 0f) { clip = null; murmur = 0; idle = maxOf(idle, 1e-3f); due = idle + 0.4f + 1.2f * rnd.nextFloat() * every }
    }
    private fun start() {
        val own = clips.filter { it !== last || clips.size == 1 }
        val useClip = own.isNotEmpty() && (mode == 2 || mode == 3 && rnd.nextBoolean())
        if (useClip) { clip = own[rnd.nextInt(own.size)]; last = clip; pos = 0.0 } else if (mode != 2 && have > sr) { murmur = (sr * (0.8f + 2f * rnd.nextFloat())).toInt(); gp = g; starts.fill(0); gl.fill(0f) }
    }
    /** Two overlapping 200 ms pieces, each with its own loudness, like syllables */
    private fun grain(): Float {
        if (gp >= g) { gp = 0; starts[0] = starts[1]; gl[0] = gl[1]; starts[1] = (w - have + g + rnd.nextInt(maxOf(1, have - 3 * g)) + 2 * heard.size) % heard.size; gl[1] = 0.35f + 0.9f * rnd.nextFloat() }
        val a = heard[(starts[0] + g + gp) % heard.size] * gl[0] * sin(PI / 2 * (1 - gp / g.toDouble())).toFloat(); val b = heard[(starts[1] + gp) % heard.size] * gl[1] * sin(PI / 2 * gp / g).toFloat()
        gp++; lp1 += k * (a + b - lp1); lp2 += k * (lp1 - lp2); return lp2 * 1.4f
    }
}
