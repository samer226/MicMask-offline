package com.taocrypt.micmask.repo

/** Detects the official model repo: the URL contains Taocrypt/MicMask (case-insensitive; CNB, ModelScope etc. all count). Pure Kotlin, easy to unit test. */
object OfficialRepo {
    fun isOfficial(url: String): Boolean = url.lowercase().replace('\\', '/').contains("taocrypt/micmask")
}
