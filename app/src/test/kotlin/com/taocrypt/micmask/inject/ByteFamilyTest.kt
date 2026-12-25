package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Module build 6: the app's list of ByteDance apps matches the module's shpath.h */
class ByteFamilyTest {
    @Test fun matchesByteDanceApps() {
        assertTrue(ByteFamily.isByteFamily("com.ss.android.ugc.aweme"))
        assertTrue(ByteFamily.isByteFamily("com.ss.android.ugc.aweme.lite"))
        assertTrue(ByteFamily.isByteFamily("com.ss.android.ugc.aweme:push"))
        assertTrue(ByteFamily.isByteFamily("com.ss.android.ugc.aweme@0"))
        assertTrue(ByteFamily.isByteFamily("com.ss.android.ugc.aweme@999"))
        assertTrue(ByteFamily.isByteFamily("com.zhiliaoapp.musically"))
        assertTrue(ByteFamily.isByteFamily("com.larus.nova"))
        assertTrue(ByteFamily.isByteFamily("com.dragon.read"))
        assertTrue(ByteFamily.isByteFamily(" com.lemon.lv "))
    }

    @Test fun prefixDoesNotCrossWordBoundary() {
        assertFalse(ByteFamily.isByteFamily("com.dragon.reader"))
        assertFalse(ByteFamily.isByteFamily("com.ss.androidx.demo"))
        assertFalse(ByteFamily.isByteFamily("com.tencent.mm"))
        assertFalse(ByteFamily.isByteFamily("com.tencent.mobileqq"))
        assertFalse(ByteFamily.isByteFamily(""))
        assertFalse(ByteFamily.isByteFamily("@0"))
    }

    /** The module's loader decides by kByteFamily in shpath.h, the app's note by this list: both must be the same, in the same order */
    @Test fun sameListAsModuleHeader() {
        val header = listOf("../tools/magisk-module/native/shpath.h", "tools/magisk-module/native/shpath.h")
            .map { File(it) }.firstOrNull { it.isFile }
        assertNotNull("tools/magisk-module/native/shpath.h not found", header)
        val text = header!!.readText()
        val block = text.substringAfter("BYTE_FAMILY_BEGIN").substringBefore("BYTE_FAMILY_END")
        val body = block.substringAfter("kByteFamily[] = {").substringBefore("};")
        val native = Regex("^\\s*\"([^\"]+)\"", RegexOption.MULTILINE).findAll(body).map { it.groupValues[1] }.toList()
        assertTrue("no list found in shpath.h", native.isNotEmpty())
        assertEquals(ByteFamily.PREFIXES, native)
    }
}
