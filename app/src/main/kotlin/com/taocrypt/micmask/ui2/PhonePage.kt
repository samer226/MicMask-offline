package com.taocrypt.micmask.ui2

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.taocrypt.micmask.LatencySnapshot
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.PhoneInfo
import com.taocrypt.micmask.SpeedProfile
import com.taocrypt.micmask.UiState
import com.taocrypt.micmask.inject.MicInjector
import com.taocrypt.micmask.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** The Phone tab: what the phone has, how busy it is, which processor does what, and how fast the AI voice can run. [active] = this tab is on screen */
internal fun LazyListScope.phonePage(vm: MainViewModel, st: UiState, active: Boolean, open: (String) -> Unit) {
    item { Part("手机配置") { Specs(vm) } }
    item { Part("正在使用") { Load(vm, active)
        ArrowPreference(title = tr("全部进程"), help = "全部进程", summary = tr("每个程序用了多少处理器和内存"), onClick = { open("procs") }) } }
    item { Part("处理器分工") { Processors(vm, st); Controls(vm, st) } }
    item { Part("能跑多快") { Speed(vm, st) } }
}

private val Faint @Composable get() = MiuixTheme.colorScheme.onSurfaceVariantSummary

@Composable
private fun Part(help: String, content: @Composable () -> Unit) {
    HelpTitle(help)
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 6.dp)) { Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) { content() } }
}

/** One line: name, value, and with [share] (0..1) a bar below */
@Composable
private fun Line(name: String, value: String, share: Float? = null, color: Color = MiuixTheme.colorScheme.onSurface, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(name, fontSize = 14.sp, color = if (bold) MiuixTheme.colorScheme.onSurface else Faint, fontWeight = if (bold) FontWeight.SemiBold else null)
        Text(value, Modifier.weight(1f).padding(start = 16.dp), fontSize = 14.sp, textAlign = TextAlign.End, color = color)
    }
    if (share != null) LinearProgressIndicator(progress = share.coerceIn(0f, 1f), modifier = Modifier.padding(bottom = 4.dp))
}

@Composable
private fun Specs(vm: MainViewModel) {
    val list by produceState(emptyList<Pair<String, String>>()) { value = withContext(Dispatchers.IO) { vm.phoneSpecs() } }
    if (list.isEmpty()) Text(tr("正在读取…"), fontSize = 13.sp, color = Faint)
    list.forEach { (k, v) -> Line(k, v) }
}

private class Now(val s: LatencySnapshot, val sys: MicInjector.SysStat?, val gpu: Int, val speed: String?)

@Composable
private fun Load(vm: MainViewModel, active: Boolean) {
    var now by remember { mutableStateOf<Now?>(null) }
    val life = LocalLifecycleOwner.current
    LaunchedEffect(active, life) {
        if (active) life.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                now = withContext(Dispatchers.IO) { vm.phoneLoad().let { (s, sys) -> Now(s, sys, sys?.gpu?.takeIf { it >= 0 } ?: PhoneInfo.gpuBusy(), PhoneInfo.speedNow()) } }
                delay(2500)
            }
        }
    }
    val n = now ?: return Text(tr("正在读取…"), fontSize = 13.sp, color = Faint)
    val s = n.s; val unknown = tr("读不到")
    val cpu = n.sys?.cpu?.takeIf { it >= 0f } ?: s.sysCpuPct
    Line(tr("CPU（整机）"), cpu?.let { "%.0f%%".format(it) } ?: if (n.sys == null) tr("变声运行时才能读到") else unknown, cpu?.div(100))
    n.speed?.let { Text(it, fontSize = 12.sp, color = Faint) }
    Line(tr("显卡（GPU）"), if (n.gpu >= 0) "${n.gpu}%" else unknown, if (n.gpu >= 0) n.gpu / 100f else null)
    val proc = MicInjector.procNow.takeIf { MicInjector.liveOn }.orEmpty().split(';')
    Line(tr("AI 芯片（NPU）"), if (proc[0] == "NPU" || proc.getOrNull(1) == "1") tr("AI 变声正在用") else tr("MicMask 没在用"))
    val avail = s.availMemMb; val total = s.totalMemMb
    if (avail != null && total != null && total > 0) Line(tr("内存"), tr("已用 {0} / {1} GB", "%.1f".format((total - avail) / 1024f), "%.1f".format(total / 1024f)), (total - avail).toFloat() / total)
    Line(tr("其中 MicMask"), tr("CPU {0} · 内存 {1} MB", s.procCpuPct?.let { "%.0f%%".format(it + (n.sys?.self?.coerceAtLeast(0f) ?: 0f)) } ?: "?", (s.procPssMb ?: 0) + (n.sys?.rssMb?.coerceAtLeast(0) ?: 0)))
    Line(tr("温度"), listOfNotNull((n.sys?.temp?.takeIf { it > 0f } ?: s.cpuTempC)?.let { tr("CPU {0}°C", "%.0f".format(it)) }, s.batteryTempC?.let { tr("电池 {0}°C", "%.0f".format(it)) })
        .joinToString(" · ").ifEmpty { unknown } + if (s.thermalStatus >= 2) tr("，可能在降频") else "")
    if (s.live) Line(tr("AI 变声"), MicInjector.perfLine, s.rtf, color = if ((s.rtf ?: 0f) > 0.9f) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurface)
}

