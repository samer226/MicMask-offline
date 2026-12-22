package com.taocrypt.micmask

import android.opengl.EGL14
import android.opengl.EGLContext
import android.opengl.EGLSurface
import android.opengl.GLES31
import android.opengl.GLES31.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Runs [GpuPlan] on the phone's GPU through OpenGL ES 3.1: no extra download, any chip family, and the CPU stays free for the AI stage that listens.
 * The first use of a voice compares the result with the fp32 reference, as for the NPU ([QnnVocoder]); half precision is tried first because it is faster.
 */
object GpuVocoder {
    const val CHECK_SNR_DB = 20.0
    private const val VERSION = 2
    private const val CUT_OFF = "the app was interrupted during the check"
    /** In the split cache, kept when voices change */
    const val TUNE = "gpu.tune.json"

    class Dec internal constructor(private val sp: QnnVocoder.Spec, val t: Int, internal val prec: String, internal val shape: GpuPlan.Shape) : java.io.Closeable {
        /** An OpenGL context belongs to one thread */
        private val gl = Executors.newSingleThreadExecutor { r -> Thread({ runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }; r.run() }, "gpu-voc").apply { isDaemon = true } }
        private val plan = GpuPlan(sp, t, prec, shape)
        private var context: EGLContext = EGL14.EGL_NO_CONTEXT
        private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
        private val sound = IntArray(GpuPlan.COUNT); private val weights = IntArray(plan.weights.size)
        private val programs = HashMap<String, Pair<Int, Int>>()
        private val z4 = ByteBuffer.allocateDirect(sp.cin * t * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        private val har4 = ByteBuffer.allocateDirect(plan.samples * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        private var condNow: FloatArray? = null
        private var ran = false
        var desc = ""; private set

        init { try { onGpu(60) { start() } } catch (e: Throwable) { close(); throw e } }

        private fun <T> onGpu(seconds: Long, work: () -> T): T = try { gl.submit(Callable(work)).get(seconds, TimeUnit.SECONDS) } catch (e: ExecutionException) { throw e.cause ?: e }

        private fun start() {
            val t0 = System.nanoTime()
            val v = IntArray(2); val (c, s) = enter(); context = c; surface = s
            glGetIntegerv(GL_MAJOR_VERSION, v, 0); glGetIntegerv(GL_MINOR_VERSION, v, 1)
            check(v[0] * 10 + v[1] >= 31) { "OpenGL ES ${v[0]}.${v[1]} has no compute shaders" }
            glGenBuffers(sound.size, sound, 0)
            sound.forEachIndexed { i, b -> glBindBuffer(GL_SHADER_STORAGE_BUFFER, b); glBufferData(GL_SHADER_STORAGE_BUFFER, maxOf(16, plan.sizes[i]), null, if (i == GpuPlan.OUT) GL_DYNAMIC_READ else GL_DYNAMIC_COPY) }
            glGenBuffers(weights.size, weights, 0)
            weights.forEachIndexed { i, b -> val w = plan.weights[i](); glBindBuffer(GL_SHADER_STORAGE_BUFFER, b); glBufferData(GL_SHADER_STORAGE_BUFFER, w.remaining(), w, GL_STATIC_DRAW) }
            // shortcut: shaders are compiled at every load (1-2 s on slow phones), keep glGetProgramBinary files if that annoys
            for (p in plan.passes) programs.getOrPut(p.shader) { compile(p.shader) }
            fine("the setup")
            desc = "${glGetString(GL_RENDERER)} · $prec · ${shape.x}x${shape.y}${if (shape.flush) "f" else ""} · T=$t · ${programs.size} shaders · ${(System.nanoTime() - t0) / 1_000_000}ms"
        }

        private fun compile(text: String): Pair<Int, Int> {
            val ok = IntArray(1); val s = glCreateShader(GL_COMPUTE_SHADER); glShaderSource(s, text); glCompileShader(s); glGetShaderiv(s, GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "shader compilation failed: ${glGetShaderInfoLog(s).take(300)}" }
            val p = glCreateProgram(); glAttachShader(p, s); glLinkProgram(p); glDeleteShader(s); glGetProgramiv(p, GL_LINK_STATUS, ok, 0)
            check(ok[0] != 0) { "shader linking failed: ${glGetProgramInfoLog(p).take(300)}" }
            return p to glGetUniformLocation(p, "u")
        }

        private fun fine(what: String) { val e = glGetError(); check(e == GL_NO_ERROR) { "GPU error during $what 0x${e.toString(16)}" } }

        /** Same interface as NeonVocoder.Dec.run: z[C*T] har[T*upp] cond[c0]? -> 48k waveform */
        @Synchronized fun run(z: FloatArray, tt: Int, har: FloatArray, cond: FloatArray?): FloatArray {
            require(tt == t && z.size == sp.cin * t && har.size >= plan.samples) { "block length $tt doesn't match the GPU program $t" }
            for (m in 0 until t) for (c in 0 until sp.cin) z4.put(m * sp.cin + c, z[c * t + m])
            har4.clear(); har4.put(har, 0, plan.samples); har4.flip()
            // many drivers finish compiling only when a shader first runs
            return QnnVocoder.tail48(sp, t, onGpu(if (ran) 3 else 20) { pass(cond) }.also { ran = true })
        }

        private fun pass(cond: FloatArray?): FloatArray {
            fun send(b: Int, data: java.nio.FloatBuffer) { glBindBuffer(GL_SHADER_STORAGE_BUFFER, b); glBufferSubData(GL_SHADER_STORAGE_BUFFER, 0, data.capacity() * 4, data) }
            z4.rewind(); send(sound[GpuPlan.Z], z4); send(sound[GpuPlan.HAR], har4)
            if (cond != null && !cond.contentEquals(condNow)) {   // the speaker is a constant added to the first convolution, like its bias
                val b = ByteBuffer.allocateDirect(sp.c0 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                for (i in 0 until sp.c0) b.put(i, (sp.pre.b?.get(i) ?: 0f) + cond[i])
                send(weights[plan.passes[0].weights], b); condNow = cond.copyOf()
            }
            var last = 0
            plan.passes.forEachIndexed { i, p ->
                if (shape.flush && i % 16 == 15) glFlush()
                val (program, u) = programs.getValue(p.shader)
                if (program != last) { glUseProgram(program); last = program }
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, sound[p.read]); glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, sound[p.write])
                if (p.weights >= 0) glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, weights[p.weights])
                if (p.add >= 0) glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, sound[p.add])
                glUniform3iv(u, 1, p.ints, 0); glDispatchCompute(p.x, p.y, 1); glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT)
            }
            glMemoryBarrier(GL_BUFFER_UPDATE_BARRIER_BIT); glBindBuffer(GL_SHADER_STORAGE_BUFFER, sound[GpuPlan.OUT])
            val m = glMapBufferRange(GL_SHADER_STORAGE_BUFFER, 0, plan.samples * 4, GL_MAP_READ_BIT) as? ByteBuffer
            fine("the computation"); checkNotNull(m) { "couldn't read the GPU result" }
            return FloatArray(plan.samples).also { m.order(ByteOrder.nativeOrder()).asFloatBuffer().get(it); glUnmapBuffer(GL_SHADER_STORAGE_BUFFER) }
        }

        override fun close() {
            runCatching { gl.execute {
                if (context != EGL14.EGL_NO_CONTEXT) {
                    glDeleteBuffers(sound.size, sound, 0); glDeleteBuffers(weights.size, weights, 0); programs.values.forEach { glDeleteProgram(it.first) }
                }
                leave(context, surface); context = EGL14.EGL_NO_CONTEXT
            } }
            gl.shutdown()
        }
    }

    /** Opens OpenGL ES 3 on this thread, without a screen. Pair it with [leave] on the same thread */
    private fun enter(): Pair<EGLContext, EGLSurface> {
        val d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); val v = IntArray(2)
        check(EGL14.eglInitialize(d, v, 0, v, 1)) { "EGL initialization failed" }
        val cfg = arrayOfNulls<android.opengl.EGLConfig>(1)
        check(EGL14.eglChooseConfig(d, intArrayOf(EGL14.EGL_RENDERABLE_TYPE, 0x40 /* ES3 */, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE), 0, cfg, 0, 1, v, 0) && v[0] > 0) { "no OpenGL ES 3" }
        // Ahead of the screen's drawing where the driver allows it
        val first = if ("EGL_IMG_context_priority" in EGL14.eglQueryString(d, EGL14.EGL_EXTENSIONS).orEmpty()) intArrayOf(0x3100, 0x3101) else intArrayOf()
        fun make(extra: IntArray) = EGL14.eglCreateContext(d, cfg[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3) + extra + EGL14.EGL_NONE, 0)
        val context = make(first).let { if (it == EGL14.EGL_NO_CONTEXT && first.isNotEmpty()) make(intArrayOf()) else it }   // some drivers offer the priority and then refuse it
        val surface = EGL14.eglCreatePbufferSurface(d, cfg[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        if (!EGL14.eglMakeCurrent(d, surface, surface, context)) {
            val e = EGL14.eglGetError(); leave(context, surface); error("creating the EGL context failed 0x${e.toString(16)}")
        }
        return context to surface
    }
    private fun leave(context: EGLContext, surface: EGLSurface) {
        val d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (context != EGL14.EGL_NO_CONTEXT) {
            EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(d, surface); EGL14.eglDestroyContext(d, context)
        }
        EGL14.eglReleaseThread()
    }

    /** Name and version of the graphics chip, and whether it can compute (OpenGL ES 3.1). Call it from a background thread that draws nothing */
    fun device(): Pair<String, Boolean> {
        val (c, s) = enter()
        try {
            val v = IntArray(2); glGetIntegerv(GL_MAJOR_VERSION, v, 0); glGetIntegerv(GL_MINOR_VERSION, v, 1)
            return "${glGetString(GL_RENDERER)} · OpenGL ES ${v[0]}.${v[1]}" to (v[0] * 10 + v[1] >= 31)
        } finally { leave(c, s) }
    }

    /** null = this phone's GPU doesn't give the right sound for this voice. [ref] = fp32 reference, used with [samples] only the first time (and after a system update, which can bring a new driver) */
    fun open(split: NeonVocoder.Split, t: Int, samples: () -> List<Triple<FloatArray, FloatArray, FloatArray?>>, tune: Boolean = false, ref: (FloatArray, Int, FloatArray, FloatArray?) -> FloatArray): Dec? {
        val shapes = File(split.blob.parentFile, TUNE); val driver = "$VERSION|${android.os.Build.VERSION.INCREMENTAL}"
        val known = runCatching { org.json.JSONObject(shapes.readText()) }.getOrNull()?.takeIf { it.optString("key") == driver }?.let { GpuPlan.Shape(it.getInt("x"), it.getInt("y"), it.getBoolean("flush")) }
        val dec = checked(split, t, known ?: GpuPlan.Shape(), samples, ref) ?: return null
        if (!tune || known != null) return dec
        // Speed test: every chip has its favourite way of cutting up the work. Once per phone and system version
        fun keep(s: GpuPlan.Shape) = shapes.writeText(org.json.JSONObject().put("key", driver).put("x", s.x).put("y", s.y).put("flush", s.flush).toString())
        keep(dec.shape)   // a driver that crashes while trying takes the process with it: next time the standard way is used without trying
        val best = runCatching { fastest(dec, QnnVocoder.parse(split.blob), t) }.onFailure { L.e("GPU vocoder tuning failed, using the default grouping", it) }.getOrNull() ?: return dec
        keep(best)
        if (best == dec.shape) return dec
        val prec = dec.prec; dec.close()
        return Dec(QnnVocoder.parse(split.blob), t, prec, best)
    }

    private fun fastest(first: Dec, sp: QnnVocoder.Spec, t: Int): GpuPlan.Shape {
        val r = java.util.Random(5); val z = FloatArray(sp.cin * t) { r.nextGaussian().toFloat() }; val har = FloatArray(t * sp.upp) { r.nextFloat() - 0.5f }
        fun us(d: Dec) = List(6) { val a = System.nanoTime(); d.run(z, t, har, null); (System.nanoTime() - a) / 1000 }.drop(1).sorted()[2]
        val want = listOf(first.run(z, t, har, null))   // its sound has been checked: the others must give the same
        fun us(s: GpuPlan.Shape) = runCatching { Dec(sp, t, first.prec, s).use { d -> check(match(want, listOf(d.run(z, t, har, null))) >= CHECK_SNR_DB) { "the sound differs" }; us(d) } }.onFailure { L.w("GPU grouping $s not usable: ${it.message}") }.getOrDefault(Long.MAX_VALUE)
        val times = LinkedHashMap<GpuPlan.Shape, Long>(); times[first.shape] = us(first)
        for (s in GpuPlan.SHAPES) times.getOrPut(s) { us(s) }
        val whole = times.minByOrNull { it.value }!!.key; whole.copy(flush = true).let { times[it] = us(it) }
        L.i("GPU grouping benchmark (µs): " + times.entries.joinToString { "${it.key.x}x${it.key.y}${if (it.key.flush) "f" else ""}=${it.value}" })
        return times.minByOrNull { it.value }!!.key
    }

    /** How well [got] matches [want], in dB over all of them */
    internal fun match(want: List<FloatArray>, got: List<FloatArray>): Double {
        var sig = 0.0; var err = 0.0
        want.forEachIndexed { k, w -> for (i in w.indices) { val d = (got[k][i] - w[i]).toDouble(); sig += w[i].toDouble() * w[i]; err += d * d } }
        return if (err.isNaN()) -99.0 else 10 * kotlin.math.log10(sig / maxOf(err, 1e-30))
    }

    private fun checked(split: NeonVocoder.Split, t: Int, shape: GpuPlan.Shape, samples: () -> List<Triple<FloatArray, FloatArray, FloatArray?>>, ref: (FloatArray, Int, FloatArray, FloatArray?) -> FloatArray): Dec? {
        val meta = File(split.blob.parentFile, split.blob.name.removeSuffix(".mmvoc") + ".gpu$t.json"); val key = "$VERSION|${android.os.Build.VERSION.INCREMENTAL}"
        var tries = 0
        fun write(prec: String, why: String) = meta.writeText(org.json.JSONObject().put("key", key).put("prec", prec).put("why", why).put("tries", tries).toString())
        val sp = QnnVocoder.parse(split.blob)
        runCatching { org.json.JSONObject(meta.readText()) }.getOrNull()?.takeIf { it.optString("key") == key }?.let { j ->
            val prec = j.optString("prec")
            if (prec.isNotEmpty()) return Dec(sp, t, prec, shape)
            tries = j.optInt("tries")
            // The app being closed during the check looks the same as a driver crash: only the second time in a row counts
            if (j.optString("why") != CUT_OFF || tries >= 2) { L.w("GPU vocoder: judged unusable earlier (${j.optString("why")})"); return null }
        }
        tries++
        val given = samples(); val want = given.map { (z, har, cond) -> ref(z, t, har, cond) }; var why = ""
        for (prec in listOf("mediump", "highp")) {
            write("", CUT_OFF)   // a driver that crashes takes the process with it: don't try it again
            val dec = try { Dec(sp, t, prec, shape) } catch (e: Throwable) { meta.delete(); throw e }
            val snr = runCatching {
                match(want, given.map { (z, har, cond) -> dec.run(z, t, har, cond) })
            }.onFailure { dec.close(); meta.delete(); L.e("GPU vocoder check failed with an error", it); return null }.getOrThrow()
            why += (if (why.isEmpty()) "SNR against the native fp32 vocoder " else " · ") + "$prec ${"%.1f".format(snr)} dB"
            val ok = snr >= CHECK_SNR_DB; L.i("GPU vocoder check: $why (≥$CHECK_SNR_DB) → ${if (ok) "passed" else "failed"}, ${dec.desc}")
            if (ok) { write(prec, why); return dec }
            dec.close()
        }
        write("", why); return null
    }
}
