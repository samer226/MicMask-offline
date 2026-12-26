package com.taocrypt.micmask.ui2

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.inject.Expr
import com.taocrypt.micmask.inject.ExprSel
import com.taocrypt.micmask.inject.Expression
import com.taocrypt.micmask.inject.FxSpec
import com.taocrypt.micmask.inject.Spec
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/*
 * Generic controls for every parameter in FxSpec: one slider per value with a help button, tap the number to type an exact value,
 * "Reset" appears once it differs from the default. Frequencies use a logarithmic slider so low frequencies get fine control.
 */

private val Pad = PaddingValues(horizontal = 12.dp)

/** Value as shown to the user (amounts and ratios as %) */
internal fun specToDisplay(s: Spec, v: Float): Float = when (s.unit) { "%", "x" -> v * 100f; else -> v }
internal fun specFromDisplay(s: Spec, d: Float): Float = when (s.unit) { "%", "x" -> d / 100f; else -> d }
private fun specStep(s: Spec): Float = when (s.unit) { "st", "hz1", "ms1", "q", "wave" -> 0.1f; "dB" -> 0.5f; else -> 1f }

private val NOTE_NAMES = listOf("C", "C♯", "D", "E♭", "E", "F", "F♯", "G", "A♭", "A", "B♭", "B")
private val SCALE_NAMES = listOf("半音阶（全部音）", "大调", "小调", "五声音阶", "布鲁斯")
private val CHORD_NAMES = listOf("单音", "八度", "五度（强力和弦）", "大三和弦", "小三和弦")
private val ROBOT_NAMES = listOf("关", "低两个八度", "低一个八度", "固定在调的音", "高一个八度")
private val HARM_NAMES = listOf("自己设定的声部", "上下八度和五度", "上下八度", "低八度", "高八度", "五度", "三度", "三度和五度", "三度和低五度", "七和弦", "七和弦（低七度）")
private val WAVE_NAMES = listOf("薄锯齿波", "锯齿波", "方波", "脉冲波", "噪声")
private val BEAT_NAMES = listOf("1/16", "1/8", "1/8.", "1/4", "1/2")
private fun isLog(s: Spec) = s.unit == "Hz" || s.unit == "hicut"

internal fun specShow(s: Spec, v: Float): String = when (s.unit) {
    "%" -> { val d = (v * 100).roundToInt(); if (s.min < 0f && d > 0) "+$d%" else "$d%" }
    "x" -> "${(v * 100).roundToInt()}%"
    "st" -> tr("{0} 半音", fmtSigned(v))
    "dB" -> "${fmtSigned(v)} dB"
    "Hz" -> "${v.roundToInt()} Hz"
    "hz1" -> "%.1f Hz".format(v)
    "ms" -> "${v.roundToInt()} ms"
    "ms1" -> "%.1f ms".format(v)
    "q" -> "Q %.1f".format(v)
    "gate" -> if (v <= -79f) tr("关") else "${v.roundToInt()} dB"
    "lowcut" -> if (v <= 25f) tr("关") else "${v.roundToInt()} Hz"
    "hicut" -> if (v >= 19900f) tr("关") else "${v.roundToInt()} Hz"
    "key" -> NOTE_NAMES[v.roundToInt().coerceIn(0, 11)]
    "scale" -> tr(SCALE_NAMES[v.roundToInt().coerceIn(0, SCALE_NAMES.lastIndex)])
    "chord" -> tr(CHORD_NAMES[v.roundToInt().coerceIn(0, CHORD_NAMES.lastIndex)])
    "onoff" -> if (v >= 0.5f) tr("开") else tr("关")
    "robot" -> tr(ROBOT_NAMES[v.roundToInt().coerceIn(0, ROBOT_NAMES.lastIndex)])
    "harm" -> tr(HARM_NAMES[v.roundToInt().coerceIn(0, HARM_NAMES.lastIndex)])
    "wave" -> { val i = (v + 0.05f).toInt().coerceIn(0, WAVE_NAMES.lastIndex); val part = ((v - i) * 100).roundToInt()
        tr(WAVE_NAMES[i]) + if (part < 5) "" else " → ${tr(WAVE_NAMES[i + 1])} $part%" }
    "bpm" -> "${v.roundToInt()} BPM"
    "beat" -> v.roundToInt().let { if (it == 0) tr("关") else BEAT_NAMES[it - 1] }
    "note" -> v.roundToInt().let { if (it < 36) tr("跟随你的音高") else NOTE_NAMES[it % 12] + (it / 12 - 1) }
    else -> "%.2f".format(v)
}

