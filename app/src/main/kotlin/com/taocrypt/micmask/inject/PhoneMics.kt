package com.taocrypt.micmask.inject

/**
 * Microphones of phones for [MicSim]. [PhoneMic.measured] = from the impulse responses of the POLIPHONE dataset (D. Salvi et al., 2024, CC BY 4.0,
 * zenodo.org/records/13903412), checked against its sweep recordings (within about 1 dB above 100 Hz); changes: 12 bands, and beyond ±6 dB only 40 % of
 * the rest, because the calls and recorders of those phones even out part of the peak that the bare microphone has near 8 kHz.
 * The others are estimates: the average of measured phones of the same class (Oppo: its sister brands OnePlus Nord 2 and Realme GT), adjusted by judgment.
 */
data class PhoneMic(val name: String, val sim: MicSim, val measured: Boolean = false)

object PhoneMics {
    private fun mic(hp: Float, lp: Float, noise: Float, comp: Float, drive: Float, vararg curve: Float) = MicSim(true, curve.toList(), hp, lp, noise, comp, drive)

    val ALL = listOf(
        PhoneMic("Huawei P30", mic(20f, 20000f, -72f, 0.1f, 0f, -9f, -5f, -1.5f, -1f, -1.5f, 1.5f, 3.5f, 4.5f, 10f, 12f, 8f, 6.5f), measured = true),
        PhoneMic("Huawei Nova 9", mic(20f, 20000f, -72f, 0.1f, 0f, -6f, 2f, 4.5f, 4.5f, -6.5f, 6.5f, 5f, 6.5f, 8.5f, 12.5f, 10.5f, 6.5f), measured = true),
        PhoneMic("Huawei Nova 9 SE", mic(20f, 20000f, -72f, 0.1f, 0f, -3.5f, 2.5f, 4.5f, 4f, -6f, 6f, 3.5f, 6.5f, 8.5f, 13.5f, 11f, 7.5f), measured = true),
        PhoneMic("Xiaomi 12", mic(20f, 8000f, -72f, 0.1f, 0f, -7.5f, -5f, -2f, -0.5f, -1f, 1f, 2.5f, 4f, 7.5f, 7.5f, 7.5f, 7.5f), measured = true),
        PhoneMic("Xiaomi 12X", mic(70f, 18500f, -72f, 0.1f, 0f, -13f, -6.5f, -3f, -1.5f, -1f, 1f, 2f, 2.5f, 7.5f, 12f, 10.5f, 6f), measured = true),
        PhoneMic("Xiaomi 12 Pro", mic(70f, 8000f, -72f, 0.1f, 0f, -13.5f, -6f, -2f, -0.5f, -1f, 1f, 3.5f, 5f, 11.5f, 11.5f, 11.5f, 11.5f), measured = true),
        PhoneMic("Xiaomi Redmi Note 11", mic(20f, 18500f, -72f, 0.1f, 0f, -8f, -5f, -2.5f, -1f, -0.5f, 0.5f, 2.5f, 3.5f, 7.5f, 10f, 9f, 8.5f), measured = true),
        PhoneMic("Xiaomi POCO M4 Pro", mic(120f, 18500f, -72f, 0.1f, 0f, -17.5f, -11.5f, -7.5f, -3f, -1f, 1f, 3f, 3.5f, 3.5f, 7f, 6.5f, 2f), measured = true),
        PhoneMic("Xiaomi POCO X4 Pro", mic(20f, 18500f, -72f, 0.1f, 0f, -9.5f, -6f, -2.5f, 0f, -0.5f, 0.5f, -6f, -7f, 0.5f, 7f, 7f, 1f), measured = true),
        PhoneMic("Samsung Galaxy S", mic(40f, 20000f, -74f, 0.15f, 0f, -10f, -5.5f, -2.5f, -1f, -1f, 1f, 2f, 2.5f, 7f, 8f, 7.5f, 6.5f)),
        PhoneMic("Samsung Galaxy A", mic(80f, 16000f, -66f, 0.25f, 0f, -11.5f, -7.5f, -5f, -1.5f, -0.5f, 1f, 0f, -0.5f, 3.5f, 7f, 6.5f, 5f)),
        PhoneMic("Oppo Find / Reno", mic(50f, 18500f, -72f, 0.15f, 0f, -9.5f, -6.5f, -1.5f, 2f, -6f, 6f, 4f, 6f, 7.5f, 8f, 8f, 8f)),
        PhoneMic("Oppo A", mic(90f, 16000f, -65f, 0.25f, 0f, -11.5f, -7.5f, -3.5f, -0.5f, -2f, 2f, 0f, 0f, 4f, 7.5f, 6.5f, 4f)),
        PhoneMic("Tecno Camon", mic(100f, 16000f, -64f, 0.3f, 0f, -11.5f, -7.5f, -5f, -1.5f, -0.5f, 1f, 1f, 0.5f, 4.5f, 7.5f, 6.5f, 3f)),
        PhoneMic("Tecno Spark", mic(150f, 12000f, -58f, 0.4f, 0.05f, -13.5f, -9f, -6f, -1.5f, -0.5f, 1.5f, 1.5f, 1f, 4.5f, 7f, 4.5f, -1f)),
        PhoneMic("Blackview BV", mic(120f, 12000f, -60f, 0.35f, 0f, -11.5f, -7.5f, -4f, -0.5f, -0.5f, 0.5f, -1f, -3f, -1.5f, 1f, -2.5f, -6.5f)),
        PhoneMic("Blackview A / Shark", mic(140f, 12000f, -58f, 0.4f, 0.05f, -13f, -8.5f, -6f, -1.5f, -0.5f, 1.5f, 1f, -0.5f, 3f, 6.5f, 3.5f, -2f)),
    )
}