private fun way(kind: String) = when (kind) { "ORT" -> tr("CPU（标准）"); "NEON" -> tr("CPU（NEON 加速）"); "GPU" -> tr("显卡（GPU）"); "NPU" -> tr("AI 芯片（NPU）"); else -> kind }

/** Who does what: measured while the AI voice runs, otherwise as set */
@Composable
private fun Processors(vm: MainViewModel, st: UiState) {
    val live = MicInjector.procNow.takeIf { st.liveOn && st.liveMode == 0 && it.isNotEmpty() }?.split(';')
    val npu = live?.let { it.getOrNull(1) == "1" } ?: (vm.aiHubNpu() && vm.procOn("npu") && vm.npuUsable())
    val voice = live?.get(0) ?: when (vm.aiWay()) { 1 -> "ORT"; 2 -> "NEON"; 3 -> if (vm.npuUsable()) "NPU" else ""; 4 -> if (vm.gpuUsable()) "GPU" else ""; else -> "" }
    Text(if (live != null) tr("AI 变声现在这样分工：") else tr("按现在的设置，AI 变声会这样分工："), fontSize = 12.sp, color = Faint)
    Line(tr("听懂你说的话"), if (npu) way("NPU") else "CPU")
    Line(tr("测音高"), if (npu || (live?.let { "beside" in it } ?: vm.aiPitchBeside())) tr("CPU，同时进行") else tr("CPU，随后进行"))
    Line(tr("生成新的声音"), if (voice.isEmpty()) tr("自动选最快的") else way(voice))
    when (live?.firstOrNull { it.startsWith("gpu=") }?.substring(4)) {
        "voice" -> tr("没用显卡：这个音色的模型不能拆开"); "sound" -> tr("没用显卡：它算出的声音不对"); "slow" -> tr("没用显卡：它在这台手机上跟不上"); "error" -> tr("没用显卡：驱动出错，详情在日志里"); else -> null
    }?.let { Text(it, fontSize = 12.sp, color = MiuixTheme.colorScheme.error) }
}

