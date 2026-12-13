package com.taocrypt.micmask

import com.taocrypt.micmask.AppVoices.Act
import org.junit.Assert.assertEquals
import org.junit.Test

class AppVoicesTest {
    private val map = mapOf("com.discord" to "Deep", "com.whatsapp" to "Robot")

    @Test fun switchesBetweenAppsAndRestoresAfterwards() {
        assertEquals(Act.Apply("Deep"), AppVoices.decide("com.discord", map, null, "Original"))
        assertEquals(Act.None, AppVoices.decide("com.discord", map, "Deep", "Deep"))
        assertEquals(Act.Apply("Robot"), AppVoices.decide("com.whatsapp", map, "Deep", "Deep"))
        assertEquals(Act.Restore, AppVoices.decide("", map, "Robot", "Robot"))
        assertEquals(Act.Restore, AppVoices.decide("org.other", map, "Robot", "Robot"))
        assertEquals(Act.None, AppVoices.decide("", map, null, "Original"))
    }

    @Test fun editsMadeWhileSwitchedAreKept() {
        assertEquals(Act.Forget, AppVoices.decide("", map, "Deep", "自定义"))
        // the same app announced again after an edit re-applies its voice
        assertEquals(Act.Apply("Deep"), AppVoices.decide("com.discord", map, "Deep", "自定义"))
    }

    @Test fun mapSurvivesSavingAndRejectsJunk() {
        assertEquals(map, AppVoices.decode(AppVoices.encode(map)))
        assertEquals(emptyMap<String, String>(), AppVoices.decode(null))
        assertEquals(emptyMap<String, String>(), AppVoices.decode("junk without a tab"))
        assertEquals(mapOf("a" to "b"), AppVoices.decode("a\tb\n \tx\nc\t\n\tz"))
        assertEquals(mapOf("p" to "my voice"), AppVoices.decode(AppVoices.encode(mapOf("p" to "my\tvoice"))))
    }
}
