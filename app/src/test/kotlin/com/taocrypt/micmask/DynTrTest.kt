package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Test

class DynTrTest {
    private val t = DynTr(mapOf(
        "推理没在运行" to "Inference isn't running",
        "失败：{0}" to "Failed: {0}",
        "推理加载卡住（{0}s），正在重启注入服务" to "Inference load stuck ({0}s), restarting the injector",
        "已导入 {0} 个模型文件" to "Imported {0} model files",
        "设备" to "Device",
        "未知" to "unknown",
        "空值" to "",
    ))

    @Test fun exact() = assertEquals("Inference isn't running", t.tr("推理没在运行"))

    @Test fun nonChinesePassesThrough() = assertEquals("plain text", t.tr("plain text"))

    @Test fun keepsSurroundingWhitespace() = assertEquals("  Inference isn't running\n", t.tr("  推理没在运行\n"))

    @Test fun templateWithNestedTemplate() =
        assertEquals("Failed: Inference load stuck (12s), restarting the injector", t.tr("失败：推理加载卡住（12s），正在重启注入服务"))

    @Test fun templateArgumentTranslated() = assertEquals("Failed: Inference isn't running", t.tr("失败：推理没在运行"))

    @Test fun splitsOnSeparators() = assertEquals("Device · unknown\nImported 3 model files", t.tr("设备 · 未知\n已导入 3 个模型文件"))

    @Test fun untranslatableUnchanged() = assertEquals("完全没有的句子", t.tr("完全没有的句子"))

    @Test fun emptyTranslationIgnored() = assertEquals("空值", t.tr("空值"))

    @Test fun cachedResultStable() { repeat(3) { assertEquals("Imported 7 model files", t.tr("已导入 7 个模型文件")) } }
}
