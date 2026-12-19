package com.taocrypt.micmask.ui2

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.UiState
import com.taocrypt.micmask.inject.FxChain
import com.taocrypt.micmask.inject.MicIn
import com.taocrypt.micmask.inject.MicSim
import com.taocrypt.micmask.inject.OutFilter
import com.taocrypt.micmask.inject.PhoneMics
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

private fun pct(v: Float) = "${(v * 100).roundToInt()}%"
private fun db(v: Float) = fmtSigned(v) + " dB"
private fun bandName(hz: Float) = if (hz < 1000f) "${hz.toInt()} Hz" else "${hz.toInt() / 1000} kHz"

/** Frequency slider on the pitch scale; the last step at either end is "off" */
@Composable
private fun HzSlider(help: String, v: Float, lo: Float, hi: Float, off: Float, onChange: (Float) -> Unit) {
    val step = if (hi > 5000f) 100f else 10f
    LabeledSlider(help, if (v == off) tr("关") else "${v.toInt()} Hz", null, ln(v / lo) / ln(hi / lo), 0f..1f) { n ->
        onChange(snapTo(lo * exp(n * ln(hi / lo)), step).coerceIn(lo, hi).let { if (kotlin.math.abs(it - off) <= step) off else it }) }
}

private fun simName(st: UiState): String = if (!st.micSim.on) tr("关") else PhoneMics.ALL.firstOrNull { it.sim == st.micSim }?.let { tr(it.name) } ?: st.micPresets.firstOrNull { it.sim == st.micSim }?.name ?: tr("自定义")

