package com.taocrypt.micmask

import java.io.File

/** What a sound file tells besides its sound */
object FileTraces {
    private val MILLIS = Regex("""(?<!\d)1\d{9}(?:\d{3})?(?!\d)""")   // seconds or milliseconds since 1970, from 2001 to 2033
    private const val MD = """(?:0[1-9]|1[0-2])[-_. ]?(?:0[1-9]|[12]\d|3[01])"""
    private val DATE = Regex("""(?<!\d)20\d\d[-_. ]?$MD(?!\d)|(?<!\d)$MD[-_. T]+(?:[01]\d|2[0-3])[-_.:h]?[0-5]\d""")

    /** A date with or without the time, as phones, messengers and MicMask itself write it into names */
    fun dated(name: String) = MILLIS.containsMatchIn(name) || DATE.containsMatchIn(name)

    /** A WAV file with nothing in it but the sound, as MicMask writes it. Other kinds, such as M4A, note when they were made */
    fun onlySound(f: File): Boolean {
        val h = ByteArray(44); val n = f.inputStream().use { it.read(h) }
        fun word(at: Int) = String(h, at, 4, Charsets.US_ASCII)
        return n == 44 && word(0) == "RIFF" && word(8) == "WAVE" && word(36) == "data" &&
            44 + java.nio.ByteBuffer.wrap(h).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(40).let { it.toLong() + (it and 1) } >= f.length()
    }

    /** Eight random letters */
    fun randomName(): String { val r = java.security.SecureRandom(); return String(CharArray(8) { 'a' + r.nextInt(26) }) }
}
