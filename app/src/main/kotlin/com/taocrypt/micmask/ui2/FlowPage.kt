package com.taocrypt.micmask.ui2

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.UiState
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

private fun secs(v: Float) = tr("{0} 秒", "%.1f".format(java.util.Locale.US, v))

/** Settings: when things are said, and what is heard while the user or the voice changer is silent */
internal fun LazyListScope.flowItems(vm: MainViewModel, st: UiState) {
    val c = st.flow
    item(key = "rhythm") {
        var f by rememberFold("rhythm", true)
        Column {
            val now = listOfNotNull(if (c.rhythm > 0f) "${(c.rhythm * 100).roundToInt()}%" else if (st.hideSpeech) tr("由「躲开语音分析」打开") else null,
                if (c.speed != 1f) tr("语速 {0}%", (c.speed * 100).roundToInt()) else null, if (c.air > 0f) tr("自动换气") else null)
            FoldTitle("rhythm", tr("说话节奏"), now.joinToString(" · ").ifEmpty { tr("关") }, f, help = "说话节奏") { f = it }
            if (!f) Card(Modifier.fillMaxWidth().padding(PagePad)) {
                LabeledSlider("节奏变化", "${(c.rhythm * 100).roundToInt()}%", tr("随机停顿，语速和音长不断变化"), c.rhythm, 0f..1f) { vm.setFlow(c.copy(rhythm = snapTo(it, 0.05f))) }
                LabeledSlider("实时语速", "${(c.speed * 100).roundToInt()}%", tr("说得更慢会积累延迟，停顿时再追回来；更快最多需要半秒提前量"), c.speed, 0.8f..1.2f) { vm.setFlow(c.copy(speed = snapTo(it, 0.05f))) }
                LabeledSlider("自动换气", if (c.air <= 0f) tr("关") else "${(c.air * 100).roundToInt()}%", tr("说完一段话后，在停顿里加入轻轻的吸气声"), c.air, 0f..1f) { vm.setFlow(c.copy(air = snapTo(it, 0.05f))) }
                if (c.air > 0f) LabeledSlider("换气音量", "${c.airDb.roundToInt()} dB", tr("和你说话的音量相比"), c.airDb, -36f..-18f) { vm.setFlow(c.copy(airDb = it.roundToInt().toFloat())) }
                LabeledSlider("最长延迟", secs(c.maxDelay), tr("实时说话只能往后推，所以对方会晚听到这么久"), c.maxDelay, 0.2f..5f) { vm.setFlow(c.copy(maxDelay = snapTo(it, 0.1f))) }
            }
        }
    }
    item(key = "cover") {
        var f by rememberFold("cover", true); val n = vm.coverSounds(st.liveMode, st).size
        Column {
            FoldTitle("cover", tr("掩护录音"), tr("当前声音有 {0} 段", n), f, help = "掩护录音") { f = it }
            if (!f) Card(Modifier.fillMaxWidth().padding(PagePad)) {
                LabeledSlider("自动掩护", if (c.coverAfter <= 0f) tr("关") else tr("{0} 毫秒后", c.coverAfter.roundToInt()), tr("变声没有声音超过这么久，就自动播放一段"), c.coverAfter, 0f..3000f) {
                    vm.setFlow(c.copy(coverAfter = snapTo(it, 100f).let { v -> if (v < 200f) 0f else v })) }
                if (n == 0) Text(tr("这个声音还没有掩护录音：先录一段，存到录音库时打开「可用来掩护」"), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
    }
    item(key = "talk") {
        var f by rememberFold("talk", true); val kinds = listOf(tr("关"), tr("低声咕哝"), tr("自己的短录音"), tr("两者都用"))
        Column {
            FoldTitle("talk", tr("填补停顿"), kinds[c.talk.coerceIn(0, 3)], f, help = "填补停顿") { f = it }
            if (!f) Card(Modifier.fillMaxWidth().padding(PagePad)) {
                WindowDropdownPreference(items = kinds, selectedIndex = c.talk.coerceIn(0, 3), title = tr("用什么填补"), help = "用什么填补", summary = tr("对方也会听到"), onSelectedIndexChange = { vm.setFlow(c.copy(talk = it)) })
                if (c.talk > 0) {
                    LabeledSlider("填补音量", "${c.talkDb.roundToInt()} dB", tr("和你说话的音量相比"), c.talkDb, -40f..-6f) { vm.setFlow(c.copy(talkDb = it.roundToInt().toFloat())) }
                    LabeledSlider("停顿多久后填补", secs(c.talkEvery), null, c.talkEvery, 0.5f..10f) { vm.setFlow(c.copy(talkEvery = snapTo(it, 0.5f))) }
                    LabeledSlider("最长填补", secs(c.talkLongest), tr("之后保持安静，直到你再说话"), c.talkLongest, 1f..60f) { vm.setFlow(c.copy(talkLongest = it.roundToInt().toFloat())) }
                }
            }
        }
    }
}
