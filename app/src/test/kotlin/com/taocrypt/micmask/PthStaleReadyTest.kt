package com.taocrypt.micmask

import org.junit.Test
import java.io.File
import java.nio.file.Files

/** alpha.4 real device: the .pth-ready (voice=塔菲) file left over from the alpha.3 failure is missing, recover keeps throwing → afterwards importing any voice fails (pure logic, no tr()) */
class PthStaleReadyTest {
    private fun tmp(block: (File, File) -> Unit) {
        val root = Files.createTempDirectory("pthstale").toFile()
        try { block(File(root, "int").apply { mkdirs() }, File(root, "ext").apply { mkdirs() }) } finally { root.deleteRecursively() }
    }

    private fun staged(dir: File, voice: String, tag: Byte): File {
        val st = Files.createTempDirectory(dir.toPath(), ".pth-stage-").toFile()
        for (s in PthInstall.suffixes) File(st, voice + s).writeBytes(ByteArray(4096) { tag })
        return st
    }

    @Test
    fun staleReadyMissingEverywhereIsDiscardedThenPublishSucceeds() = tmp { internal, external ->
        // leftover: marker=塔菲, ready holds only the power-saving tier, the standard tier is in neither ready nor the internal directory (the situation in the real-device log)
        val ready = File(internal, ".pth-ready").apply { mkdirs() }
        File(ready, "voice").writeText("塔菲")
        File(ready, "塔菲" + PthInstall.suffixes[1]).writeBytes(ByteArray(4096) { 3 })
        val logs = ArrayList<String>()
        PthInstall.recover(internal, external, { logs += it })   // does not throw
        check(!ready.exists()) { "残留 ready 应整个删掉" }
        check(PthInstall.suffixes.none { File(internal, "塔菲$it").exists() }) { "不完整的残留不应装进内部目录" }
        check(logs.size == 1 && "塔菲" in logs[0] && "塔菲" + PthInstall.suffixes[0] in logs[0]) { "应记一行含 voice 与缺的文件：$logs" }
        // recovering again is a no-op (no repeated log spam at startup)
        PthInstall.recover(internal, external, { logs += "again:$it" })
        check(logs.none { it.startsWith("again:") })
        // afterwards importing another voice completes normally
        PthInstall.publish(internal, external, staged(internal, "高松灯", 9), "高松灯")
        check(PthInstall.suffixes.all { File(internal, "高松灯$it").length() == 4096L })
        check(!File(internal, ".pth-ready").exists())
    }

    @Test
    fun publishSucceedsWithStaleReadyStillPresent() = tmp { internal, external ->
        // when the recover at the start of publish meets leftovers: the leftovers are discarded and the new import (same name 塔菲) completes as usual
        val ready = File(internal, ".pth-ready").apply { mkdirs() }
        File(ready, "voice").writeText("塔菲")
        val logs = ArrayList<String>()
        L.sink = { _, m -> synchronized(logs) { logs += m } }   // publish goes through the default L.w, which does not touch android.util.Log on the JVM
        try { PthInstall.publish(internal, external, staged(internal, "塔菲", 5), "塔菲") } finally { L.sink = null }
        check(PthInstall.suffixes.all { File(internal, "塔菲$it").let { f -> f.length() == 4096L && f.readBytes()[0] == 5.toByte() } })
        check(!File(internal, ".pth-ready").exists())
        check(logs.size == 1 && "discarded" in logs[0] && "voice=塔菲" in logs[0]) { "$logs" }
    }

    @Test
    fun onlySecondTierLeftWhileFirstStillInReadyIsDiscarded() = tmp { internal, external ->
        // the standard tier is in ready but the power-saving tier is not in ready (even if the internal directory has an old power-saving tier): not a legal intermediate state, discard; old internal files are left alone
        val ready = File(internal, ".pth-ready").apply { mkdirs() }
        File(ready, "voice").writeText("v3")
        File(ready, "v3" + PthInstall.suffixes[0]).writeBytes(ByteArray(4096) { 1 })
        File(internal, "v3" + PthInstall.suffixes[1]).writeBytes(ByteArray(2048) { 2 })
        val logs = ArrayList<String>()
        PthInstall.recover(internal, external, { logs += it })
        check(!ready.exists())
        check(!File(internal, "v3" + PthInstall.suffixes[0]).exists())
        check(File(internal, "v3" + PthInstall.suffixes[1]).length() == 2048L) { "内部已有文件不应被删" }
        check(logs.size == 1 && "v3" + PthInstall.suffixes[1] in logs[0]) { "$logs" }
    }

    @Test
    fun midMoveCrashStillRecovers() = tmp { internal, external ->
        // legal intermediate state: the standard tier has been moved to internal, the power-saving tier is still in ready → finish installing as usual
        val ready = File(internal, ".pth-ready").apply { mkdirs() }
        File(ready, "voice").writeText("v4")
        File(internal, "v4" + PthInstall.suffixes[0]).writeBytes(ByteArray(4096) { 1 })
        File(ready, "v4" + PthInstall.suffixes[1]).writeBytes(ByteArray(4096) { 2 })
        val logs = ArrayList<String>()
        PthInstall.recover(internal, external, { logs += it })
        check(!ready.exists())
        check(PthInstall.suffixes.all { File(internal, "v4$it").length() == 4096L })
        check(logs.isEmpty()) { "$logs" }
    }

    @Test
    fun readyWithoutMarkerButFilesIsDiscarded() = tmp { internal, external ->
        val ready = File(internal, ".pth-ready").apply { mkdirs() }
        File(ready, "x" + PthInstall.suffixes[0]).writeBytes(ByteArray(10))
        val logs = ArrayList<String>()
        PthInstall.recover(internal, external, { logs += it })
        check(!ready.exists())
        check(logs.size == 1 && "voice marker" in logs[0]) { "$logs" }
    }
}
