package com.taocrypt.micmask.ui2

import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.UiState
import com.taocrypt.micmask.inject.ConsoleMix
import com.taocrypt.micmask.inject.ConsoleMix.Companion.idx
import com.taocrypt.micmask.inject.MixMeter
import com.taocrypt.micmask.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import androidx.compose.ui.state.ToggleableState
import kotlin.math.log10
import kotlin.math.roundToInt

/** fader position 0..1 ↔ dB (-60 = silent … +12), 0 dB at 5/6 */
internal object MixFader {
    fun toPos(db: Float): Float = ((db.coerceIn(ConsoleMix.OFF_DB, ConsoleMix.MAX_DB) - ConsoleMix.OFF_DB) / (ConsoleMix.MAX_DB - ConsoleMix.OFF_DB))
    fun fromPos(p: Float): Float { val d = ConsoleMix.OFF_DB + p.coerceIn(0f, 1f) * (ConsoleMix.MAX_DB - ConsoleMix.OFF_DB); return if (kotlin.math.abs(d) < 0.6f) 0f else (d * 2).roundToInt() / 2f }
    fun label(db: Float): String = if (db <= ConsoleMix.OFF_DB) "-∞" else (if (db > 0) "+" else "") + if (db == db.roundToInt().toFloat()) "${db.roundToInt()}" else "%.1f".format(db)
}

private fun fmtMs(ms: Int): String { val s = (ms.coerceAtLeast(0) / 1000); return "%d:%02d".format(s / 60, s % 60) }

