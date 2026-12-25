package com.taocrypt.micmask

/** LiveRvc.release waiting for its threads: when to log it, and a short stack (plain logic, tested in A16LiveFixTest) */
object ReleaseWait {
    /** A thread still there after this long is logged (once) */
    const val WARN_MS = 5_000L

    /** Short stack: without empty frames (java.lang.Thread, reflection), the first [n] joined by " < " (innermost on the left) */
    fun top(frames: List<String>, n: Int = 5): String {
        val skip = setOf("Thread.getStackTrace", "Thread.run", "VMStack.getThreadStackTrace")
        val f = frames.filter { it !in skip }.take(n)
        return if (f.isEmpty()) "(none)" else f.joinToString(" < ")
    }
}
