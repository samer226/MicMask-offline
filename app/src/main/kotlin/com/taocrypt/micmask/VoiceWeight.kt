package com.taocrypt.micmask

import java.io.File

/** How much computing a voice takes, for the label in the voice list */
enum class VoiceWeight { LIGHT, MEDIUM, HEAVY;
    fun label() = when (this) { LIGHT -> tr("轻"); MEDIUM -> tr("适中"); HEAVY -> tr("重") }

    companion object {
        /**
         * Billion multiplications per second of speech: v1 32k 27, v1 48k 36, v2 32k 42, 40k 50, v2 48k 60. The types differ in the lengths of their upsampling filters, so those tell which one it is
         * (a last filter of 72 or more only brings the result to 48 kHz). null = another kind of model
         */
        fun of(filters: List<Int>) = when (filters.filter { it < 72 }) {
            listOf(16, 16, 4, 4, 4) -> LIGHT
            listOf(20, 16, 4, 4) -> MEDIUM
            listOf(16, 16, 4, 4), listOf(24, 20, 4, 4) -> HEAVY
            else -> null
        }
        fun of(f: File) = of(ModelCheck.upsampling(f))
    }
}
