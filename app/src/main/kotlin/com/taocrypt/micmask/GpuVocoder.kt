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
    private const val VERSION = 1

    class Dec internal constructor(private val sp: QnnVocoder.Spec, val t: Int, private val prec: String) : java.io.Closeable {
        /** An OpenGL context belongs to one thread */
        private val gl = Executors.newSingleThreadExecutor { r -> Thread({ runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }; r.run() }, "gpu-voc").apply { isDaemon = true } }
        private val plan = GpuPlan(sp, t, prec)
        private var context: EGLContext = EGL14.EGL_NO_CONTEXT
        private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
        private val sound = IntArray(GpuPlan.COUNT); private val weights = IntArray(plan.weights.size)
        private val programs = HashMap<String, Pair<Int, Int>>()
        private val z4 = ByteBuffer.allocateDirect(sp.cin * t * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        private val har4 = ByteBuffer.allocateDirect(plan.samples * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        private var condNow: FloatArray? = null
        var desc = ""; private set

        init { try { onGpu(60) { start() } } catch (e: Throwable) { close(); throw e } }

        private fun <T> onGpu(seconds: Long, work: () -> T): T = try { gl.submit(Callable(work)).get(seconds, TimeUnit.SECONDS) } catch (e: ExecutionException) { throw e.cause ?: e }

        private fun start() {
            val t0 = System.nanoTime()
            val d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); val v = IntArray(2)
            check(EGL14.eglInitialize(d, v, 0, v, 1)) { "EGL 初始化失败" }
            val cfg = arrayOfNulls<android.opengl.EGLConfig>(1)
            check(EGL14.eglChooseConfig(d, intArrayOf(EGL14.EGL_RENDERABLE_TYPE, 0x40 /* ES3 */, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE), 0, cfg, 0, 1, v, 0) && v[0] > 0) { "没有 OpenGL ES 3" }
            // Ahead of the screen's drawing where the driver allows it
            val first = if ("EGL_IMG_context_priority" in EGL14.eglQueryString(d, EGL14.EGL_EXTENSIONS).orEmpty()) intArrayOf(0x3100, 0x3101) else intArrayOf()
            context = EGL14.eglCreateContext(d, cfg[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3) + first + EGL14.EGL_NONE, 0)
            surface = EGL14.eglCreatePbufferSurface(d, cfg[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(d, surface, surface, context)) { "EGL 上下文创建失败 0x${EGL14.eglGetError().toString(16)}" }
            glGetIntegerv(GL_MAJOR_VERSION, v, 0); glGetIntegerv(GL_MINOR_VERSION, v, 1)
            check(v[0] * 10 + v[1] >= 31) { "OpenGL ES ${v[0]}.${v[1]} 没有计算着色器" }
            glGenBuffers(sound.size, sound, 0)
            sound.forEachIndexed { i, b -> glBindBuffer(GL_SHADER_STORAGE_BUFFER, b); glBufferData(GL_SHADER_STORAGE_BUFFER, maxOf(16, plan.sizes[i]), null, if (i == GpuPlan.OUT) GL_DYNAMIC_READ else GL_DYNAMIC_COPY) }
            glGenBuffers(weights.size, weights, 0)
            weights.forEachIndexed { i, b -> val w = plan.weights[i](); glBindBuffer(GL_SHADER_STORAGE_BUFFER, b); glBufferData(GL_SHADER_STORAGE_BUFFER, w.remaining(), w, GL_STATIC_DRAW) }
            // shortcut: shaders are compiled at every load (1-2 s on slow phones), keep glGetProgramBinary files if that annoys
            for (p in plan.passes) programs.getOrPut(p.shader) { compile(p.shader) }
            fine("准备")
            desc = "${glGetString(GL_RENDERER)} · $prec · T=$t · ${programs.size} 着色器 · ${(System.nanoTime() - t0) / 1_000_000}ms"
        }

        private fun compile(text: String): Pair<Int, Int> {
            val ok = IntArray(1); val s = glCreateShader(GL_COMPUTE_SHADER); glShaderSource(s, text); glCompileShader(s); glGetShaderiv(s, GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "着色器编译失败：${glGetShaderInfoLog(s).take(300)}" }
            val p = glCreateProgram(); glAttachShader(p, s); glLinkProgram(p); glDeleteShader(s); glGetProgramiv(p, GL_LINK_STATUS, ok, 0)
            check(ok[0] != 0) { "着色器链接失败：${glGetProgramInfoLog(p).take(300)}" }
            return p to glGetUniformLocation(p, "u")
        }

        private fun fine(what: String) { val e = glGetError(); check(e == GL_NO_ERROR) { "GPU $what 出错 0x${e.toString(16)}" } }

        /** Same interface as NeonVocoder.Dec.run: z[C*T] har[T*upp] cond[c0]? -> 48k waveform */
        @Synchronized fun run(z: FloatArray, tt: Int, har: FloatArray, cond: FloatArray?): FloatArray {
            require(tt == t && z.size == sp.cin * t && har.size >= plan.samples) { "块长 $tt 与 GPU 程序 $t 不符" }
            for (m in 0 until t) for (c in 0 until sp.cin) z4.put(m * sp.cin + c, z[c * t + m])
            har4.clear(); har4.put(har, 0, plan.samples); har4.flip()
            return QnnVocoder.tail(sp, t, onGpu(3) { pass(cond) })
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
            for (p in plan.passes) {
                val (program, u) = programs.getValue(p.shader)
                if (program != last) { glUseProgram(program); last = program }
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, sound[p.read]); glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, sound[p.write])
                if (p.weights >= 0) glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, weights[p.weights])
                if (p.add >= 0) glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, sound[p.add])
                glUniform3iv(u, 1, p.ints, 0); glDispatchCompute(p.x, p.y, 1); glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT)
            }
            glMemoryBarrier(GL_BUFFER_UPDATE_BARRIER_BIT); glBindBuffer(GL_SHADER_STORAGE_BUFFER, sound[GpuPlan.OUT])
            val m = glMapBufferRange(GL_SHADER_STORAGE_BUFFER, 0, plan.samples * 4, GL_MAP_READ_BIT) as? ByteBuffer
            fine("计算"); checkNotNull(m) { "读不到 GPU 结果" }
            return FloatArray(plan.samples).also { m.order(ByteOrder.nativeOrder()).asFloatBuffer().get(it); glUnmapBuffer(GL_SHADER_STORAGE_BUFFER) }
        }

        override fun close() {
            runCatching { gl.execute {
                val d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                if (context != EGL14.EGL_NO_CONTEXT) {
                    glDeleteBuffers(sound.size, sound, 0); glDeleteBuffers(weights.size, weights, 0); programs.values.forEach { glDeleteProgram(it.first) }
                    EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    EGL14.eglDestroySurface(d, surface); EGL14.eglDestroyContext(d, context); context = EGL14.EGL_NO_CONTEXT
                }
                EGL14.eglReleaseThread()
            } }
            gl.shutdown()
        }
    }

    /** null = this phone's GPU doesn't give the right sound for this voice. [ref] = fp32 reference, used with [samples] only the first time (and after a system update, which can bring a new driver) */
    fun open(split: NeonVocoder.Split, t: Int, samples: () -> List<Triple<FloatArray, FloatArray, FloatArray?>>, ref: (FloatArray, Int, FloatArray, FloatArray?) -> FloatArray): Dec? {
        val meta = File(split.blob.parentFile, split.blob.name.removeSuffix(".mmvoc") + ".gpu$t.json"); val key = "$VERSION|${android.os.Build.VERSION.INCREMENTAL}"
        fun write(prec: String, why: String) = meta.writeText(org.json.JSONObject().put("key", key).put("prec", prec).put("why", why).toString())
        val sp = QnnVocoder.parse(split.blob)
        runCatching { org.json.JSONObject(meta.readText()) }.getOrNull()?.takeIf { it.optString("key") == key }?.let { j ->
            val prec = j.optString("prec")
            if (prec.isNotEmpty()) return Dec(sp, t, prec)
            L.w("GPU 声码器：之前判定不可用（${j.optString("why")}）"); return null
        }
        val given = samples(); val want = given.map { (z, har, cond) -> ref(z, t, har, cond) }; var why = ""
        for (prec in listOf("mediump", "highp")) {
            write("", "校验时进程中断")   // a driver that crashes takes the process with it: don't try it again
            val dec = try { Dec(sp, t, prec) } catch (e: Throwable) { meta.delete(); throw e }
            val snr = runCatching {
                var sig = 0.0; var err = 0.0
                given.forEachIndexed { k, (z, har, cond) -> val y = dec.run(z, t, har, cond); for (i in y.indices) { val d = (y[i] - want[k][i]).toDouble(); sig += want[k][i].toDouble() * want[k][i]; err += d * d } }
                10 * kotlin.math.log10(sig / maxOf(err, 1e-30))
            }.onFailure { dec.close(); meta.delete(); L.e("GPU 声码器校验出错", it); return null }.getOrThrow()
            why += (if (why.isEmpty()) "与 fp32 原生声码器 SNR " else " · ") + "$prec ${"%.1f".format(snr)} dB"
            val ok = snr >= CHECK_SNR_DB; L.i("GPU 声码器校验：$why（≥$CHECK_SNR_DB）→ ${if (ok) "通过" else "不通过"}，${dec.desc}")
            if (ok) { write(prec, why); return dec }
            dec.close()
        }
        write("", why); return null
    }
}
