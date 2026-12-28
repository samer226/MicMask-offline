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
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.taocrypt.micmask.AiSetup
import com.taocrypt.micmask.Fit
import com.taocrypt.micmask.LatencySnapshot
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.PhoneInfo
import com.taocrypt.micmask.SpeedProfile
import com.taocrypt.micmask.UiState
import com.taocrypt.micmask.inject.MicInjector
import com.taocrypt.micmask.tr
import com.taocrypt.micmask.ui2.chrome.FoldContent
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
    item { Card(Modifier.fillMaxWidth().padding(PagePad).padding(top = 12.dp, bottom = 6.dp)) {
        ArrowPreference(title = tr("全部测一遍"), help = "全部测一遍", summary = tr("一步一步检查这台手机上的每种变声，最后给出一份可以发送的报告"), onClick = { open("phonetest") }) } }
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
private fun look(f: Fit) = when (f) { Fit.SMOOTH -> tr("流畅") to Color(0xFF2E9E5B); Fit.TIGHT -> tr("很紧，容易断音") to Color(0xFFD08A00); Fit.NO -> tr("跟不上") to MiuixTheme.colorScheme.error }

@Composable
private fun Speed(vm: MainViewModel, st: UiState) {
    val busy = st.liveBenching || st.benchTuning; val gen = vm.aiResetGen.intValue
    val test = remember(st.liveBench, busy, gen) { vm.speedReport() }; val clone = remember(st.liveBench, busy, gen) { vm.cloneSpeed() }
    // As it runs now: with the pitch method in use
    val r = test?.first?.let { if (vm.aiF0Fcpe()) it.withLight() ?: it else it }
    if (r == null && clone == null) Text(tr("还没测过。按处理器看，这台手机属于：{0}", tr(SpeedProfile.suggested.label)), fontSize = 13.sp)
    if (r != null) Text(AiSetup.verdict(r), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = look(r.fit()).second)
    if (clone != null) Text(AiSetup.verdict(clone), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = look(AiSetup.fit(clone)).second)
    if (r != null && r.fit() != Fit.SMOOTH) Text(when {
        clone == null -> tr("克隆的音色轻得多：导入 MeanVC2 实时套装后再测一次")
        AiSetup.fit(clone) == Fit.SMOOTH -> tr("在这台手机上用克隆的音色：在「更多 › 提取音色」里用一段录音就能做一个")
        else -> tr("AI 变声在这台手机上跟不上，建议用普通变声")
    } + "\n" + tr("想用训练的音色：打开 AI 变声页的「先说后发」，手机再慢声音也不会断"), fontSize = 13.sp)
    if (clone != null) {
        Text(tr("克隆的音色每 {0} 秒要算多久", com.taocrypt.micmask.MeanVc2Live.BLOCK_MS / 1000f), Modifier.padding(top = 10.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        clone.forEachIndexed { i, ms -> val load = (ms * 100 / com.taocrypt.micmask.MeanVc2Live.BLOCK_MS).toInt(); val (text, color) = look(Fit.of(load))
            Line(tr("细化 {0} 步", clone.size - i), tr("{0} 毫秒", ms) + " · " + text, load / 100f, color, bold = clone.size - i == com.taocrypt.micmask.Mv2Steps.fitting(clone)) }
    }
    if (test != null && r != null) {
        val best = r.best()
        Text(tr("音色 {0}。不含通话软件自己的延迟", test.second), Modifier.padding(top = 10.dp), fontSize = 12.sp, color = Faint)
        Text(tr("每次算多长") + if (r === test.first) " · RMVPE" else " · FCPE", Modifier.padding(top = 4.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        r.possible().forEach { o ->
            val (text, color) = look(Fit.of(o.loadPct))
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
    Setup(vm, st, busy)
}

/** Every setting that decides the speed: what is set, what the test suggests, and the controls to change it */
@Composable
private fun Setup(vm: MainViewModel, st: UiState, busy: Boolean) {
    val gen = vm.aiResetGen.intValue
    val now = remember(st.aiTier, st.aiFeatTh, st.aiSynTh, gen) { vm.setupNow() }; val best = remember(busy, gen) { vm.setupBest() }
    val steps = remember(gen) { vm.aiMv2Steps() }; val same = (best == null || best == now) && steps == 0
    Text(tr("这台手机的设置"), Modifier.padding(top = 16.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    @Composable fun Both(name: String, a: String, b: String) = Line(name, if (a == b) a else "$a → $b", color = if (a == b) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.primary, bold = a != b)
    now.rows().zip((best ?: now).rows()).forEach { (a, b) -> Both(a.first, a.second, b.second) }
    Both(tr("细化步数"), if (steps == 0) tr("自动") else tr("{0} 步", steps), tr("自动"))
    Text(if (!same) tr("箭头左边是现在的设置，右边是建议") else if (best == null) tr("测速后，这里会写出适合这台手机的设置") else tr("现在的设置和建议一样"), Modifier.padding(top = 4.dp), fontSize = 12.sp, color = Faint)
    if (!same) TextButton(tr("采用建议"), onClick = { best?.let { vm.applySetup(it) }; vm.setAiMv2Steps(0) }, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), colors = ButtonDefaults.textButtonColorsPrimary())
    var auto by remember(gen) { mutableStateOf(vm.aiAutoSetup()) }
    SwitchPreference(checked = auto, onCheckedChange = { auto = it; vm.setAiAutoSetup(it) }, title = tr("自动设置"), help = "自动设置", summary = tr("测完速直接采用建议；变声中跟不上时，测音高自动换成更轻的 FCPE。关掉后只给建议，由你决定"))
    var open by rememberSaveable { mutableStateOf(false) }
    AdvFoldTitle(tr("自己设置每一项"), tr("和 AI 变声「高级」里是同一套设置，在哪里改都一样"), open, false) { open = !open }
    FoldContent(open) { Column { TierPick(vm, st); ThreadPick(vm, st); BackendPick(vm, st); StepsPick(vm) } }
}