/** Settings: the microphone before the voice change, the microphone others seem to hear, and presets of both */
internal fun LazyListScope.micItems(vm: MainViewModel, st: UiState) {
    item(key = "micin") {
        var f by rememberFold("micin", true); val m = st.micIn
        Column {
            FoldTitle("micin", tr("麦克风"), if (m.off) tr("未改动") else tr("已调整") + " · " + outBandText(m.hp, m.lp), f, help = "麦克风") { f = it }
            if (!f) Card(Modifier.fillMaxWidth().padding(PagePad)) {
                LabeledSlider("麦克风增益", db(m.gain), tr("在变声之前放大或减小你的声音"), m.gain, -24f..24f) { vm.setMic(m.copy(gain = it.roundToInt().toFloat())) }
                LabeledSlider("麦克风噪声门", if (m.gate <= -79f) tr("关") else "${m.gate.toInt()} dB", tr("比这更轻的声音不会通过"), m.gate, -80f..-20f) { vm.setMic(m.copy(gate = it.roundToInt().toFloat())) }
                HzSlider("麦克风最低频率", m.hp, 20f, 2000f, 20f) { vm.setMic(m.copy(hp = it, lp = maxOf(m.lp, minOf(20000f, it + 300f)))) }
                HzSlider("麦克风最高频率", m.lp, 1000f, 20000f, 20000f) { vm.setMic(m.copy(lp = maxOf(it, m.hp + 300f))) }
                if (m.hp > 300f || m.lp < 3400f || m.notch.isNotEmpty()) Text(tr("范围越窄，AI 变声、语音识别和去除旁人声音就越不准"), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 13.sp, color = MiuixTheme.colorScheme.error)
                SwitchPreference(checked = m.cut || m.notch.isNotEmpty(), enabled = m.notch.isEmpty(), onCheckedChange = { vm.setMic(m.copy(cut = it)) }, title = tr("彻底去除范围外的声音"), help = "彻底去除范围外的声音",
                    summary = tr("频带外的声音完全消失，而不只是变小；延迟增加约 40 毫秒"))
                var notch by remember { mutableStateOf<Int?>(null) }
                m.notch.forEachIndexed { i, n -> ArrowPreference(title = tr("去掉 {0}", notchText(n)), help = "麦克风去掉的频率", summary = tr("点按修改或删除"), onClick = { notch = i }) }
                if (m.notch.size < FxChain.NOTCHES) ArrowPreference(title = tr("＋ 去掉一段频率"), help = "麦克风去掉的频率", summary = tr("变声之前就去掉；延迟共约 80 毫秒"), onClick = { notch = m.notch.size })
                notch?.let { i -> val rest = m.notch.filterIndexed { k, _ -> k != i }
                    NotchDialog(m.notch.getOrNull(i), { notch = null }, if (i < m.notch.size) ({ vm.setMic(m.copy(notch = rest)) }) else null) { vm.setMic(m.copy(notch = (rest + it).sortedBy { n -> n.first })) } }
                SwitchPreference(checked = m.hum, onCheckedChange = { vm.setMic(m.copy(hum = it)) }, title = tr("去除麦克风嗡声"), help = "去除麦克风嗡声", summary = tr("去掉电源线的 50 / 60 Hz 嗡声"))
                WindowDropdownPreference(items = listOf(tr("关"), tr("轻度"), tr("强力")), selectedIndex = m.norm, title = tr("自动增益"), help = "自动增益",
                    summary = tr("离麦克风远近不同，声音也一样响"), onSelectedIndexChange = { vm.setMic(m.copy(norm = it)) })
                LabeledSlider("麦克风压缩", pct(m.comp), null, m.comp, 0f..1f) { vm.setMic(m.copy(comp = snapTo(it, 0.05f))) }
                WindowDropdownPreference(items = OutFilter.MAX_DB.map { if (it == 0f) tr("关") else "${it.toInt()} dB" }, selectedIndex = OutFilter.MAX_DB.indexOf(m.max).coerceAtLeast(0), title = tr("麦克风限幅"), help = "麦克风限幅",
                    summary = tr("突然的大声不会超过这个音量"), onSelectedIndexChange = { vm.setMic(m.copy(max = OutFilter.MAX_DB[it])) })
                if (!m.off) TextButton(tr("恢复默认"), onClick = { vm.setMic(MicIn()) }, modifier = Modifier.fillMaxWidth().padding(16.dp))
            }
        }
    }
    item(key = "micsim") {
        var f by rememberFold("micsim", true); val s = st.micSim
        fun set(n: MicSim) = vm.setMic(sim = n.copy(on = true))
        Column {
            FoldTitle("micsim", tr("换一个麦克风"), simName(st), f, help = "换一个麦克风") { f = it }
            if (!f) Card(Modifier.fillMaxWidth().padding(PagePad)) {
                SwitchPreference(checked = s.on, onCheckedChange = { vm.setMic(sim = s.copy(on = it)) }, title = tr("听起来像另一个麦克风"), help = "换一个麦克风",
                    summary = tr("放在变声之后，所有模式、音效和录音都有效"))
                val phones = PhoneMics.ALL; val sel = phones.indexOfFirst { it.sim == s }
                WindowDropdownPreference(items = phones.map { tr(it.name) + if (it.measured) "" else " " + tr("（估计）") } + tr("自定义"), selectedIndex = if (sel < 0) phones.size else sel, title = tr("手机麦克风"), help = "手机麦克风",
                    summary = tr("没有标「估计」的来自真实测量"), onSelectedIndexChange = { i -> phones.getOrNull(i)?.let { set(it.sim) } })
                val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.matchMic(u) }
                ArrowPreference(title = tr("照着一段录音"), help = "照着一段录音", summary = tr("选一段用那部手机录的说话声，30 秒以上最准"), onClick = { pick.launch(arrayOf("audio/*")) })
                if (s.on) {
                    LabeledSlider("麦克风距离", if (s.far == 0f) tr("贴近嘴边") else pct(s.far), null, s.far, 0f..1f) { set(s.copy(far = snapTo(it, 0.05f))) }
                    LabeledSlider("麦克风底噪", if (s.noise <= -89f) tr("关") else "${s.noise.toInt()} dB", null, s.noise, -90f..-30f) { set(s.copy(noise = it.roundToInt().toFloat())) }
                    LabeledSlider("内置压缩", pct(s.comp), null, s.comp, 0f..1f) { set(s.copy(comp = snapTo(it, 0.05f))) }
                    LabeledSlider("过载失真", pct(s.drive), null, s.drive, 0f..1f) { set(s.copy(drive = snapTo(it, 0.05f))) }
                    WindowDropdownPreference(items = MicSim.RATES.map { if (it == 0) tr("不改变") else "$it Hz" }, selectedIndex = s.rate, title = tr("硬件采样率"), help = "硬件采样率",
                        summary = tr("旧设备采样率低，高频会消失"), onSelectedIndexChange = { set(s.copy(rate = it)) })
                    HzSlider("硬件最低频率", s.hp, 20f, 2000f, 20f) { set(s.copy(hp = it, lp = maxOf(s.lp, minOf(20000f, it + 300f)))) }
                    HzSlider("硬件最高频率", s.lp, 1000f, 20000f, 20000f) { set(s.copy(lp = maxOf(it, s.hp + 300f))) }
                    var tone by remember { mutableStateOf(false) }
                    ArrowPreference(title = tr("音色曲线"), help = "音色曲线", summary = if (tone) tr("收起") else tr("12 个频段，各自增减"), onClick = { tone = !tone })
                    if (tone) MicSim.BANDS.forEachIndexed { i, hz ->
                        LabeledSlider("音色曲线", bandName(hz) + "  " + db(s.curve[i]), null, s.curve[i], -MicSim.MAX_DB..MicSim.MAX_DB) { v -> set(s.copy(curve = s.curve.mapIndexed { k, o -> if (k == i) snapTo(v, 0.5f) else o })) } }
                }
            }
        }
    }
    item(key = "micpre") {
        var f by rememberFold("micpre", true); var ask by remember { mutableStateOf(false) }
        Column {
            FoldTitle("micpre", tr("麦克风预设"), tr("{0} 个", st.micPresets.size), f, help = "麦克风预设") { f = it }
            if (!f) Card(Modifier.fillMaxWidth().padding(PagePad)) {
                st.micPresets.forEach { p -> val on = p.input == st.micIn && p.sim == st.micSim
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton((if (on) "✓ " else "") + p.name, onClick = { vm.setMic(p.input, p.sim) }, modifier = Modifier.weight(1f))
                        TextButton(tr("删除"), onClick = { vm.deleteMicPreset(p.name) })
                    } }
                ArrowPreference(title = tr("＋ 保存当前麦克风设置"), help = "麦克风预设", summary = tr("把上面两页一起存成一个预设"), onClick = { ask = true })
            }
        }
        if (ask) { var name by remember { mutableStateOf("") }
            WindowDialog(show = true, title = tr("保存当前麦克风设置"), onDismissRequest = { ask = false }) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextField(value = name, onValueChange = { name = it.take(40) }, label = tr("名称"), singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(tr("取消"), onClick = { ask = false }, modifier = Modifier.weight(1f))
                        TextButton(tr("保存"), enabled = name.isNotBlank(), onClick = { vm.saveMicPreset(name); ask = false }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                    }
                } } }
    }
}
