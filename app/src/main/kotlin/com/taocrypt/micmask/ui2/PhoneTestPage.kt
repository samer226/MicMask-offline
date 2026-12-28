package com.taocrypt.micmask.ui2

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.PhoneTest
import com.taocrypt.micmask.PhoneTestRun
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Phone tab → Test everything. Leaving the page or the app ends the running step; results stay */
@Composable
internal fun PhoneTestPage(vm: MainViewModel) {
    val run = remember { PhoneTestRun(vm) }
    val life = LocalLifecycleOwner.current
    DisposableEffect(life) {
        val watch = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) run.stop() }
        life.lifecycle.addObserver(watch)
        onDispose { life.lifecycle.removeObserver(watch); run.stop(); run.close() }
    }
    val view = LocalView.current
    DisposableEffect(run.running != null) { view.keepScreenOn = run.running != null; onDispose { view.keepScreenOn = false } }   // a dark screen ends the step
    val faint = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val next = PhoneTest.next(run.done)?.id
    LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item { com.taocrypt.micmask.ui2.chrome.ChromeTopSpacer() }
        item { HelpTitle("测试步骤")
            Text(tr("从上往下做。随时可以停止或跳过，下次接着做。通话中不要测试。"), Modifier.padding(horizontal = 28.dp).padding(bottom = 8.dp), fontSize = 13.sp, color = faint) }
        itemsIndexed(PhoneTest.STEPS, key = { _, s -> s.id }) { i, s -> StepCard(run, i + 1, s, s.id == next) }
        item { Report(run) }
    }
}

@Composable
private fun Box(content: @Composable () -> Unit) =
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 6.dp)) { Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) { content() } }

@Composable
private fun Button(text: String, modifier: Modifier = Modifier.fillMaxWidth(), primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) =
    TextButton(text, onClick = onClick, enabled = enabled, modifier = modifier.padding(top = 8.dp), colors = if (primary) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors())

@Composable
private fun StepCard(run: PhoneTestRun, number: Int, s: PhoneTest.Step, isNext: Boolean) = Box {
    val faint = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val busy = run.running == s.id
    val r = run.done[s.id]
    Text("$number. ${s.title}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    Text(s.what, Modifier.padding(top = 2.dp), fontSize = 13.sp, color = faint)
    if (busy) {
        Text(run.now, Modifier.padding(top = 8.dp), fontSize = 16.sp, color = MiuixTheme.colorScheme.primary)
        LinearProgressIndicator(progress = run.progress.takeIf { it > 0f }, modifier = Modifier.padding(top = 8.dp))
        Button(tr("停止测试")) { run.stop() }
        return@Box
    }
    if (r != null) {
        val (mark, color) = when (r.verdict) {
            PhoneTest.Verdict.OK -> "✓" to Color(0xFF2E9E5B); PhoneTest.Verdict.WARN -> "⚠" to Color(0xFFD08A00)
            PhoneTest.Verdict.FAIL -> "✗" to MiuixTheme.colorScheme.error; PhoneTest.Verdict.SKIPPED -> "–" to faint
        }
        val (what, tip) = PhoneTest.words(r.code)
        Text("$mark $what", Modifier.padding(top = 8.dp), fontSize = 14.sp, color = color)
        if (tip.isNotEmpty()) Text(tr("试试：{0}", tip), fontSize = 13.sp, color = faint)
    }
    if (run.heardOf == s.id && run.heard != null) {
        Button(tr("再听一次")) { run.play() }
        if (run.asking) {
            Text(tr("听起来像你吗？"), Modifier.padding(top = 8.dp), fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(tr("是"), Modifier.weight(1f)) { run.answer(1) }
                Button(tr("否"), Modifier.weight(1f)) { run.answer(0) }
                Button(tr("不确定"), Modifier.weight(1f)) { run.answer(-1) }
            }
        }
    }
    if (s.id == "call") CallQuestions(run)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (s.id != "call") Button(if (r == null) tr("开始") else tr("再测一次"), Modifier.weight(1f), primary = isNext, enabled = run.running == null) { run.start(s.id) }
        if (r == null) Button(tr("跳过这一步"), Modifier.weight(1f), enabled = run.running == null) { run.skip(s.id) }
    }
}

@Composable
private fun CallQuestions(run: PhoneTestRun) {
    var changed by remember { mutableStateOf<Boolean?>(null) }
    var clear by remember { mutableStateOf<Boolean?>(null) }
    var echo by remember { mutableStateOf<Boolean?>(null) }
    fun save() { val a = changed; val b = clear; val c = echo; if (a != null && b != null && c != null) run.set("call", PhoneTest.call(a, b, c)) }
    Text(tr("先在「变声」页开始变声，打完电话再回到这里回答。"), Modifier.padding(top = 8.dp), fontSize = 13.sp)
    @Composable fun Ask(q: String, v: Boolean?, pick: (Boolean) -> Unit) {
        Text(q, Modifier.padding(top = 10.dp), fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(tr("是"), Modifier.weight(1f), primary = v == true) { pick(true); save() }
            Button(tr("否"), Modifier.weight(1f), primary = v == false) { pick(false); save() }
        }
    }
    Ask(tr("对方听到的是变过的声音吗？"), changed) { changed = it }
    Ask(tr("对方听得清楚吗？"), clear) { clear = it }
    Ask(tr("对方听到回声了吗？"), echo) { echo = it }
}

@Composable
private fun Report(run: PhoneTestRun) {
    val ctx = LocalContext.current
    HelpTitle("测试报告")
    Box {
        Text(tr("报告里有应用版本、Android 版本、手机型号、处理器、每一步的结果和数字、错误种类。没有录音、文字和姓名。"), fontSize = 13.sp)
        val text = remember(run.done) { run.report() }
        Text(text, Modifier.padding(top = 8.dp), fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Button(tr("复制报告"), primary = true) {
            ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("MicMask", run.report()))
            Toast.makeText(ctx, tr("已复制"), Toast.LENGTH_SHORT).show()
        }
        Button(tr("分享报告")) {
            runCatching { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, run.report()), tr("分享报告"))) }
        }
        Button(tr("清除结果，重新开始"), enabled = run.running == null) { run.restart() }
    }
}
