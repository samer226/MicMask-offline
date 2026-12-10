package com.taocrypt.micmask.repo

/**
 * Network hint for slow / interrupted downloads (dl-net-hint): the pure-Kotlin decision part, easy to unit test on the JVM; for the dialog state see [DownloadNetHint].
 */
object DownloadNetRules {
    /** An average speed below [SLOW_MIN_BPS] for this long counts as a "slow download" */
    const val SLOW_WINDOW_MS = 15_000L
    const val SLOW_MIN_BPS = 100L * 1024
    /** Sampling interval (fed on every read, but at most one point is recorded per this interval) */
    const val SAMPLE_MS = 500L

    private val NET_TYPES = listOf("SocketException", "SocketTimeoutException", "UnknownHostException", "ConnectException",
        "EOFException", "SSLException", "SSLHandshakeException", "SSLProtocolException", "NoRouteToHostException", "InterruptedIOException",
        "PortUnreachableException", "HttpRetryException")
    private val NET_WORDS = listOf("timeout", "timed out", "unable to resolve host", "connection reset", "connection refused", "connection abort",
        "failed to connect", "end of stream", "network is unreachable", "broken pipe", "socketexception", "eofexception", "ssl",
        "提前结束", "下载中断", "http 5", "http 429", "http 408")

    /** Whether it looks like a network problem (disconnect, timeout, DNS, connection reset, 5xx...); verification failures, LFS pointers, manifest errors etc. do not count */
    fun isNetwork(t: Throwable?): Boolean {
        var e = t; var depth = 0
        while (e != null && depth < 6) {
            if (e is InterruptedException) return false
            val n = e.javaClass.simpleName
            if (NET_TYPES.any { n == it }) return true
            val m = e.message.orEmpty().lowercase()
            if (NET_WORDS.any { m.contains(it) }) return true
            e = e.cause; depth++
        }
        return false
    }
}

/** Within one download, "average < [DownloadNetRules.SLOW_MIN_BPS] over [DownloadNetRules.SLOW_WINDOW_MS]" is reported only once */
class SlowDownloadDetector(private val windowMs: Long = DownloadNetRules.SLOW_WINDOW_MS, private val minBps: Long = DownloadNetRules.SLOW_MIN_BPS) {
    private val pts = ArrayDeque<LongArray>()   // [t, cumulative bytes]
    private var cum = 0L
    var fired = false; private set

    /** Read [bytes] bytes (may be 0, used to advance time); returns true the first time it is judged slow, false forever after */
    @Synchronized fun add(tMs: Long, bytes: Long): Boolean {
        if (pts.isEmpty()) pts.addLast(longArrayOf(tMs, 0L))
        cum += bytes
        if (tMs - pts.last()[0] >= DownloadNetRules.SAMPLE_MS) pts.addLast(longArrayOf(tMs, cum))
        // Keep the window start: the last point with t <= tMs - window serves as the baseline
        while (pts.size >= 2 && pts[1][0] <= tMs - windowMs) pts.removeFirst()
        if (fired) return false
        val base = pts.first()
        val span = tMs - base[0]
        if (span < windowMs) return false
        val bps = (cum - base[1]) * 1000 / span
        if (bps < minBps) { fired = true; return true }
        return false
    }
}