/** Manual choice of the processors, also in AI → Advanced */
@Composable
internal fun Controls(vm: MainViewModel, st: UiState) {
    var beside by remember(st.liveBench, vm.aiResetGen.intValue) { mutableStateOf(vm.aiPitchBeside()) }
    val gpu = remember { vm.gpuUsable() }; val arch = remember { vm.npuArch() }; val npu = remember(st.importing, vm.aiResetGen.intValue) { vm.npuUsable() }
    @Composable fun Switch(p: String, title: String, help: String, usable: Boolean, text: String) {
        var on by remember(st.liveBench, vm.aiResetGen.intValue) { mutableStateOf(vm.procOn(p)) }
        SwitchPreference(checked = if (p == "cpu") on || !usable else on && usable, enabled = usable, onCheckedChange = { on = it; vm.setProc(p, it) }, title = title, help = help, summary = text)
    }
    Switch("cpu", tr("使用处理器（CPU）"), help = "使用处理器（CPU）", gpu || npu, if (gpu || npu) tr("关掉后，声音交给显卡或 AI 芯片生成；测音高和前半步仍然要用 CPU") else tr("这台手机只有它能用，不能关"))
    Switch("gpu", tr("使用显卡（GPU）"), help = "使用显卡（GPU）", gpu, if (gpu) tr("打开后，性能测试会试它；要马上用，点下面的按钮") else tr("显卡不支持计算，跳过"))
    Switch("npu", tr("使用 AI 芯片（NPU）"), help = "使用 AI 芯片（NPU）", npu, if (npu && arch == null) tr("内容特征（HuBERT）和音高（RMVPE）交给天玑 NPU（测试中）；首次使用要在手机上生成并编译模型，约 10–40 秒，另占约 1.2 GB 存储；校验不通过或出错会自动改用 CPU")
        else if (npu) tr("打开后可以用来听懂语音和生成声音") else if (arch == null) tr("没有能用的 NPU，跳过") else tr("还没导入 NPU 组件，先跳过"))
    TextButton(tr("CPU、GPU、NPU 一起用"), onClick = { vm.useAllProcessors() }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
    Text(tr("每个处理器各管一段，缺哪个就由 CPU 接手。不一定最快：「性能测试」会比较后选最快的"), fontSize = 12.sp, color = Faint, modifier = Modifier.padding(top = 4.dp))
    SwitchPreference(checked = beside, onCheckedChange = { beside = it; vm.setAiPitchBeside(it); vm.commitAiTune() }, title = tr("音高同时算"), help = "音高同时算",
        summary = tr("测音高不再等语音分析做完。快核多的手机更快，快核少的反而更慢；分析在 NPU 上时总是同时算"))
}

@Composable
private fun Speed(vm: MainViewModel, st: UiState) {
    val busy = st.liveBenching || st.benchTuning
    val test = remember(st.liveBench, st.liveBenching, vm.aiResetGen.intValue) { vm.speedReport() }
    if (test == null) Text(tr("还没测过。按处理器看，这台手机属于：{0}", tr(SpeedProfile.suggested.label)), fontSize = 13.sp)
    else {
        val (r, voice) = test; val best = r.best()
        Text(if (best != null) tr("这台手机每 {0} 秒算一次就能流畅，声音约晚 {1} 毫秒", best.blockMs / 1000f, best.delayMs) else tr("AI 变声在这台手机上跟不上，建议用普通变声"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(tr("音色 {0}。不含通话软件自己的延迟", voice), fontSize = 12.sp, color = Faint)
        Text(tr("每次算多长"), Modifier.padding(top = 10.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        r.possible().forEach { o ->
            val (text, color) = when { o.loadPct <= 80 -> tr("流畅") to Color(0xFF2E9E5B); o.loadPct <= 100 -> tr("很紧，容易断音") to Color(0xFFD08A00); else -> tr("跟不上") to MiuixTheme.colorScheme.error }
            Line(tr("{0} 秒", o.blockMs / 1000f), tr("负荷 {0}% · 约 {1} 毫秒 · {2}", o.loadPct, o.delayMs, text), o.loadPct / 100f, color, bold = o.blockMs == best?.blockMs)
        }
        Text(tr("每个处理器生成 {0} 秒声音要多久", r.blockMs / 1000f), Modifier.padding(top = 10.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        r.ways.sortedBy { it.second }.forEach { (k, ms) -> Line(way(k) + if (k == r.kind) " ✓" else "", tr("{0} 毫秒", ms), bold = k == r.kind) }
        Line(tr("听懂你说的话和测音高"), tr("{0} 毫秒", r.listen) + " · " + if (r.hubNpu) "NPU + CPU" else "CPU")
    }
    if (st.liveMsg.isNotEmpty() && busy) Text(st.liveMsg, Modifier.padding(top = 8.dp), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
    val ready = remember(st.liveBench, st.importing) { vm.aiModelReady() }
    if (!ready) Text(tr("性能测试要用真的 AI 模型：先在「变声」页的 AI 里导入模型和一个音色"), Modifier.padding(top = 8.dp), fontSize = 12.sp, color = Faint)
    TextButton(if (st.liveBenching) tr("测试中…") else if (st.benchTuning) tr("试线程中…") else tr("为这台手机测速并优化"), onClick = { vm.runLiveBench() }, enabled = ready && !busy && !st.liveOn,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp), colors = ButtonDefaults.textButtonColorsPrimary())
    if (st.liveOn) Text(tr("先停止变声再测试"), Modifier.padding(top = 4.dp), fontSize = 12.sp, color = Faint)
}
