package com.taocrypt.micmask

import com.taocrypt.micmask.inject.ConsoleMix
import com.taocrypt.micmask.inject.MixMeter

/**
 * test17: mixer quick switches and info line (shared by the sound card page mixer card and the mixer floating window, consistent behavior).
 *
 * The quick switches all map to existing features; no new state:
 *  - Virtual sound card = sound card mode (liveMode 2) is running; tap = [MainViewModel.startMode] (2) (stops if running, switches over if another mode is running).
 *  - Monitor = [UiState.liveMonitor]; tap = [MainViewModel.requestLiveMonitor] (on speaker, the app shows a confirmation, the floating window needs a second tap within 4 s, same as the voice changing floating window).
 *  - Noise Reduction = [UiState.liveAec] (voice call recording source with echo cancellation + Noise Reduction, same as "Noise Reduction" in the voice changing floating window; switching while voice changing restarts once).
 *  - (since test20 the quick row no longer has a 'Sound Pack' jump key; the SFX tab / section itself remains, see [ConsoleSfx])
 *  - Reverb = voice echo (delayed echo, see [ConsoleEcho]). Since test20 it is a separate echo unit in the injected process (EchoRack) and no longer changes FxChain echo parameters:
 *    switch / amount / position / "Monitor too" = mixer parameters ConsoleMix.P_ECHO_ON / P_ECHO_AMT / P_ECHO_POS / P_ECHO_MON (persisted and delivered with mix_cfg).
 *    While on, amount and position are adjustable in the mixer card / floating window (when position = after mix there is an extra "Echo in monitor too").
 *  - Ducking = the mixer's "Talk-over ducking" (ConsoleMix.P_DUCK).
 *
 * Info line: current mode · chain latency (same latencyParts and algorithm as the floating kX mixer) · backing track alignment delay (MixMeter.delayMs).
 */
object ConsoleQuick {
    const val Q_VSC = 0
    const val Q_MON = 1
    const val Q_NR = 2
    // 3 = formerly 'Sound Pack' (removed in test20), number not reused
    const val Q_REV = 4
    const val Q_DUCK = 5

    class Item(val id: Int, val label: String, val on: Boolean)

    fun echoOn(st: UiState): Boolean = (st.mix.getOrNull(ConsoleMix.P_ECHO_ON) ?: 0f) > 0.5f
    fun echoPos(st: UiState): Int = com.taocrypt.micmask.inject.EchoRack.pos(st.mix.getOrNull(ConsoleMix.P_ECHO_POS) ?: Float.NaN)
    fun echoMon(st: UiState): Boolean = (st.mix.getOrNull(ConsoleMix.P_ECHO_MON) ?: 1f) > 0.5f
    /** position options (index = EchoRack.POS_*) */
    fun echoPosLabels(): List<String> = listOf(tr("效果链后"), tr("kX 后"), tr("JamesDSP 后"), tr("混音后"))

    fun items(st: UiState): List<Item> = listOf(
        Item(Q_VSC, tr("虚拟声卡"), st.liveOn && st.liveMode == 2),
        Item(Q_MON, tr("耳返"), st.liveMonitor),
        Item(Q_NR, tr("降噪"), st.liveAec),
        Item(Q_REV, tr("回荡"), echoOn(st)),
        Item(Q_DUCK, tr("闪避"), (st.mix.getOrNull(ConsoleMix.P_DUCK) ?: 0f) > 0.5f),
    )

    fun toggle(vm: MainViewModel, id: Int, fromFloat: Boolean) {
        val st = vm.state.value
        when (id) {
            Q_VSC -> vm.startMode(2)
            Q_MON -> vm.requestLiveMonitor(!st.liveMonitor, fromFloat = fromFloat)
            Q_NR -> vm.toggleLiveAecAnywhere()
            Q_REV -> setEcho(vm, !echoOn(st))
            Q_DUCK -> vm.setMix(ConsoleMix.P_DUCK, if ((st.mix.getOrNull(ConsoleMix.P_DUCK) ?: 0f) > 0.5f) 0f else 1f)
        }
        L.i("Mixer quick switch $id (${if (fromFloat) "floating window" else "app"})")
    }

    fun echoAmt(vm: MainViewModel): Float = ConsoleEcho.amt(vm.state.value.mix.getOrNull(ConsoleMix.P_ECHO_AMT) ?: ConsoleEcho.DEFAULT)

    /** Reverb on / off (off = the injected process stops feeding new input, the tail fades out naturally, then bypass) */
    fun setEcho(vm: MainViewModel, on: Boolean) { vm.setMix(ConsoleMix.P_ECHO_ON, if (on) 1f else 0f); L.i("Mixer Reverb → ${if (on) "on" else "off"}") }
    /** adjust "Echo amount": saved even when off, used next time it is on */
    fun setEchoAmt(vm: MainViewModel, a: Float) = vm.setMix(ConsoleMix.P_ECHO_AMT, ConsoleEcho.amt(a))
    /** Reverb position (EchoRack.POS_*); the old position's tail fades out naturally */
    fun setEchoPos(vm: MainViewModel, pos: Int) { vm.setMix(ConsoleMix.P_ECHO_POS, pos.coerceIn(0, 3).toFloat()); L.i("Mixer Reverb position → $pos") }
    fun setEchoMon(vm: MainViewModel, on: Boolean) = vm.setMix(ConsoleMix.P_ECHO_MON, if (on) 1f else 0f)

    fun modeText(st: UiState): String =
        if (!st.liveOn) tr("未开始变声") else listOf(tr("AI 变声"), tr("普通变声"), tr("虚拟声卡")).getOrElse(st.liveMode) { "" }

    /** chain latency (same as latencyText of the floating kX mixer: sum of positive items, 'approx.' added if it includes estimates); empty string when there is no data */
    fun latText(l: FloatArray?): String {
        if (l == null || l.size < 5 || l.any { it.isNaN() } || l[0] < 0f) return ""
        val total = l[0] + maxOf(0f, l[1]) + maxOf(0f, l[2]) + maxOf(0f, l[3]) + maxOf(0f, l[4])
        val est = l[2] > 0f || l[4] > 0f
        return tr("延迟 {0}{1} ms", if (est) tr("约 ") else "", total.toInt())
    }

    /**
     * test18: status text when mixer levels cannot be read (meter == null), distinguished by [com.taocrypt.micmask.inject.MicInjector.lastMixErr]:
     * connecting / read failed (retrying) / truly old version (reply received but wrong magic).
     */
    fun meterNullText(): String = when (com.taocrypt.micmask.inject.MicInjector.lastMixErr) {
        com.taocrypt.micmask.inject.MicInjector.MIX_OLD -> tr("注入服务版本过旧，调音台不可用")
        com.taocrypt.micmask.inject.MicInjector.MIX_FAIL -> tr("调音台读取失败，正在重试")
        else -> tr("注入服务连接中…")
    }

    /** info line: mode · chain latency · backing track delay · ducking */
    fun infoLine(st: UiState, lat: FloatArray?, mt: MixMeter?): String {
        val segs = mutableListOf(modeText(st))
        if (st.liveOn) {
            latText(lat).takeIf { it.isNotEmpty() }?.let { segs += it }
            if (st.accSrc != 0 && mt != null) segs += tr("伴奏 +{0} ms", mt.delayMs)
        }
        return segs.joinToString(" · ")
    }
}