internal fun unitName(s: Spec): String = when (s.unit) {
    "%", "x" -> "%"; "st" -> tr("半音"); "dB", "gate" -> "dB"; "ms", "ms1" -> "ms"; "q" -> "Q"; "key", "scale", "chord", "note", "onoff", "robot", "harm", "wave", "beat" -> ""; "bpm" -> "BPM"; else -> "Hz"
}

private fun toNorm(s: Spec, v: Float): Float =
    (if (isLog(s)) (ln(v / s.min) / ln(s.max / s.min)) else (v - s.min) / (s.max - s.min)).coerceIn(0f, 1f)

private fun fromNorm(s: Spec, n: Float): Float {
    val raw = if (isLog(s)) s.min * exp(n * ln(s.max / s.min)) else s.min + (s.max - s.min) * n
    val step = specStep(s)
    return specFromDisplay(s, snapTo(specToDisplay(s, raw), step)).coerceIn(s.min, s.max)
}

/** One slider for [s]; [values] is the mode's array (basic = st.fx, sound card = st.fxCard) */
@Composable
internal fun SpecSlider(vm: MainViewModel, values: List<Float>, mode: Int, s: Spec) {
    val v = values.getOrElse(s.idx) { s.def }
    var input by remember { mutableStateOf(false) }
    Column(Modifier.padding(vertical = 5.dp)) {
        ControlHead(s.label, specShow(s, v), onReset = if (v != s.def) ({ vm.setFx(mode, s.idx, s.def) }) else null) { input = true }
        Slider(value = toNorm(s, v), onValueChange = { vm.setFx(mode, s.idx, fromNorm(s, it)) })
    }
    if (input) NumberInputDialog(tr(s.label), unitName(s), specToDisplay(s, v), specToDisplay(s, s.min), specToDisplay(s, s.max), specStep(s),
        { input = false }) { vm.setFx(mode, s.idx, specFromDisplay(s, it).coerceIn(s.min, s.max)) }
}

/**
 * Card with every parameter of [group] (main ones first, the rest under "Advanced"), plus optional [extra]
 * content and a footnote. "Reset" puts the whole group back to its defaults and is shown once something was changed.
 */
@Composable
internal fun SpecCard(vm: MainViewModel, values: List<Float>, mode: Int, group: Int, note: String? = null,
                      extra: (@Composable () -> Unit)? = null) {
    val specs = FxSpec.ALL.filter { it.group == group }
    val main = specs.filter { !it.adv }; val adv = specs.filter { it.adv }
    var open by rememberSaveable(group, mode) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().padding(Pad).animateContentSize()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            main.forEach { SpecSlider(vm, values, mode, it) }
            extra?.invoke()
            if (adv.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (open) tr("▾ 高级设置") else tr("▸ 高级设置"), Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        color = MiuixTheme.colorScheme.primary)
                }
                if (open) adv.forEach { SpecSlider(vm, values, mode, it) }
            }
            // The individual formants and vowels sit inside the resonance card, so they are reset with it
            val resettable = if (group == FxSpec.G_RESONANCE) specs + FxSpec.ALL.filter { it.group == FxSpec.G_FORMANTS || it.group == FxSpec.G_VOWELS } else specs
            if (resettable.any { values.getOrElse(it.idx) { _ -> it.def } != it.def }) Text(tr("本组全部复位"), Modifier.fillMaxWidth()
                .clickable { vm.setFxMany(mode, resettable.associate { it.idx to it.def }) }.padding(vertical = 8.dp), fontSize = 14.sp, color = MiuixTheme.colorScheme.primary)
            if (note != null) { Spacer(Modifier.height(4.dp)); Text(note, fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary) }
        }
    }
}