/**
 * test13: the "Mixer" card on the sound card page (before the kX rack card). Three channel strips (voice / SFX·TTS / backing track) + two buses (send / monitor),
 * the "Edit" segment decides whether the channel faders change the channel fader, the send level or the monitor level; below are the backing source (capture / import) and alignment.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun ConsoleCard(vm: MainViewModel, st: UiState) {
    val ctx = LocalContext.current
    val pf = remember { com.taocrypt.micmask.Prefs.main(ctx) }
    var open by remember { mutableStateOf(pf.getBoolean("mix_card_open", false)) }
    val setOpen = { v: Boolean -> open = v; pf.edit().putBoolean("mix_card_open", v).apply() }
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val m = st.mix
    var meter by remember { mutableStateOf<MixMeter?>(null) }
    var lat by remember { mutableStateOf<FloatArray?>(null) }
    // test15: also poll at low frequency while collapsed (the title bar latency pill shows the backing alignment delay); test17: while expanded, fetch the chain latency about once per second (info row)
    LaunchedEffect(open, st.liveOn) {
        meter = null; lat = null
        var k = 0
        while (st.liveOn) {
            meter = withContext(Dispatchers.IO) { runCatching { vm.mixMeter() }.getOrNull() }
            if (open && k++ % 10 == 0) lat = withContext(Dispatchers.IO) { runCatching { com.taocrypt.micmask.inject.MicInjector.chainLatency() }.getOrNull() }
            delay(if (open) 100 else 1000)
        }
    }
    val mt = meter
    // test16: show a hint the first time the floating mixer is opened (same as the kX open popup: short description + "Don't remind me again" + "Got it"; Prefs cm_float_tip_off, reset by "Reset to defaults" in the floating window settings)
    var floatTip by remember { mutableStateOf(false) }
    if (floatTip) {
        var never by remember { mutableStateOf(false) }
        WindowDialog(show = true, title = tr("调音台悬浮窗"), summary = tr("打开开关即显示调音台侧边方块：单击展开、拖动贴边、长按关闭；面板上「主控 / 伴奏 / 音效」切换三页。"),
            onDismissRequest = { floatTip = false }) {
            Column {
                Row(Modifier.fillMaxWidth().clickable { never = !never }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(state = ToggleableState(never), onClick = { never = !never })
                    Text(tr("不再提醒"), fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp))
                }
                TextButton(tr("知道了"), onClick = { if (never) pf.edit().putBoolean("cm_float_tip_off", true).apply(); floatTip = false },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp), colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
    Card(Modifier.fillMaxWidth().padding(PaddingValues(horizontal = 12.dp)).padding(bottom = 10.dp).animateContentSize()) {
        Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // test15: title bar matches the other module cards: latency pill (latency the mixer actually adds = backing alignment delay in send, 0 without backing) + switch (= floating mixer on / off; without overlay permission go grant it, it opens automatically on return)
            Row(Modifier.fillMaxWidth().clickable { setOpen(!open) }.padding(start = 16.dp, end = ModHeadEnd), verticalAlignment = Alignment.CenterVertically) {
                ModHeadTitle((if (open) "▾ " else "▸ ") + tr("调音台"), help = "调音台")
                LatencyChip(tr("{0} ms", if (st.accSrc != 0 && mt != null) mt.delayMs else 0))
                Switch(checked = st.consoleFloat, onCheckedChange = {
                    vm.setConsoleFloat(it); if (it) setOpen(true)   // same as other module cards: turning the switch on expands automatically
                    if (it && !pf.getBoolean("cm_float_tip_off", false)) floatTip = true
                })
            }
            val status = when {
                !st.liveOn -> tr("开始变声后生效；设置会保存")
                mt == null -> com.taocrypt.micmask.ConsoleQuick.meterNullText()
                else -> tr("人声 / 音效 / 伴奏三路，发送（对方听到）与耳返（本机）两条总线")
            }
            Text(status, Modifier.padding(horizontal = 18.dp), fontSize = 12.sp, color = summary, maxLines = 2)
            if (!open) return@Column
            // test17: quick switches + basic info (mode · chain latency · backing delay), same set as the floating mixer
            // test20: the quick row no longer has the "Sound Pack" jump button, and the "Sound Pack" block in the app card is removed entirely (sound packs are only in the "SFX" tab of the floating mixer)
            QuickRow(vm, st)
            Text(com.taocrypt.micmask.ConsoleQuick.infoLine(st, lat, mt), Modifier.padding(horizontal = 18.dp), fontSize = 12.sp, color = MiuixTheme.colorScheme.primary, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            var edit by remember { mutableIntStateOf(0) }
            Segmented(listOf(tr("通道"), tr("送发送"), tr("送耳返")), edit) { edit = it }
            val o = when (edit) { 1 -> ConsoleMix.O_SEND; 2 -> ConsoleMix.O_MON; else -> ConsoleMix.O_FADER }
            val names = listOf(tr("人声"), tr("音效"), tr("伴奏"))
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (ch in 0 until ConsoleMix.CHN) {
                    val i = idx(ch, o)
                    Strip(Modifier.weight(1f), names[ch], m[i], mt?.peaks?.getOrNull(ch) ?: 0f, muted = m[idx(ch, ConsoleMix.O_MUTE)] > 0.5f,
                        onMute = { vm.setMix(idx(ch, ConsoleMix.O_MUTE), if (it) 1f else 0f) }) { vm.setMix(i, it) }
                }
                Box(Modifier.width(1.dp).height(196.dp).background(MiuixTheme.colorScheme.secondaryContainer))
                Strip(Modifier.weight(1f), tr("发送"), m[ConsoleMix.P_SEND_MASTER], mt?.peaks?.getOrNull(3) ?: 0f, muted = null, onMute = {}) { vm.setMix(ConsoleMix.P_SEND_MASTER, it) }
                Strip(Modifier.weight(1f), tr("耳返"), m[ConsoleMix.P_MON_MASTER], mt?.peaks?.getOrNull(4) ?: 0f, muted = null, onMute = {}) { vm.setMix(ConsoleMix.P_MON_MASTER, it) }
            }
            Text(when (edit) { 1 -> tr("正在调：各通道送进「发送」总线的电平（对方听到）"); 2 -> tr("正在调：各通道送进「耳返」总线的电平（本机耳机）"); else -> tr("正在调：通道推子（同时作用于两条总线）。M = 静音，双击推子复位") },
                Modifier.padding(horizontal = 18.dp), fontSize = 12.sp, color = summary)
            DuckSection(vm, st)
            EchoSection(vm, st)
            AccSection(vm, st, mt)
            ConsoleSkinSection(vm)
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.End) {
                MiniBtn(tr("恢复默认")) { vm.resetMix() }
            }
        }
    }
}

@Composable
private fun Segmented(labels: List<String>, sel: Int, onSel: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(12.dp)).background(MiuixTheme.colorScheme.secondaryContainer).padding(3.dp)) {
        labels.forEachIndexed { i, t ->
            val on = i == sel
            Box(Modifier.weight(1f).height(32.dp).clip(RoundedCornerShape(10.dp)).background(if (on) MiuixTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent)
                .clickable { onSel(i) }, contentAlignment = Alignment.Center) {
                Text(t, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

/** vertical compact channel strip: name, fader + level meter, dB value, mute ([muted] = null hides the mute button). Width follows the weight, no overflow on narrow screens */
@Composable
private fun Strip(mod: Modifier, name: String, db: Float, peak: Float, muted: Boolean?, onMute: (Boolean) -> Unit, onDb: (Float) -> Unit) {
    val track = MiuixTheme.colorScheme.secondaryContainer
    val accent = MiuixTheme.colorScheme.primary
    val cap = MiuixTheme.colorScheme.onSurface
    val pos = MixFader.toPos(db)
    val cur by rememberUpdatedState(pos)
    val hot = androidx.compose.ui.graphics.Color(0xFFE5533D)
    val ok = androidx.compose.ui.graphics.Color(0xFF3DBF6E)
    Column(mod, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(name, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        val hap = rememberHaptics()
        Canvas(Modifier.fillMaxWidth().height(150.dp).pointerInput(Unit) {
            detectVerticalDragGestures { ch, dy -> ch.consume(); val nv = (cur - dy / size.height).coerceIn(0f, 1f); hap.onValue(cur, nv, MixFader.toPos(0f)); onDb(MixFader.fromPos(nv)) }
        }.pointerInput(Unit) { detectTapGestures(onDoubleTap = { hap.edge(); onDb(0f) }) }) {
            val top = 10f; val bot = size.height - 10f
            val cx = size.width / 2 - 6f
            drawLine(track, Offset(cx, top), Offset(cx, bot), strokeWidth = 7f, cap = StrokeCap.Round)
            val y = bot - (bot - top) * pos
            drawLine(accent, Offset(cx, y), Offset(cx, bot), strokeWidth = 7f, cap = StrokeCap.Round)
            val y0 = bot - (bot - top) * MixFader.toPos(0f)
            drawLine(track, Offset(cx - 12f, y0), Offset(cx - 6f, y0), 2f)
            val cw = minOf(30f, size.width * 0.5f)
            drawRoundRect(cap, topLeft = Offset(cx - cw / 2, y - 8f), size = Size(cw, 16f), cornerRadius = CornerRadius(5f))
            // level meter (thin bar right of the fader, dBFS -60..0)
            val mx = cx + cw / 2 + 8f
            val pdb = if (peak <= 1e-6f) -100f else 20f * log10(peak)
            val f = ((pdb + 60f) / 60f).coerceIn(0f, 1f)
            drawLine(track, Offset(mx, top), Offset(mx, bot), strokeWidth = 5f)
            if (f > 0f) drawLine(if (pdb > -3f) hot else ok, Offset(mx, bot), Offset(mx, bot - (bot - top) * f), strokeWidth = 5f)
        }
        Text(MixFader.label(db), fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1)
        if (muted != null) Box(Modifier.padding(top = 2.dp).clip(RoundedCornerShape(8.dp)).background(if (muted) hot else track).clickable { onMute(!muted) }
            .padding(horizontal = 10.dp, vertical = 2.dp)) { Text("M", fontSize = 12.sp, color = if (muted) androidx.compose.ui.graphics.Color.White else MiuixTheme.colorScheme.onSecondaryContainer) }
        else Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun AccSection(vm: MainViewModel, st: UiState, mt: MixMeter?) {
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val m = st.mix
    var askCap by remember { mutableStateOf(false) }
    var pickApps by remember { mutableStateOf(false) }
    // test14: several files can be selected at once
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { us -> if (us.isNotEmpty()) vm.importAccs(us) }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("伴奏"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            HelpIcon("伴奏")
        }
    }
    Segmented(listOf(tr("关"), tr("抓取播放"), tr("导入文件")), st.accSrc) { i -> if (i == 1 && st.accSrc != 1) askCap = true else vm.setAccSrc(i) }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (st.accSrc) {
            1 -> {
                val label = if (st.accCapPkgs.isEmpty()) tr("全部媒体（自动排除本 App 与目标聊天 App）") else st.accCapPkgs.joinToString("、") { appLabel(vm, it) }
                SetRow(tr("抓取范围"), label) { SmallBtn(tr("选择"), outline = true) { pickApps = true } }
                val capMsg = when {
                    mt == null -> if (st.liveOn) "" else tr("开始变声后开始抓取")
                    mt.capStatus == com.taocrypt.micmask.inject.AccCapture.ST_FAIL -> tr("抓取失败：{0}", mt.capNote)
                    mt.capStatus == com.taocrypt.micmask.inject.AccCapture.ST_SILENT -> tr("有媒体在播放但抓不到声音：该 App 可能禁止被捕获（或有版权保护），也可能不在抓取范围")
                    mt.capStatus == com.taocrypt.micmask.inject.AccCapture.ST_RUN -> if (mt.renderKept) tr("抓取中：本机照常播放原声") else tr("抓取中：本机原声已被接走，改由耳返播放")
                    else -> ""
                }
                if (capMsg.isNotEmpty()) Text(capMsg, fontSize = 12.sp, color = summary)
                // test14: current capture method (Settings → voice changer settings → backing capture method)
                if (mt != null && mt.capPath != com.taocrypt.micmask.inject.AccCapPath.NONE) {
                    val way = if (mt.capPath == com.taocrypt.micmask.inject.AccCapPath.QUVE) tr("Quve 方式") else tr("scrcpy 方式")
                    Text(if (mt.capMode == com.taocrypt.micmask.inject.AccCapMode.AUTO) tr("抓取方式：自动（当前 {0}）", way) else tr("抓取方式：{0}", way), fontSize = 12.sp, color = summary)
                }
                // test19: keep backing track from being interrupted (only here; right above "Mix captured backing into the monitor too"), one line of explanation
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("防止伴奏被打断"), Modifier.weight(1f), fontSize = 13.sp)
                    HelpIcon("防止伴奏被打断")
                    Switch(checked = st.accFocusGuard, onCheckedChange = { vm.setAccFocusGuard(it) }, modifier = Modifier.scale(0.85f))
                }
                Text(tr("开麦的 App 不再抢音频焦点，避免音乐 App 自动暂停；若音乐 App 因检测录音而暂停则无效"), fontSize = 12.sp, color = summary)
                // test19: experimental: turn off the other app's system noise suppression / echo cancellation for recording (right below "Keep backing track from being interrupted")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("关闭对方录音的系统降噪/回声消除（实验）"), Modifier.weight(1f), fontSize = 13.sp)
                    HelpIcon("关闭对方录音的系统降噪/回声消除（实验）")
                    Switch(checked = st.accPreprocOff, onCheckedChange = { vm.setAccPreprocOff(it) }, modifier = Modifier.scale(0.85f))
                }
                Text(tr("尝试关掉系统给开麦 App 挂的降噪/回声消除；App 自带的处理关不掉"), fontSize = 12.sp, color = summary)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("耳返也混入抓取的伴奏"), Modifier.weight(1f), fontSize = 13.sp)
                    HelpIcon("耳返也混入抓取的伴奏")
                    Switch(checked = m[ConsoleMix.P_CAP_MON] > 0.5f, onCheckedChange = { vm.setMix(ConsoleMix.P_CAP_MON, if (it) 1f else 0f) }, modifier = Modifier.scale(0.85f))
                }
                Text(tr("请佩戴耳机：外放的伴奏会被麦克风再录一次。"), fontSize = 12.sp, color = summary)
            }
            2 -> {
                AccListSection(vm, st) { picker.launch(arrayOf("audio/*")) }
                if (st.accDecoding >= 0f) {
                    Text(tr("正在解码… {0}%", (st.accDecoding * 100).roundToInt()), fontSize = 12.sp, color = summary)
                    LinearProgressIndicator(progress = st.accDecoding)
                }
                if (st.accCur.isNotEmpty()) {
                    // test16: can also play while the voice changer is off: local preview in the app (AccPreview), state polled every 200 ms; while changing voice, take the level reply from the injected process
                    var pv by remember { mutableStateOf<com.taocrypt.micmask.AccPlay?>(null) }
                    LaunchedEffect(st.liveOn, st.accCur) { if (st.liveOn) pv = null else while (true) { pv = vm.accPlay(null); delay(200) } }
                    val ps = if (st.liveOn) mt?.let { com.taocrypt.micmask.AccPlay(it.playing, it.posMs, it.lenMs) } else pv
                    val playing = ps?.playing == true
                    val len = (ps?.lenMs?.takeIf { it > 0 } ?: st.accLenMs).coerceAtLeast(1)
                    var drag by remember { mutableFloatStateOf(-1f) }
                    val posMs = if (drag >= 0f) (drag * len).toInt() else (ps?.posMs ?: 0)
                    // test15: playback controls changed to icon buttons (⏮ ▶/⏸ ⏭ repeat mode), progress bar on its own line (thin track + small dot, current / total at both ends), volume uses a thin slider
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (st.accItems.size > 1) AccIconBtn(AccIcons.PREV, tr("上一首")) { vm.stepAcc(-1) }
                        AccIconBtn(if (playing) AccIcons.PAUSE else AccIcons.PLAY, if (playing) tr("暂停") else tr("播放"), primary = true, btn = 36.dp) { vm.accCtl(if (playing) 2 else 1) }
                        if (st.accItems.size > 1) AccIconBtn(AccIcons.NEXT, tr("下一首")) { vm.stepAcc(1) }
                        Spacer(Modifier.weight(1f))
                        AccIconBtn(AccIcons.loopKind(st.accLoopMode), accLoopLabel(st.accLoopMode), on = st.accLoopMode != com.taocrypt.micmask.AccLoop.ONE) {
                            vm.setAccLoopMode(com.taocrypt.micmask.AccLoop.next(st.accLoopMode))
                        }
                    }
                    AccProgress((posMs.toFloat() / len).coerceIn(0f, 1f), fmtMs(posMs), fmtMs(len), true, onDrag = { drag = it },
                        onSeek = { if (drag >= 0f) vm.accCtl(3, drag * len); drag = -1f })
                    if (st.liveOn && !st.liveMonitor) Text(tr("耳返没开：本机听不到伴奏。在设置里打开耳返（请戴耳机）。"), fontSize = 12.sp, color = MiuixTheme.colorScheme.primary)
                    if (!st.liveOn) Text(tr("没在变声：在本机预览播放（对方听不到），开始变声后自动切到变声里接着播"), fontSize = 12.sp, color = summary)
                }
            }
        }
        if (st.accSrc != 0) {
            val trim = m[ConsoleMix.P_ACC_TRIM]
            // test17: volume / alignment fine tune grouped on a light background (to set apart from the progress bar): labels same width, − slider +, values right-aligned at the same width; fine tune is a centered slider, tap the value to zero it
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MiuixTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f))
                .padding(start = 10.dp, end = 6.dp, top = 2.dp, bottom = 2.dp)) {
                if (st.accSrc == 2 && st.accCur.isNotEmpty())
                    ParamRow(tr("音量"), "${(st.accVol * 100).roundToInt()}%", st.accVol / 1.5f, onStep = { d -> vm.accCtl(5, ((st.accVol * 100).roundToInt() + d * 5).coerceIn(0, 150) / 100f) },
                        onValue = { vm.accCtl(5, (it * 150f).roundToInt() / 100f) })
                ParamRow(tr("对齐微调"), (if (trim > 0) "+" else "") + "${trim.roundToInt()} ms", (trim + ConsoleMix.TRIM_MS) / (2f * ConsoleMix.TRIM_MS), center = true,
                    onStep = { d -> vm.setMix(ConsoleMix.P_ACC_TRIM, (trim + d * 5f).coerceIn(-ConsoleMix.TRIM_MS.toFloat(), ConsoleMix.TRIM_MS.toFloat())) },
                    onTapValue = { vm.setMix(ConsoleMix.P_ACC_TRIM, 0f) },
                    onValue = { vm.setMix(ConsoleMix.P_ACC_TRIM, ((it * 2f * ConsoleMix.TRIM_MS - ConsoleMix.TRIM_MS) / 5f).roundToInt() * 5f) })
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("伴奏送入 kX 机架（FX 总线）"), Modifier.weight(1f), fontSize = 13.sp)
                HelpIcon("伴奏送入 kX 机架（FX 总线）")
                Switch(checked = m[ConsoleMix.P_KX_ACC] > 0.5f, onCheckedChange = { vm.setMix(ConsoleMix.P_KX_ACC, if (it) 1f else 0f) }, modifier = Modifier.scale(0.85f))
            }
            Text(if (mt != null) tr("发送里的伴奏延后 {0} ms（人声链路延迟 + 耳返出声 + 微调），与你的人声对齐；耳返里的伴奏不延后。", mt.delayMs)
                else tr("发送里的伴奏按人声链路延迟自动延后，与你的人声对齐；耳返里的伴奏不延后。"), fontSize = 12.sp, color = summary)
        }
    }
    // test20: the first switch to "capture" shows the backing capture notice first (remembered after "I understand"; cancel does not switch), then the headphone hint as before
    val ctx = LocalContext.current
    var noticeOk by remember { mutableStateOf(com.taocrypt.micmask.AccCapNotice.acked(ctx)) }
    if (askCap && !noticeOk) WindowDialog(show = true, title = com.taocrypt.micmask.AccCapNotice.title(), summary = com.taocrypt.micmask.AccCapNotice.text(),
        onDismissRequest = { askCap = false }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(tr("取消"), onClick = { askCap = false }, modifier = Modifier.weight(1f))
            TextButton(tr("我已了解"), onClick = { com.taocrypt.micmask.AccCapNotice.ack(ctx); noticeOk = true }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }
    else if (askCap) WindowDialog(show = true, title = tr("抓取播放的伴奏"), summary = tr("请佩戴耳机：外放会被麦克风再录一次，对方会听到两遍伴奏。部分 App 禁止被捕获（或有版权保护），这种情况下抓不到声音。"),
        onDismissRequest = { askCap = false }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(tr("取消"), onClick = { askCap = false }, modifier = Modifier.weight(1f))
            TextButton(tr("确认开始"), onClick = { askCap = false; vm.setAccSrc(1) }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }
    if (pickApps) AccAppPicker(vm, st.accCapPkgs, { pickApps = false }) { vm.setAccCapPkgs(it); pickApps = false }
}

/** test17: backing parameter row: label 64 dp, − / + step buttons, thin slider ([center] = centered type), value 60 dp right-aligned (tap the value to zero it when [onTapValue] is non-null) */
@Composable
private fun ParamRow(label: String, value: String, frac: Float, center: Boolean = false, onStep: (Int) -> Unit, onTapValue: (() -> Unit)? = null, onValue: (Float) -> Unit) {
    val cs = MiuixTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, maxLines = 1, modifier = Modifier.width(64.dp))
        StepKey("−") { onStep(-1) }
        ThinSlider(value = frac, onValueChange = onValue, modifier = Modifier.weight(1f).padding(horizontal = 2.dp), center = center)
        StepKey("+") { onStep(1) }
        Text(value, fontSize = 12.sp, color = cs.onSurface, maxLines = 1, textAlign = TextAlign.End,
            modifier = Modifier.width(60.dp).then(if (onTapValue != null) Modifier.clickable { onTapValue() } else Modifier))
    }
}

