package com.taocrypt.micmask

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ManifestTest {
    /** The compiler does not check these names; a missing one crashes the app at launch */
    @Test fun everyOwnClassNamedInTheManifestExists() {
        val names = Regex("android:name=\"(\\.[\\w.]+|com\\.taocrypt\\.micmask\\.[\\w.]+)\"").findAll(File("src/main/AndroidManifest.xml").readText())
            .map { it.groupValues[1].let { n -> if (n.startsWith(".")) "com.taocrypt.micmask$n" else n } }.toSet()
        assertTrue(".MicMaskApp" in names.map { it.removePrefix("com.taocrypt.micmask") })
        names.forEach { Class.forName(it, false, javaClass.classLoader) }
    }
}