/** Expandable block inside a card (used for the individual formants and vowels) */
@Composable
internal fun SpecExpander(vm: MainViewModel, values: List<Float>, mode: Int, title: String, group: Int,
                          note: String = tr("每个共振峰可单独调整：频率偏移（半音）、强度（dB）、中心位置（Hz）。点数值可直接输入。")) {
    var open by rememberSaveable(title, mode) { mutableStateOf(false) }
    Column(Modifier.animateContentSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (open) "▾ ${tr(title)}" else "▸ ${tr(title)}", Modifier.weight(1f).clickable { open = !open }.padding(vertical = 8.dp),
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MiuixTheme.colorScheme.primary)
            HelpIcon(title)
        }
        if (open) {
            FxSpec.ALL.filter { it.group == group && !it.adv }.forEach { SpecSlider(vm, values, mode, it) }
            FxSpec.ALL.filter { it.group == group && it.adv }.forEach { SpecSlider(vm, values, mode, it) }
            Text(note,
                fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}

/**
 * Emoji buttons for emotion (one), speaking style (one) and conditions (several), each with an intensity slider.
 * They are layers on top of the sliders: the sliders keep their values, and clearing a layer restores the voice. [ai]: only the conditions an AI voice can have.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExpressionCard(vm: MainViewModel, sel: ExprSel, ai: Boolean = false) {
    val primary = MiuixTheme.colorScheme.primary
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    @Composable fun Head(help: String, list: List<Expr>) = Row(Modifier.padding(top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(tr(help), Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        HelpIcon(help) { exprHelp(list) }
    }
    /** What the chosen ones sound like, so nobody has to open the help for it */
    @Composable fun About(keys: Collection<String>) = keys.forEach {
        Text("${tr(it)}: ${EXPR_ABOUT[it].orEmpty()}", Modifier.padding(top = 6.dp), fontSize = 12.sp, color = summary)
    }
    @Composable fun Grid(list: List<Expr>, isOn: (String) -> Boolean, onTap: (String) -> Unit) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            list.forEach { e ->
                val on = isOn(e.key)
                Text("${e.emoji} ${tr(e.key)}", maxLines = 1, fontSize = 13.sp,
                    color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(if (on) primary else MiuixTheme.colorScheme.secondaryContainer)
                        .clickable { onTap(e.key) }.padding(horizontal = 12.dp, vertical = 7.dp))
            }
        }
    }
    @Composable fun Amount(v: Float, onChange: (Float) -> Unit) {
        ControlHead("强度", "${(v * 100).roundToInt()}%", Modifier.padding(top = 8.dp), onReset = if (v != 1f) ({ onChange(1f) }) else null)
        Slider(value = v, onValueChange = { onChange(snapTo(it, 0.05f)) }, valueRange = 0f..Expression.MAX_AMT)
    }
    Card(Modifier.fillMaxWidth().padding(Pad).animateContentSize()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            if (!ai) {
                Head("情绪", Expression.EMOTIONS)
                Grid(Expression.EMOTIONS, { it == sel.emo }) { k -> vm.setExpr(sel.copy(emo = if (k == sel.emo) "" else k)) }
                if (sel.emo.isNotEmpty()) { About(listOf(sel.emo)); Amount(sel.emoAmt) { vm.setExpr(sel.copy(emoAmt = it)) } }
                Head("说话风格", Expression.STYLES)
                Grid(Expression.STYLES, { it == sel.style }) { k -> vm.setExpr(sel.copy(style = if (k == sel.style) "" else k)) }
                if (sel.style.isNotEmpty()) { About(listOf(sel.style)); Amount(sel.styleAmt) { vm.setExpr(sel.copy(styleAmt = it)) } }
                Head("口音（轻微）", Expression.ACCENTS)
                Grid(Expression.ACCENTS, { it == sel.accent }) { k -> vm.setExpr(sel.copy(accent = if (k == sel.accent) "" else k)) }
                if (sel.accent.isNotEmpty()) { About(listOf(sel.accent)); Amount(sel.accentAmt) { vm.setExpr(sel.copy(accentAmt = it)) } }
            }
            val conditions = if (ai) Expression.AI_CONDITIONS else Expression.CONDITIONS; val chosen = conditions.map { it.key }.filter { it in sel.cond }
            Head("身体状况（可多选）", conditions)
            Grid(conditions, { it in sel.cond }) { k -> vm.setExpr(sel.copy(cond = if (k in sel.cond) sel.cond - k else sel.cond + k)) }
            if (chosen.isNotEmpty()) { About(chosen); Amount(sel.condAmt) { vm.setExpr(sel.copy(condAmt = it)) } }
            Spacer(Modifier.height(8.dp))
            if (ai) Text(tr("这几项改变的是说话方式，不是音色，所以 AI 声音也能用。普通变声里选的也是同一份。"), fontSize = 12.sp, color = summary)
            else Text(tr("点一下选择，再点一下取消；强度 100% 为标准，最高 150%。效果叠加在下面的滑块之上（滑块数值不变），会改变语调、语尾、重音、音量起伏、气息、力度、音色等；语速和停顿只对录音变声生效。"),
                fontSize = 12.sp, color = summary)
            if (!ai && sel.active) Text(tr("全部清除"), Modifier.padding(top = 8.dp).clickable { vm.setExpr(ExprSel()) }, fontSize = 14.sp, color = primary)
        }
    }
}