@Composable
private fun StepKey(t: String, onClick: () -> Unit) {
    Box(Modifier.size(22.dp).clip(RoundedCornerShape(11.dp)).background(MiuixTheme.colorScheme.secondaryContainer).clickable { onClick() }, contentAlignment = Alignment.Center) {
        Text(t, fontSize = 13.sp, color = MiuixTheme.colorScheme.onSecondaryContainer)
    }
}

/** test17: one row of quick switches (scrolls horizontally): Virtual Sound Card / monitor / noise suppression / Reverb / ducking (see ConsoleQuick; test20 removes the "Sound Pack" jump button) */
@Composable
private fun QuickRow(vm: MainViewModel, st: UiState) {
    val cs = MiuixTheme.colorScheme
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (q in com.taocrypt.micmask.ConsoleQuick.items(st)) {
            Box(Modifier.clip(RoundedCornerShape(14.dp)).background(if (q.on) cs.primary else cs.secondaryContainer)
                .clickable { com.taocrypt.micmask.ConsoleQuick.toggle(vm, q.id, fromFloat = false) }.padding(horizontal = 12.dp, vertical = 6.dp)) {
                Text(q.label, fontSize = 13.sp, maxLines = 1, color = if (q.on) cs.onPrimary else cs.onSecondaryContainer, fontWeight = if (q.on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

/** test17: talk ducking: switch + duck amount (-3 … -30 dB, default -12); in the injected process mix, lowers the backing in send and monitor according to the voice level */
@Composable
private fun DuckSection(vm: MainViewModel, st: UiState) {
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val m = st.mix
    val on = m.getOrElse(ConsoleMix.P_DUCK) { 0f } > 0.5f
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("说话闪避"), Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            HelpIcon("说话闪避")
            Switch(checked = on, onCheckedChange = { vm.setMix(ConsoleMix.P_DUCK, if (it) 1f else 0f) }, modifier = Modifier.scale(0.85f))
        }
        Text(tr("说话时自动压低伴奏，停下约半秒后慢慢恢复"), fontSize = 12.sp, color = summary)
        if (on) {
            val lo = com.taocrypt.micmask.inject.Ducker.DEPTH_MIN; val hi = com.taocrypt.micmask.inject.Ducker.DEPTH_MAX
            val d = m.getOrElse(ConsoleMix.P_DUCK_DB) { com.taocrypt.micmask.inject.Ducker.DEPTH_DEFAULT }.coerceIn(lo, hi)
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MiuixTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f))
                .padding(start = 10.dp, end = 6.dp, top = 2.dp, bottom = 2.dp)) {
                // slider to the right = ducks more
                ParamRow(tr("压低"), "${d.roundToInt()} dB", (hi - d) / (hi - lo), onStep = { k -> vm.setMix(ConsoleMix.P_DUCK_DB, (d - k).coerceIn(lo, hi)) },
                    onTapValue = { vm.setMix(ConsoleMix.P_DUCK_DB, com.taocrypt.micmask.inject.Ducker.DEPTH_DEFAULT) },
                    onValue = { vm.setMix(ConsoleMix.P_DUCK_DB, (hi - it * (hi - lo)).roundToInt().toFloat()) })
            }
        }
    }
}

