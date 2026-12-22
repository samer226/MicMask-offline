package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Test

/** 12-19: target size when feedback screenshots are compressed (scaled only if the long side is over 2560, never enlarged) */
class ShotCompressTest {
    @Test fun big() = assertEquals(2560 to 1440, ShotCompress.target(3840, 2160))
    @Test fun tallPhone() = assertEquals(1152 to 2560, ShotCompress.target(1440, 3200))
    @Test fun small() = assertEquals(1080 to 2400, ShotCompress.target(1080, 2400))
    @Test fun edge() = assertEquals(2560 to 2560, ShotCompress.target(2560, 2560))
}
