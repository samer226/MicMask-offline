package micmask.core

/** The same bundled vocal is used to replay each candidate configuration; the app and the shell process both read it from their own class loader. */
object BenchmarkSpeech {
    fun read48k(): ShortArray {
        val stream = checkNotNull(BenchmarkSpeech::class.java.getResourceAsStream("/micmask/bench-speech.wav")) {
            "the packaged test speech bench-speech.wav is missing"
        }
        val wav = stream.use { Wav.read(it.readBytes()) }
        check(wav.sampleRate == 48_000 && wav.samples.size == 6 * 48_000) { "the test speech has an unexpected length or sample rate" }
        return ShortArray(wav.samples.size) { (wav.samples[it] * 32768f).toInt().toShort() }
    }
}
