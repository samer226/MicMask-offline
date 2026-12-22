package com.taocrypt.micmask.ui2

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.inject.OutFilter
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import kotlin.math.roundToInt

/** Round to [step] (0.1 / 0.5 ...) to avoid float tails like 0.30000001 */
internal fun snapTo(v: Float, step: Float): Float = ((v / step).roundToInt() * step).let { (it * 1000f).roundToInt() / 1000f }

private fun parseNumber(text: String): Float? = text.trim().replace('，', '.').replace(',', '.').removePrefix("+").toFloatOrNull()

/** Display for semitones / dB: integers without decimals, otherwise 1 decimal (0.5 steps also use 1) */
internal fun fmtSigned(v: Float): String {
    val r = (v * 10f).roundToInt() / 10f
    val s = if (r == r.roundToInt().toFloat()) r.roundToInt().toString() else "%.1f".format(r)
    return if (r > 0f) "+$s" else s
}

/**
 * Tap the value to type it in (round 6): shared by pitch, tone, file pitch shift and volume gain. Input is rounded to [step] and clamped to [min]..[max];
 * invalid input keeps the dialog open and shows the range.
 */
@Composable
internal fun NumberInputDialog(title: String, unit: String, value: Float, min: Float, max: Float, step: Float, onDismiss: () -> Unit, onOk: (Float) -> Unit) {
    var text by remember { mutableStateOf(fmtSigned(value).removePrefix("+")) }
    var err by remember { mutableStateOf(false) }
    WindowDialog(show = true, title = title, onDismissRequest = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TextField(value = text, onValueChange = { text = it.take(8); err = false }, label = tr("数值（{0}）", unit), singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            Text(tr("范围 {0} ~ {1}，步长 {2}", fmtSigned(min), fmtSigned(max), if (step < 1f) "%.1f".format(step) else step.roundToInt().toString()), fontSize = 13.sp,
                color = if (err) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(tr("取消"), onClick = onDismiss, modifier = Modifier.weight(1f))
                TextButton(tr("确定"), onClick = {
                    val v = parseNumber(text)
                    if (v == null || v.isNaN() || v < min - 1e-4f || v > max + 1e-4f) err = true
                    else { onOk(snapTo(v.coerceIn(min, max), step)); onDismiss() }
                }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
}

/** One notch of the output filter: lowest and highest Hz, the second empty for a single frequency. [onDelete] = null for a new one. [formant] = the range of that formant instead, at least [OutFilter.Formants.MIN] wide */
@Composable
internal fun NotchDialog(old: Pair<Float, Float>?, onDismiss: () -> Unit, onDelete: (() -> Unit)?, formant: String? = null, onOk: (Pair<Float, Float>) -> Unit) {
    fun show(v: Float) = fmtSigned(v).removePrefix("+")
    var from by remember { mutableStateOf(old?.let { show(it.first) } ?: "") }
    var to by remember { mutableStateOf(old?.takeIf { it.second > it.first }?.let { show(it.second) } ?: "") }
    var err by remember { mutableStateOf(false) }
    WindowDialog(show = true, title = if (formant == null) tr("陷波") else tr("{0} 的范围", formant), onDismissRequest = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val keys = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            TextField(value = from, onValueChange = { from = it.take(8); err = false }, label = tr("从（Hz）"), singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = keys)
            TextField(value = to, onValueChange = { to = it.take(8); err = false }, label = if (formant == null) tr("到（Hz，留空 = 只去掉一个频率）") else tr("到（Hz）"), singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = keys)
            Text(if (formant == null) tr("20–20000 Hz，第二个不能比第一个小") else tr("20–20000 Hz，至少宽 200 Hz"), fontSize = 13.sp, color = if (err) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (onDelete != null) TextButton(if (formant == null) tr("删除") else tr("自动"), onClick = { onDelete(); onDismiss() }, modifier = Modifier.weight(1f))
                else TextButton(tr("取消"), onClick = onDismiss, modifier = Modifier.weight(1f))
                TextButton(tr("确定"), onClick = {
                    val a = parseNumber(from); val b = if (to.isBlank()) a else parseNumber(to)
                    if (a == null || b == null || !(a >= OutFilter.NOTCH_MIN && b >= a + (if (formant == null) 0f else OutFilter.Formants.MIN) && b <= 20000f)) err = true else { onOk(a to b); onDismiss() }
                }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
}

/** Whole number input: digits only (at most [maxLen]); null for an empty string; limited to [min]..[max] */
internal fun intInputFilter(s: String, maxLen: Int = 4): String = s.filter { it in '0'..'9' }.take(maxLen)
internal fun parseIntClamped(s: String, min: Int, max: Int): Int? = intInputFilter(s, 9).toIntOrNull()?.coerceIn(min, max)

/**
 * Typing a whole number (volume of sound packs / local audio): whole numbers only, limited to [min]..[max] (no error message); an empty input doesn't close it.
 * Same look and text keys as [NumberInputDialog].
 */
@Composable
internal fun IntInputDialog(title: String, unit: String, value: Int, min: Int, max: Int, onDismiss: () -> Unit, onOk: (Int) -> Unit) {
    var text by remember { mutableStateOf(value.toString()) }
    var err by remember { mutableStateOf(false) }
    WindowDialog(show = true, title = title, onDismissRequest = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TextField(value = text, onValueChange = { text = intInputFilter(it); err = false }, label = tr("数值（{0}）", unit), singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
            Text(tr("范围 {0} ~ {1}，步长 {2}", min.toString(), max.toString(), "1"), fontSize = 13.sp,
                color = if (err) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(tr("取消"), onClick = onDismiss, modifier = Modifier.weight(1f))
                TextButton(tr("确定"), onClick = {
                    val v = parseIntClamped(text, min, max)
                    if (v == null) err = true else { onOk(v); onDismiss() }
                }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
}
