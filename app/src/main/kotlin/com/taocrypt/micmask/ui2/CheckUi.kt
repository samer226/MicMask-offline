package com.taocrypt.micmask.ui2

import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taocrypt.micmask.CheckItem
import com.taocrypt.micmask.CheckState
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.TextState
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

private val Warn = Color(0xFFE5484D)

/** Below a finished recording: opens the check */
@Composable
internal fun CheckButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) { HelpIcon("发送前检查"); TextButton(tr("发送前检查"), onClick = onClick, modifier = Modifier.weight(1f)) }
}

/** The check and the text of a recording, over whatever page is open */
@Composable
internal fun CheckDialogs(vm: MainViewModel) {
    val c by vm.sendCheck.check.collectAsStateWithLifecycle(); val t by vm.sendCheck.text.collectAsStateWithLifecycle()
    c?.let { CheckDialog(vm, it) }
    t?.let { TextDialog(vm, it) }
}

@Composable
private fun CheckDialog(vm: MainViewModel, c: CheckState) {
    val done = c.answers.size == CheckItem.entries.size; val send = c.of.send
    // a sentence that waits to be sent must not get lost by a tap next to the dialog
    WindowDialog(show = true, title = tr("发送前检查"), summary = c.of.name, onDismissRequest = { if (send == null) vm.sendCheck.close() }) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CheckItem.entries.forEach { q ->
                    val a = c.answers[q]
                    Row {
                        Text(when (a?.good) { true -> "✓"; false -> "⚠"; null -> if (a == null) "…" else "–" }, Modifier.padding(end = 10.dp), fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                            color = when (a?.good) { true -> MiuixTheme.colorScheme.primary; false -> Warn; null -> MiuixTheme.colorScheme.onSurfaceVariantSummary })
                        Column {
                            Text(when (q) { CheckItem.VOICE -> tr("还能认出你的声音吗？"); CheckItem.PLACE -> tr("背景里能听出你在哪里吗？"); CheckItem.WORDS -> tr("说到名字、号码或地址了吗？"); CheckItem.FILE -> tr("文件名会泄露什么吗？") },
                                fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(when { a == null -> tr("正在检查…"); a.good == null -> tr("没能检查：{0}", a.text); else -> a.text }, fontSize = 13.sp)
                        }
                    }
                }
                if (c.said.isNotEmpty()) SelectionContainer { Text(buildAnnotatedString { c.said.forEachIndexed { i, l -> if (i > 0) append('\n'); val at = length; append(l)
                    c.marks[i].forEach { addStyle(SpanStyle(color = Warn, fontWeight = FontWeight.SemiBold), at + it.first, at + it.last + 1) } } }, fontSize = 14.sp) }
            }
            if (!done) LinearProgressIndicator(progress = (c.answers.size + c.at) / CheckItem.entries.size)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                HelpIcon("发送前检查")
                if (send != null) {
                    TextButton(tr("不发"), onClick = { vm.sendCheck.close() }, modifier = Modifier.weight(1f))
                    TextButton(tr("发送这句"), onClick = { vm.sendCheck.close(); send() }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                } else {
                    TextButton(if (done) tr("关闭") else tr("取消"), onClick = { vm.sendCheck.close() }, modifier = Modifier.weight(1f))
                    TextButton(tr("分享"), onClick = { vm.sendCheck.close(); vm.shareChecked(c.of) }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
}

@Composable
private fun TextDialog(vm: MainViewModel, t: TextState) {
    val ctx = LocalContext.current; val x = t.text; val close = { vm.sendCheck.close() }
    WindowDialog(show = true, title = tr("录音的文字"), summary = t.name, onDismissRequest = close) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (x == null) { Text(tr("正在听写…"), fontSize = 13.sp); LinearProgressIndicator(progress = t.at) }
            if (t.error.isNotEmpty()) Text(t.error, fontSize = 13.sp)
            if (!x.isNullOrEmpty()) SelectionContainer(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) { Text(x, Modifier.fillMaxWidth(), fontSize = 14.sp) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                HelpIcon("录音的文字")
                TextButton(if (x == null) tr("取消") else tr("关闭"), onClick = close, modifier = Modifier.weight(1f))
                if (x != null && t.again != null) TextButton(tr("重新听写"), onClick = t.again, modifier = Modifier.weight(1f))
                if (!x.isNullOrEmpty()) TextButton(tr("复制"), onClick = {
                    // Android 13 and later show what was copied, unless it is marked as private
                    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", x).apply { description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) } })
                    vm.toast(tr("已复制")) }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
}