/**
 * test19: Reverb (voice echo, see [com.taocrypt.micmask.ConsoleEcho]): switch + reverb amount 0–100 % (default 50 %), same style as talk ducking.
 * test20: Reverb is a separate echo unit in the injected process (no longer changes the echo on the effects page); below the amount choose where it acts (after effect chain / after kX / after JamesDSP (default) / after mix),
 * when after mix there is an extra "Echo in monitor too" (on by default). All stored in the mixer parameters (ConsoleMix.P_ECHO_*). When turned off / moved, the existing echo tail plays out naturally.
 */
@Composable
private fun EchoSection(vm: MainViewModel, st: UiState) {
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val Q = com.taocrypt.micmask.ConsoleQuick
    val on = Q.echoOn(st)
    val a = Q.echoAmt(vm)
    val set = { v: Float -> Q.setEchoAmt(vm, v) }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("回荡"), Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            HelpIcon("回荡")
            Switch(checked = on, onCheckedChange = { Q.setEcho(vm, it) }, modifier = Modifier.scale(0.85f))
        }
        Text(tr("给人声加回音（延迟回声），不是混响；和效果页里的回声互不影响"), fontSize = 12.sp, color = summary)
        if (on) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MiuixTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f))
                .padding(start = 10.dp, end = 6.dp, top = 2.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ParamRow(tr("回荡程度"), "${com.taocrypt.micmask.ConsoleEcho.pct(a)}%", a, onStep = { k -> set(com.taocrypt.micmask.ConsoleEcho.step(a, k)) },
                    onTapValue = { set(com.taocrypt.micmask.ConsoleEcho.DEFAULT) }, onValue = { set(it) })
                Text(tr("作用位置"), fontSize = 12.sp, color = summary)
                MiniSeg(Q.echoPosLabels(), Q.echoPos(st)) { Q.setEchoPos(vm, it) }
                if (Q.echoPos(st) == com.taocrypt.micmask.inject.EchoRack.POS_BUS) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("耳返也加回荡"), Modifier.weight(1f), fontSize = 13.sp)
                        HelpIcon("耳返也加回荡")
                        Switch(checked = Q.echoMon(st), onCheckedChange = { Q.setEchoMon(vm, it) }, modifier = Modifier.scale(0.8f))
                    }
                    Text(tr("混音后：伴奏和音效也带回荡"), fontSize = 11.sp, color = summary)
                }
            }
        }
    }
}

