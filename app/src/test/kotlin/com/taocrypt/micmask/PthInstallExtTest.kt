package com.taocrypt.micmask

import org.junit.Test
import java.io.File
import java.nio.file.AccessDeniedException
import java.nio.file.Files

/** pth installation must still complete when the external private directory is not writable (real-device log: deleting the old external copy threw AccessDeniedException) */
class PthInstallExtTest {
    private fun stage(dir: File, voice: String, tag: String) {
        val ready = File(dir, ".pth-ready").apply { mkdirs() }
        for (s in PthInstall.suffixes) File(ready, voice + s).writeBytes(ByteArray(4096) { tag[0].code.toByte() })
        File(ready, "voice").writeText(voice)
    }

    @Test
    fun recoverFinishesWhenExternalDeleteThrows() {
        val root = Files.createTempDirectory("pthext").toFile()
        try {
            val internal = File(root, "int").apply { mkdirs() }
            val external = File(root, "ext").apply { mkdirs() }
            val voice = "塔菲"
            // the external side has an old copy of the same name (visible, cannot be deleted)
            for (s in PthInstall.suffixes) File(external, voice + s).writeBytes(ByteArray(2048) { 7 })
            stage(internal, voice, "N")
            val logs = ArrayList<String>()
            PthInstall.recover(internal, external, { logs += it }) { p -> throw AccessDeniedException(p.toString()) }
            // internal files are in place, the marker and the ready directory are cleared
            for (s in PthInstall.suffixes) {
                val f = File(internal, voice + s)
                check(f.isFile && f.length() == 4096L && f.readBytes()[0] == 'N'.code.toByte()) { "内部文件应就位：${f.name}" }
            }
            check(!File(internal, ".pth-ready/voice").exists()) { "marker 应已删除" }
            check(!File(internal, ".pth-ready").exists()) { "ready 目录应已删除" }
            // one line is logged for each old copy that cannot be deleted, with the path and exception type
            check(logs.size == PthInstall.suffixes.size) { "日志行数：$logs" }
            check(logs.all { "AccessDeniedException" in it && external.path in it }) { "日志应含路径与异常类型：$logs" }
            // the old external copy is recorded in the manifest → lookup prefers internal
            check(PthInstall.staleExternal(internal, external) == PthInstall.suffixes.map { voice + it }.toSet())
            // recovering again is a no-op (no more refreshing of "pending voice installs")
            PthInstall.recover(internal, external, { logs += "again:$it" }) { error("不应再删") }
            check(logs.none { it.startsWith("again:") })
            // after the old external copy is replaced or deleted, the manifest entry is invalidated automatically
            val a = File(external, voice + PthInstall.suffixes[0])
            a.writeBytes(ByteArray(3000) { 1 })
            File(external, voice + PthInstall.suffixes[1]).delete()
            check(PthInstall.staleExternal(internal, external).isEmpty()) { "换过 / 删掉的外部文件不再算旧副本" }
            check(!File(internal, PthInstall.STALE).exists())
        } finally { root.deleteRecursively() }
    }

    @Test
    fun externalDeleteFailureWithoutVisibleCopyLeavesNoList() {
        val root = Files.createTempDirectory("pthext2").toFile()
        try {
            val internal = File(root, "int").apply { mkdirs() }
            val external = File(root, "ext")   // does not exist (real device: the directory cannot be read, and exists is also false)
            stage(internal, "v1", "M")
            val logs = ArrayList<String>()
            PthInstall.recover(internal, external, { logs += it }) { p -> throw SecurityException("denied $p") }
            check(!File(internal, ".pth-ready").exists())
            check(PthInstall.suffixes.all { File(internal, "v1$it").length() == 4096L })
            check(logs.size == 2 && logs.all { "SecurityException" in it })
            check(!File(internal, PthInstall.STALE).exists())
        } finally { root.deleteRecursively() }
    }

    @Test
    fun normalDeleteStillRemovesExternalCopy() {
        val root = Files.createTempDirectory("pthext3").toFile()
        try {
            val internal = File(root, "int").apply { mkdirs() }
            val external = File(root, "ext").apply { mkdirs() }
            for (s in PthInstall.suffixes) File(external, "v2$s").writeBytes(ByteArray(2048))
            stage(internal, "v2", "K")
            val logs = ArrayList<String>()
            PthInstall.recover(internal, external, { logs += it })
            check(logs.isEmpty()) { "$logs" }
            check(PthInstall.suffixes.none { File(external, "v2$it").exists() })
            check(!File(internal, ".pth-ready").exists())
        } finally { root.deleteRecursively() }
    }

    @Test
    fun extDirProbe() {
        val root = Files.createTempDirectory("extprobe").toFile()
        try {
            check(ExtDirCheck.unwritable(null) == null)
            check(ExtDirCheck.unwritable(File(root, "missing")) == null)
            check(ExtDirCheck.unwritable(root) == null)
            check(root.list()!!.isEmpty()) { "探针文件应已删除" }
            // if the unit test is not running as root, after removing write permission it should report not writable
            if (System.getProperty("user.name") != "root" && root.setWritable(false, false)) {
                try { check(ExtDirCheck.unwritable(root)?.contains("AccessDeniedException") == true) }
                finally { root.setWritable(true, false) }
            }
        } finally { root.deleteRecursively() }
    }
}
