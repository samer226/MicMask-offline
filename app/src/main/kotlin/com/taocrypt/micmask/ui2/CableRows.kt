package com.taocrypt.micmask.ui2

import android.Manifest
import android.content.Context
import android.media.AudioManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.UiState
import com.taocrypt.micmask.inject.CableOut
import com.taocrypt.micmask.tr
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Run mode → cable to another phone */
@Composable
internal fun CableRows(vm: MainViewModel, st: UiState) {
    // the engine runs in the app here, so the app itself has to be allowed to record
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (!ok) vm.toast(tr("需要麦克风权限才能录音")) }
    SwitchPreference(checked = st.cable, onCheckedChange = { vm.setCable(it); if (it && !vm.hasMicPermission()) ask.launch(Manifest.permission.RECORD_AUDIO) }, title = tr("用音频线接另一部手机"), help = "用音频线接另一部手机", enabled = !st.liveOn,
        summary = tr("变声从耳机孔送进另一部手机的麦克风，用那部手机打电话。任何通话都行，也包括普通电话"))
    if (!st.cable) return
    val am = LocalContext.current.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val plugged by produceState(true) { while (true) { value = CableOut.find(am) != null; kotlinx.coroutines.delay(1000) } }
    Text(if (plugged) tr("✓ 已接上音频线") else tr("还没有插上音频线"), Modifier.padding(horizontal = 16.dp, vertical = 6.dp), fontSize = 13.sp,
        color = if (plugged) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.error)
    WindowDropdownPreference(items = listOf(tr("不限制"), tr("普通通话（2G / 3G UMTS，100–3400 Hz）"), tr("高清通话（HD Voice，80–6400 Hz）"), tr("自己设定频带")), selectedIndex = st.cableCall, title = tr("为通话优化"), help = "为通话优化",
        summary = tr("只送出通话能传的频率。你设得更窄就保持更窄，音高、共振峰和节奏都不动"), onSelectedIndexChange = { vm.setCableCall(it) })
    if (st.cableCall == 3) {
        LabeledSlider("音频线最低频率", "${st.cableLo.roundToInt()} Hz", null, st.cableLo, CableOut.OWN_LO) { vm.setCableBand(lo = (it / 10f).roundToInt() * 10f) }
        LabeledSlider("音频线最高频率", "${st.cableHi.roundToInt()} Hz", null, st.cableHi, CableOut.OWN_HI) { vm.setCableBand(hi = (it / 50f).roundToInt() * 50f) }
    }
    if (st.cableCall != 0) LabeledSlider("音频线峰值上限", "${st.cablePeak.roundToInt()} dB", tr("最响的地方压到这里，防止对方的麦克风输入过载"), st.cablePeak, CableOut.MIN_PEAK..CableOut.MAX_PEAK) {
        vm.setCableBand(peak = it.roundToInt().toFloat()) }
    LabeledSlider("音频线音量", "${st.cableDb.roundToInt()} dB", tr("从低往高调，直到对方听得清楚。声音发炸就调低"), st.cableDb, CableOut.MIN_DB..0f) { vm.setCableDb(it.roundToInt().toFloat()) }
    LabeledSlider("音频线缓冲", "${st.cableBuf} ms", tr("越短延迟越低；声音断断续续就调长。下次开始时生效"), st.cableBuf.toFloat(), CableOut.MIN_BUF.toFloat()..CableOut.MAX_BUF.toFloat()) {
        vm.setCableBuf((it / 10f).roundToInt() * 10) }
    WindowDropdownPreference(items = listOf(tr("自动（先耳机孔，再 USB）"), tr("只用耳机孔"), tr("只用 USB")), selectedIndex = st.cablePort, title = tr("音频线输出口"), help = "音频线输出口",
        summary = tr("同时接着耳机孔和 USB 时，选音频线插在哪里。下次开始时生效"), onSelectedIndexChange = { vm.setCablePort(it) })
}