/** test20: compact segments (for the reverb position), no outer margin; test21: each segment sizes to its text (content width + left and right padding, not equal width), scrolls horizontally when it does not fit */
@Composable
private fun MiniSeg(labels: List<String>, sel: Int, onSel: (Int) -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(10.dp)).background(MiuixTheme.colorScheme.secondaryContainer).horizontalScroll(rememberScrollState()).padding(2.dp)) {
        labels.forEachIndexed { i, t ->
            val on = i == sel
            Box(Modifier.height(28.dp).clip(RoundedCornerShape(8.dp)).background(if (on) MiuixTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent)
                .clickable { onSel(i) }.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                Text(t, fontSize = 11.sp, maxLines = 1, softWrap = false, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

internal fun accLoopLabel(m: Int) = when (m) { com.taocrypt.micmask.AccLoop.REPEAT_ONE -> tr("单曲循环"); com.taocrypt.micmask.AccLoop.REPEAT_ALL -> tr("列表循环"); else -> tr("播完停止") }

/** test14: imported backing list: title "Backing files (N)" + add (multiple) / clear; each row name + duration, tap a row to switch (keeps play state), × deletes; current track highlighted */
@Composable
private fun AccListSection(vm: MainViewModel, st: UiState, add: () -> Unit) {
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary
    var askClear by remember { mutableStateOf(false) }
    SetRow(tr("伴奏文件"), if (st.accItems.isEmpty()) tr("未选择") else tr("{0} 首", st.accItems.size)) {
        SmallBtn(tr("添加"), outline = true, onClick = add)
        if (st.accItems.isNotEmpty()) SmallBtn(tr("清空")) { askClear = true }
    }
    if (st.accItems.isNotEmpty()) Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        st.accItems.forEachIndexed { i, it ->
            val cur = it.id == st.accCur
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (cur) primary.copy(alpha = 0.14f) else androidx.compose.ui.graphics.Color.Transparent)
                .clickable { if (!cur) vm.selectAcc(it.id) }.padding(start = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (cur) "▶" else "${i + 1}", fontSize = 12.sp, color = if (cur) primary else summary, modifier = Modifier.width(22.dp))
                Text(it.name, Modifier.weight(1f), fontSize = 13.sp, color = if (cur) primary else androidx.compose.ui.graphics.Color.Unspecified, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(fmtMs(it.lenMs), fontSize = 11.sp, color = summary, modifier = Modifier.padding(horizontal = 6.dp))
                Box(Modifier.size(26.dp).clip(RoundedCornerShape(13.dp)).clickable { vm.removeAcc(it.id) }, contentAlignment = Alignment.Center) {
                    Text("×", fontSize = 14.sp, color = summary)
                }
            }
        }
    }
    if (askClear) WindowDialog(show = true, title = tr("清空伴奏列表？"), summary = tr("会删除已导入的 {0} 首伴奏（原文件不受影响）。", st.accItems.size), onDismissRequest = { askClear = false }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(tr("取消"), onClick = { askClear = false }, modifier = Modifier.weight(1f))
            TextButton(tr("清空"), onClick = { askClear = false; vm.clearAcc() }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }
}

private fun appLabel(vm: MainViewModel, pkg: String): String = runCatching {
    val pm = vm.getApplication<android.app.Application>().packageManager
    pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
}.getOrDefault(pkg)

private class AccApp(val pkg: String, val label: String)

@Composable
private fun AccAppPicker(vm: MainViewModel, cur: List<String>, onDismiss: () -> Unit, onDone: (List<String>) -> Unit) {
    val ctx = LocalContext.current
    var all by remember { mutableStateOf<List<AccApp>?>(null) }
    var sel by remember { mutableStateOf(cur.toSet()) }
    var q by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        all = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(launch, PackageManager.MATCH_ALL).map { it.activityInfo.packageName }.distinct()
                .filter { it != ctx.packageName }
                .mapNotNull { p -> runCatching { AccApp(p, pm.getApplicationInfo(p, 0).loadLabel(pm).toString()) }.getOrNull() }
                .sortedWith(compareBy(java.text.Collator.getInstance(java.util.Locale.CHINA)) { it.label })
        }
    }
    WindowDialog(show = true, title = tr("抓取哪些 App 的播放"), summary = tr("不选 = 全部媒体 / 游戏声音（自动排除本 App 与目标聊天 App，避免回环）"), onDismissRequest = onDismiss) {
        Column {
            TextField(value = q, onValueChange = { q = it }, label = tr("搜索应用"), singleLine = true, modifier = Modifier.fillMaxWidth())
            val list = all
            if (list == null) Text(tr("正在读取应用列表…"), Modifier.padding(12.dp))
            else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                items(list.filter { q.isBlank() || it.label.contains(q, true) || it.pkg.contains(q, true) }, key = { it.pkg }) { a ->
                    val on = a.pkg in sel
                    Row(Modifier.fillMaxWidth().clickable { sel = if (on) sel - a.pkg else sel + a.pkg }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(state = ToggleableState(on), onClick = { sel = if (on) sel - a.pkg else sel + a.pkg })
                        Column(Modifier.padding(start = 8.dp)) {
                            Text(a.label, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(a.pkg, fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(tr("全部媒体"), onClick = { onDone(emptyList()) }, modifier = Modifier.weight(1f))
                TextButton(tr("确定"), onClick = { onDone(sel.toList()) }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
}
