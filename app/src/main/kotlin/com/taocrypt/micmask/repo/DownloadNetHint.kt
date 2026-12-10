package com.taocrypt.micmask.repo

/**
 * Show a one-time network explanation (dl-net-hint) when a download is slow / interrupted. The download entry points for models, voices, TTS, FCPE, voiceprint and NPU components call [begin],
 * call [bytes] when reading data, [retry] on chunk retries and [failed] on failure; at most one popup per download (between two begin calls).
 * Everything is wrapped in runCatching, so calling it from JVM unit tests will not crash on Android stubs.
 */
object DownloadNetHint {
    /** Popup switch (rendered at the V2App root); the feedback triage choice "download slow / interrupted" also uses it */
    val show = androidx.compose.runtime.mutableStateOf(false)

    private class Session { val det = SlowDownloadDetector(); @Volatile var shown = false }
    @Volatile private var cur: Session? = null
    private fun session(): Session = cur ?: Session().also { cur = it }

    /** A new download starts */
    fun begin() { cur = Session() }

    fun bytes(n: Long) = runCatching {
        val s = session()
        if (s.det.add(System.currentTimeMillis(), n)) fire(s, "连续 ${DownloadNetRules.SLOW_WINDOW_MS / 1000} 秒平均 < ${DownloadNetRules.SLOW_MIN_BPS / 1024} KB/s")
    }

    fun retry(e: Throwable) = runCatching { if (DownloadNetRules.isNetwork(e)) fire(session(), "网络中断重试 ${e.javaClass.simpleName}") }

    /** Download failed: if it is a network problem, show the popup (if not yet shown for this download) and return true; the caller appends a sentence to the error text */
    fun failed(e: Throwable?): Boolean = runCatching {
        if (!DownloadNetRules.isNetwork(e)) false else { fire(session(), "下载失败 ${e?.javaClass?.simpleName}"); true }
    }.getOrDefault(false)

    /** Open the explanation directly (feedback triage) */
    fun open() { show.value = true }

    private fun fire(s: Session, why: String) {
        if (s.shown) return
        s.shown = true
        runCatching { com.taocrypt.micmask.L.i("Download network hint: $why") }
        runCatching { android.os.Handler(android.os.Looper.getMainLooper()).post { show.value = true } }
    }
}
