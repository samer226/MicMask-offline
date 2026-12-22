package com.taocrypt.micmask.ui2

import com.taocrypt.micmask.QnnPack
import com.taocrypt.micmask.tr
import com.taocrypt.micmask.trDyn

import com.taocrypt.micmask.Prefs

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.absoluteValue
import com.taocrypt.micmask.inject.FxChain
import com.taocrypt.micmask.inject.FxSpec
import com.taocrypt.micmask.inject.Looper
import com.taocrypt.micmask.inject.OutFilter
import com.taocrypt.micmask.inject.VoicePreset
import com.taocrypt.micmask.inject.VoicePresets
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.RecFormat
import com.taocrypt.micmask.LoopState
import com.taocrypt.micmask.UiState
import com.taocrypt.micmask.ui2.glass.FloatingBottomBar
import com.taocrypt.micmask.ui2.glass.FloatingBottomBarItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Share
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Download
import top.yukonga.miuix.kmp.icon.extended.Edit
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Link
import top.yukonga.miuix.kmp.icon.extended.Mic
import top.yukonga.miuix.kmp.icon.extended.Music
import top.yukonga.miuix.kmp.icon.extended.Pause
import top.yukonga.miuix.kmp.icon.extended.Play
import top.yukonga.miuix.kmp.icon.extended.Share
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.icon.extended.Tune
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.window.WindowDialog
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// ------------------------------------------------------------------ Appearance settings (stored in prefs "ui")

private val KeyColors get() = listOf(tr("壁纸取色") to null, tr("蓝") to Color(0xFF3482FF), tr("绿") to Color(0xFF36D167),
    tr("紫") to Color(0xFF7C4DFF), tr("橙") to Color(0xFFFF5722), tr("粉") to Color(0xFFE91E63), tr("青") to Color(0xFF00BCD4))

private class UiPrefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("ui", 0)
    var mode by mutableIntStateOf(sp.getInt("mode", 0))          // 0 follow system 1 light 2 dark
    var monet by mutableStateOf(sp.getBoolean("monet", true))
    var key by mutableIntStateOf(sp.getInt("key", 0))
    var glass by mutableStateOf(sp.getBoolean("glass", true))
    var oled by mutableStateOf(sp.getBoolean("oled", false))     // pure black background in dark mode
    fun save() = sp.edit().putInt("mode", mode).putBoolean("monet", monet).putInt("key", key).putBoolean("glass", glass).putBoolean("oled", oled).apply()
    fun controller(): ThemeController {
        val m = when (mode) {
            1 -> if (monet) ColorSchemeMode.MonetLight else ColorSchemeMode.Light
            2 -> if (monet) ColorSchemeMode.MonetDark else ColorSchemeMode.Dark
            else -> if (monet) ColorSchemeMode.MonetSystem else ColorSchemeMode.System
        }
        return if (monet) ThemeController(m, keyColor = KeyColors.getOrNull(key)?.second, paletteStyle = ThemePaletteStyle.TonalSpot)
        else ThemeController(m)
    }
}

/** When dark + pure black is on, swap the background / surface to #000 and use very dark gray for cards to keep the layering (OLED power saving) */
@Composable
private fun OledTheme(controller: ThemeController, oled: Boolean, content: @Composable () -> Unit) {
    MiuixTheme(controller = controller) {
        val base = MiuixTheme.colorScheme
        if (oled && base.background.luminance() < 0.5f) {
            val black = Color.Black
            MiuixTheme(colors = base.copy(background = black, surface = black, surfaceVariant = black,
                surfaceContainer = Color(0xFF121212), surfaceContainerHigh = Color(0xFF1A1A1A),
                surfaceContainerHighest = Color(0xFF222222)), content = content)
        } else content()
    }
}

/** v2 UI: four tabs (Voice [AI Voice / Basic Voice / Virtual Sound Card, three segments] / Link / Sounds / Settings) + second-level pages, floating liquid-glass bottom bar */
@Composable
fun V2App(vm: MainViewModel) {
    val ctx = LocalContext.current
    val ui = remember { UiPrefs(ctx) }
    val controller = remember(ui.mode, ui.monet, ui.key) { ui.controller() }
    val dir = if (com.taocrypt.micmask.I18n.rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides dir) { OledTheme(controller, ui.oled) {
        val isLight = MiuixTheme.colorScheme.background.luminance() >= 0.5f
        val window = (ctx as? Activity)?.window
        SideEffect {
            window?.let { w -> WindowCompat.getInsetsController(w, w.decorView).apply {
                isAppearanceLightStatusBars = isLight; isAppearanceLightNavigationBars = isLight } }
        }
        val st by vm.state.collectAsStateWithLifecycle()
        // Toasts are now shown uniformly by MainViewModel (also shown in the background / floating window)
        LaunchedEffect(st.error) { st.error?.let { Toast.makeText(ctx, it, Toast.LENGTH_LONG).show(); vm.clearError() } }

        var sub by rememberSaveable { mutableStateOf<String?>(null) }
        // Section anchor to jump to when opening the tutorial from the help dialog (null = from the start)
        var manualJump by rememberSaveable { mutableStateOf<String?>(null) }
        val shared by com.taocrypt.micmask.SharedIn.uris.collectAsStateWithLifecycle()
        LaunchedEffect(shared) {
            if (shared.isEmpty()) return@LaunchedEffect
            val list = shared; com.taocrypt.micmask.SharedIn.uris.value = emptyList()
            val toSfx = com.taocrypt.micmask.SharedIn.toSfx; com.taocrypt.micmask.SharedIn.toSfx = false
            vm.handleShared(list, toSfx)?.let { if (it == "@sfx") { sub = null; PageJump.go(1) } else sub = it }
        }
        // The home page's current tab is hoisted outward: MainTabs is rebuilt when entering a second-level page and returning, and this restores the original tab
        var mainPage by rememberSaveable { mutableStateOf(0) }
        LaunchedEffect(sub) { com.taocrypt.micmask.L.i("Open page: ${sub ?: "home"}") }
        BackHandler(enabled = sub != null) { sub = null }

        LaunchedEffect(Unit) { vm.initFx() }
        // Sub-pages: push in from the right + the home page recedes slightly and dims; reversed on return (imitates MIUI page transitions)
        AnimatedContent(
            targetState = sub,
            transitionSpec = {
                val forward = targetState != null
                val dur = 380
                val ease = CubicBezierEasing(0.2f, 0.9f, 0.1f, 1f)
                if (forward) {
                    (slideInHorizontally(tween(dur, easing = ease)) { it } + fadeIn(tween(dur / 2))) togetherWith
                        (slideOutHorizontally(tween(dur, easing = ease)) { -it / 4 } + fadeOut(tween(dur, easing = ease), 0.6f))
                } else {
                    (slideInHorizontally(tween(dur, easing = ease)) { -it / 4 } + fadeIn(tween(dur, easing = ease), 0.6f)) togetherWith
                        (slideOutHorizontally(tween(dur, easing = ease)) { it } + fadeOut(tween(dur / 2)))
                }.apply { targetContentZIndex = if (forward) 1f else 0f }
            },
            label = "sub",
        ) { page ->
            Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.background)) {
                when (page) {
                    "tts" -> SubPage(tr("文字转语音"), { sub = null }) { TtsPage(vm, st) }
                    "file" -> SubPage(tr("文件变声"), { sub = null }) { FilePage(vm, st) }
                    "whitelist" -> SubPage(tr("目标应用"), { sub = null }) { WhitelistPage(vm) }
                    "zygtargets" -> SubPage(tr("进程内供音目标应用"), { sub = null }) { WhitelistPage(vm, zyg = true, restart = st.zygRestart) }
                    "theme" -> SubPage(tr("外观"), { sub = null }) { ThemePage(ui) }
                    "about" -> SubPage(tr("关于"), { sub = null }) { AboutPage({ sub = "disclaimer" }, { sub = "refs" }, { sub = "privacy" }, { sub = "feedback" }) }
                    "disclaimer" -> SubPage(tr("免责声明"), { sub = "about" }) { DisclaimerPage() }
                    "refs" -> SubPage(tr("参考项目"), { sub = "about" }) { RefsPage() }
                    "logs" -> SubPage(tr("日志"), { sub = null }) { LogPage(vm) }
                    "mim3" -> SubPage(tr("制作音效包"), { sub = null }) { Mim3Page(vm, st) }
                    "feedback" -> SubPage(tr("反馈问题"), { sub = null }) { FeedbackPage() }
                    "privacy" -> SubPage(tr("隐私说明"), { sub = null }) { PrivacyPage() }
                    "guide" -> SubPage(tr("自制声音与匿名指南"), { sub = null }) { GuidePage() }
                    "procs" -> SubPage(tr("全部进程"), { sub = null }) { ProcsPage() }
                    "links" -> SubPage(tr("模型下载链接"), { sub = null }) { LinksPage() }
                    "manual" -> SubPage(tr("使用教程"), { sub = null; manualJump = null }) { ManualPage(manualJump) }
                    else -> MainTabs(vm, st, ui, mainPage, { mainPage = it }) { sub = it }
                }
            }
        }
        // round10: ordinary audio coming in via share / open-with -> choose "File voice changing / Import local audio / Add to Sound Pack"
        if (st.shareAudioAsk.isNotEmpty()) {
            fun go(r: String?) { r?.let { if (it == "@sfx") { sub = null; PageJump.go(1) } else sub = it } }
            WindowDialog(show = true, title = tr("导入到 MicMask"), summary = tr("收到 {0} 个音频，要用来做什么？", st.shareAudioAsk.size),
                onDismissRequest = { vm.shareAudioChoose(null) }) {
                top.yukonga.miuix.kmp.basic.TextButton(tr("文件变声"), onClick = { go(vm.shareAudioChoose(true)) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("导入本地音频"), onClick = { go(vm.shareAudioToLocal()) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("加入音效包"), onClick = { go(vm.shareAudioChoose(false)) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("取消"), onClick = { vm.shareAudioChoose(null) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        if (st.echoAsk) {
            WindowDialog(show = true, title = tr("外放回音提醒"), onDismissRequest = { vm.echoHintDone(false) }) {
                Text(tr("两人同时开麦时，对方说的话被你这边又变声传了出去，而且声音越来越尖？\n\n外放时对方声音会被麦克风收进去再变声送回，形成回音。每绕一圈就再变一次调，所以越来越尖。请戴耳机，或关闭耳返、调高静音门限。\n\n只要有一方戴耳机，越绕越尖的循环就会断开；两人都戴效果最好。"), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("知道了"), onClick = { vm.echoHintDone(false) }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("不再提示"), onClick = { vm.echoHintDone(true) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        // alpha.32: this phone's system does not allow shell (Shizuku / adb) injection into the microphone
        SaveRecordingDialog(vm, st)
        if (st.shellNoRouteAsk) {
            WindowDialog(show = true, title = tr("这台手机不能用 Shizuku 注入"), onDismissRequest = { vm.dismissShellNoRoute() }) {
                Text(tr("这台手机的系统没有给 shell（Shizuku / adb 启动的服务）音频路由权限（MODIFY_AUDIO_ROUTING），MicMask 没法把变声送进其他应用的麦克风，反复点开始也不会成功。\n\n解决办法：\n· 手机已 ROOT：刷入 MicMask 模块，在「设置 → 运行模式」开启「系统权限模式」（ROOT 模式注入时同样降为 shell 身份，单开 ROOT 模式通常也不行）。\n· 没有 ROOT：可以用普通模式（外放录播），或用传音让电脑 / 另一台手机变声。\n\n已记住这个结果：之后在当前模式下点开始会直接显示这条说明，不再启动注入。切换运行模式、升级 App 或在「设置 → 其他 → 重置换源」后会重新检测。"), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("知道了"), onClick = { vm.dismissShellNoRoute() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("查看说明"), onClick = {
                    vm.dismissShellNoRoute()
                    manualJump = Md.slug(com.taocrypt.micmask.inject.ShellRouteGate.MANUAL_HEADING)
                    sub = "manual"
                }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("下载模块"), onClick = {
                    vm.dismissShellNoRoute()
                    openUrl(ctx, AboutLinks.SITE_MODULE)
                }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        // 2.1.4: module anti-boot-hang self-rescue -- the last boot was abnormal and the module was automatically downgraded / disabled
        st.moduleRescue?.let { r ->
            val why = when (r.reason) {
                "privapp-allowlist" -> tr("系统权限白名单不全（privapp 权限）")
                "micmask-zygisk" -> tr("进程内供音（Zygisk）崩溃")
                "zygisk-env" -> tr("Zygisk 环境（Zygisk 实现冲突或不兼容）")
                "system_server-crash" -> tr("系统服务崩溃")
                "watchdog-loop" -> tr("开机时系统进程反复重启")
                else -> tr("未知（请导出日志）")
            }
            WindowDialog(show = true, title = tr("上次开机异常，模块已自动降级"), onDismissRequest = { vm.dismissModuleRescue() }) {
                Text((if (r.mode == "hard") tr("关闭功能后开机仍然失败，MicMask 模块已整体停用（管理器里显示为已停用），手机这次已正常开机。")
                    else tr("上次开机没有完成（卡在开机画面 45 秒以上，或系统进程反复重启），MicMask 模块已自动关闭「系统权限」和「进程内供音」，手机这次已正常开机。")) +
                    tr("\n\n时间：{0}\n原因猜测：{1}\n\n建议先导出日志反馈，再逐项恢复：每次只恢复一项并重启，能正常开机再恢复另一项。恢复后如果再开机失败，模块会再次自动关闭。恢复需要 ROOT 授权，重启手机后生效。", r.time.ifEmpty { "-" }, why),
                    fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("导出日志反馈"), onClick = { vm.dismissModuleRescue(); sub = "logs" }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("只恢复系统权限"), onClick = { vm.restoreModule(com.taocrypt.micmask.inject.ModuleRescueInfo.Kind.PRIV) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("只恢复进程内供音"), onClick = { vm.restoreModule(com.taocrypt.micmask.inject.ModuleRescueInfo.Kind.ZYG) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("全部恢复"), onClick = { vm.restoreModule(com.taocrypt.micmask.inject.ModuleRescueInfo.Kind.ALL) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("保持关闭"), onClick = { vm.dismissModuleRescue() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        // alpha.32: a third-party Shizuku-compatible build is installed, which exits right after starting the injection process (auto-start does not work either)
        if (st.shizukuCompatAsk) {
            WindowDialog(show = true, title = tr("当前 Shizuku 不是官方版"), onDismissRequest = { vm.dismissShizukuCompat() }) {
                Text(tr("这台手机装的是第三方 Shizuku 兼容版，不是 RikkaApps 的官方 Shizuku。它启动 MicMask 的注入进程后会立即退出（日志里是「ClassNotFoundException: moe.shizuku.api.BinderContainer」），MicMask 换用自启方式也没有成功，反复点开始不会好。\n\n解决办法：卸载这个兼容版，安装官方 Shizuku（RikkaApps 出品，从 GitHub 或 Google Play 下载），启动后回到 MicMask 重新授权。\n\n已记住这个结果：之后在 Shizuku 模式下点开始会直接显示这条说明，不再启动注入。换装官方 Shizuku 后重新授权、切换运行模式、升级 App 或在「设置 → 其他 → 重置换源」后会重新检测。"), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("知道了"), onClick = { vm.dismissShizukuCompat() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("查看说明"), onClick = {
                    vm.dismissShizukuCompat()
                    manualJump = Md.slug(com.taocrypt.micmask.inject.ShizukuCompatGate.MANUAL_HEADING)
                    sub = "manual"
                }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        // latency-help: the "Latency too high?" self-check dialog (opened from the status-row button / feedback triage)
        LatencyHelpDialog(vm, st)
        if (st.monSpeakerAsk) {
            WindowDialog(show = true, title = tr("外放时打开耳返？"), onDismissRequest = { vm.monSpeakerDone(false) }) {
                Text(tr("现在没有戴耳机。耳返会从扬声器放出变声后的声音，再被麦克风收进去，容易啸叫或产生回音，对方也会听到。建议先戴耳机。"), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("取消"), onClick = { vm.monSpeakerDone(false) }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("仍然打开"), onClick = { vm.monSpeakerDone(true) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        if (st.baseMissDialog && !st.importing) {
            WindowDialog(show = true, title = tr("还缺基础模型"), onDismissRequest = { vm.dismissBaseDialog() }) {
                Text(tr("自己导入的音色也要用到基础模型（HuBERT 和 RMVPE），这台手机上还没有。\n\n离线版本不能下载：在电脑上准备好基础模型文件（hubert 和 rmvpe 的 .onnx，或包含它们的模型 zip），拷到手机后在 AI 变声页点「导入模型」。之后你导入的音色就能用了。\n\n下载链接：「设置 → 模型下载链接」。"), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("知道了"), onClick = { vm.dismissBaseDialog() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
            }
        }
        // Per-voice configuration: the config carried by the imported package differs from the one already on this device, ask whether to overwrite or keep
        st.vcfgImportAsk.firstOrNull()?.takeIf { !st.importing }?.let { vid ->
            WindowDialog(show = true, title = tr("导入的音色带有配置"), onDismissRequest = { vm.vcfgImportAnswer(vid, false) }) {
                Text(tr("「{0}」在本机已有单独配置。用导入包里的配置覆盖本机，还是保留本机的？", vm.voiceLabel(vid)), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("覆盖"), onClick = { vm.vcfgImportAnswer(vid, true) }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("保留本机"), onClick = { vm.vcfgImportAnswer(vid, false) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        if (st.importing && st.importTotal > 0) {
            WindowDialog(show = true, title = tr("正在导入模型"), summary = "${st.importDone}/${st.importTotal}  ${st.importName}") {
                LinearProgressIndicator(progress = st.importDone.toFloat() / st.importTotal.coerceAtLeast(1))
            }
        }
    } }
}

private val tabSpring = spring<Float>(dampingRatio = 0.86f, stiffness = 260f)

private data class Tab(val title: String, val icon: ImageVector)
private val Tabs get() = listOf(Tab(tr("变声"), MiuixIcons.Mic), Tab(tr("语音"), MiuixIcons.Music), Tab(tr("手机"), MiuixIcons.Info), Tab(tr("设置"), MiuixIcons.Settings))

/** Request the home page to switch to a page ([page]: 0 Voice 1 Sounds (sound packs) 2 Phone 3 Settings), the request number increments */
internal object PageJump {
    val req = androidx.compose.runtime.mutableIntStateOf(0)
    @Volatile var page = 0
    var done = 0
    fun go(p: Int) { page = p; req.intValue++ }
}

@Composable
private fun MainTabs(vm: MainViewModel, st: UiState, ui: UiPrefs, page0: Int, onPage: (Int) -> Unit, open: (String) -> Unit) {
    val pager = rememberPagerState(initialPage = page0.coerceIn(0, Tabs.size - 1)) { Tabs.size }
    LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.collect { onPage(it) } }
    // External request to switch page (round 6: after a shared audio is imported into a sound pack, jump to the sound pack page)
    val jump = PageJump.req.intValue
    LaunchedEffect(jump) { if (jump > PageJump.done) { PageJump.done = jump; pager.animateScrollToPage(PageJump.page.coerceIn(0, Tabs.size - 1), animationSpec = tabSpring) } }
    val scope = rememberCoroutineScope()
    // after-211: double-tapping the current page in the bottom bar -> scroll back to top and restore content temporarily expanded on this page to the default (rebuild this page's list; collapsed groups remembered in settings keep the user's choice)
    val topReq = remember { androidx.compose.runtime.mutableStateListOf(*Array(Tabs.size) { 0 }) }
    val resetGen = remember { androidx.compose.runtime.mutableStateListOf(*Array(Tabs.size) { 0 }) }
    val lastTap = remember { longArrayOf(0L, -1L) }  // [time, page]
    val tabTap: (Int) -> Unit = { i ->
        val now = android.os.SystemClock.uptimeMillis()
        if (i == pager.currentPage && lastTap[1] == i.toLong() && now - lastTap[0] < 400L) { topReq[i]++; lastTap[0] = 0L }
        else { lastTap[0] = now; lastTap[1] = i.toLong(); if (i != pager.targetPage) scope.launch { pager.animateScrollToPage(i, animationSpec = tabSpring) } }
    }
    val floating = Build.VERSION.SDK_INT >= 33
    val surface = MiuixTheme.colorScheme.surface
    val backdrop = rememberLayerBackdrop { drawRect(surface); drawContent() }
    Scaffold(
        bottomBar = {
            if (!floating) NavigationBar {
                Tabs.forEachIndexed { i, t -> NavigationBarItem(selected = pager.currentPage == i,
                    onClick = { tabTap(i) }, icon = t.icon, label = t.title) }
            }
        },
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
    ) { _ ->
        Box(Modifier.fillMaxSize()) {
            HorizontalPager(pager, Modifier.fillMaxSize().then(if (floating) Modifier.layerBackdrop(backdrop) else Modifier),
                beyondViewportPageCount = 1) { page ->
                val sb = MiuixScrollBehavior()
                Scaffold(modifier = Modifier.graphicsLayer {
                        // On page flips: the page leaving shrinks slightly and fades, the page entering does the reverse, reducing the "hard cut" feel
                        val off = ((pager.currentPage - page) + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                        alpha = 1f - off * 0.35f
                        val sc = 1f - off * 0.06f
                        scaleX = sc; scaleY = sc
                    }, topBar = { TopAppBar(title = Tabs[page].title, scrollBehavior = sb) },
                    contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0)) { pad ->
                    val bottom = if (floating) 100.dp else 16.dp
                    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
                    val req = topReq[page]
                    val done = remember { intArrayOf(req) }
                    LaunchedEffect(req) {
                        if (req != done[0]) { done[0] = req; listState.animateScrollToItem(0); resetGen[page]++ }
                    }
                    androidx.compose.runtime.key(resetGen[page]) {
                    LazyColumn(
                        Modifier.fillMaxSize().overScrollVertical().nestedScroll(sb.nestedScrollConnection),
                        state = listState,
                        contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = bottom),
                    ) {
                        when (page) {
                            0 -> voicePage(vm, st, open)
                            1 -> soundBoardPage(vm, st, open)
                            2 -> phonePage(vm, st, pager.currentPage == page, open)
                            else -> settingsPage(vm, st, open)
                        }
                    }
                    }
                }
            }
            if (floating) {
                FloatingBottomBar(
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp)
                        .clickable(remember { MutableInteractionSource() }, null) {},
                    // Use targetPage: when switching across two pages currentPage passes through the middle page, and if the glass bar got the middle page it would call onSelected back and stop the flip halfway
                    selectedIndex = { pager.targetPage },
                    onSelected = { i -> if (i != pager.targetPage) scope.launch { pager.animateScrollToPage(i, animationSpec = tabSpring) } },
                    backdrop = backdrop,
                    onReselect = { tabTap(pager.targetPage) },
                    tabsCount = Tabs.size,
                    isBlurEnabled = ui.glass,
                    isGaussianBlurEnabled = !ui.glass,
                ) {
                    Tabs.forEachIndexed { i, t ->
                        FloatingBottomBarItem(onClick = { tabTap(i) },
                            modifier = Modifier.defaultMinSize(minWidth = 72.dp)) {
                            Icon(t.icon, t.title, tint = MiuixTheme.colorScheme.onSurface)
                            Text(t.title, fontSize = 11.sp, lineHeight = 14.sp, color = MiuixTheme.colorScheme.onSurface,
                                maxLines = 1, softWrap = false, overflow = TextOverflow.Visible)
                        }
                    }
                }
            }
        }
    }
    // Result of the speed test: it can be started on the Voice and on the Phone tab
    st.benchDialog?.let { msg ->
        top.yukonga.miuix.kmp.window.WindowDialog(show = true, title = tr("性能测试结果"), onDismissRequest = { vm.dismissBenchDialog() }) {
            Text(trDyn(msg), fontSize = 14.sp)
            top.yukonga.miuix.kmp.basic.TextButton(tr("知道了"), onClick = { vm.dismissBenchDialog() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
        }
    }
    // AI / pitch page LiveCard share the ui state, nothing extra to handle
}

@Composable
private fun SubPage(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Scaffold(topBar = {
        SmallTopAppBar(title = title, navigationIcon = {
            IconButton(onClick = onBack, modifier = Modifier.padding(start = 12.dp)) { Icon(MiuixIcons.Back, tr("返回")) }
        })
    }) { pad -> Box(Modifier.padding(top = pad.calculateTopPadding()).fillMaxSize()) { content() } }
}

internal val PagePad = PaddingValues(horizontal = 12.dp)
private val Summary @Composable get() = MiuixTheme.colorScheme.onSurfaceVariantSummary

// ------------------------------------------------------------------ Main control card (shared by the three tabs)

/** mode: 0=AI 1=pitch 2=sound card (the sound card temporarily reuses the pitch-shift chain, effects come in the next version) */
@Composable
private fun HeroCard(vm: MainViewModel, st: UiState, mode: Int) {
    val ai = mode == 0
    val mine = st.liveOn && st.liveMode == mode
    val otherMode = st.liveOn && !mine
    val primary = MiuixTheme.colorScheme.primary
    val onPrimary = MiuixTheme.colorScheme.onPrimary
    val cSpec = tween<androidx.compose.ui.graphics.Color>(420)
    val c1 by animateColorAsState(if (mine) primary else MiuixTheme.colorScheme.surfaceContainer, cSpec, label = "c1")
    val c2 by animateColorAsState(if (mine) primary.copy(alpha = 0.65f) else MiuixTheme.colorScheme.surfaceContainer, cSpec, label = "c2")
    val bg = Brush.linearGradient(listOf(c1, c2))
    val fg by animateColorAsState(if (mine) onPrimary else MiuixTheme.colorScheme.onSurface, cSpec, label = "fg")
    val fg2 by animateColorAsState(if (mine) onPrimary.copy(alpha = 0.8f) else Summary, cSpec, label = "fg2")
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(top = 4.dp, bottom = 12.dp).animateContentSize(), insideMargin = PaddingValues(0.dp)) {
        Column(Modifier.background(bg).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(CircleShape).background(if (mine) onPrimary.copy(alpha = 0.2f) else primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center) {
                    Icon(listOf(MiuixIcons.Mic, MiuixIcons.Tune, MiuixIcons.Music, MiuixIcons.Edit)[mode], null, tint = if (mine) onPrimary else primary)
                }
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(when { mine -> tr("正在变声"); otherMode -> tr("另一模式运行中"); else -> tr("未运行") },
                        fontWeight = FontWeight.Bold, fontSize = 20.sp, color = fg)
                    val target = vm.whitelist()
                    Text(if (st.speakerMode) tr("外放模式 · 扬声器播放，对方也会听到原声") else if (vm.scopeAuto()) tr("自动识别录音应用 · {0}", if (st.liveAec) tr("通话录音") else tr("原始麦克风")) else if (target.isEmpty()) tr("未选目标应用 · 仅本机试听") else tr("目标 {0} 个应用 · {1}", target.size, if (st.liveAec) tr("通话录音") else tr("原始麦克风")),
                        fontSize = 13.sp, color = fg2)
                }
                HelpIcon(listOf("AI 变声", "普通变声", "虚拟声卡", "语音转写变声")[mode], Modifier.align(Alignment.Top), tint = fg2)
            }
            if (ai) Text(tr("音色 {0}", if (st.liveVoice.isEmpty()) tr("未安装") else vm.voiceLabel(st.liveVoice)) +
                (if (st.voicePending.isNotEmpty()) " · " + tr("正在切换到 {0}…", vm.voiceLabel(st.voicePending))
                 else if (st.liveBench.isNotEmpty()) " · ${trDyn(st.liveBench)}" else ""), fontSize = 13.sp, color = fg2, maxLines = 2)
            // rt-overload: when the NPU vocoder check did not pass in the gray zone (the summary has "NPU 校验 … 未过"), show an extra line on its own
            if (ai && st.voicePending.isEmpty() && st.liveBench.contains("NPU 校验")) Text(
                if (st.liveBench.contains("音质可能下降")) tr("该音色的 NPU 声码器校验未通过，已改用 CPU 整图声码器，音质可能下降。可以在「高级」里把声码器设为 NEON fp16 试试")
                else tr("该音色的 NPU 声码器校验未通过，已改用 NEON fp16 声码器（CPU 负载更高）。若出现卡顿，把档位改成省电"),
                fontSize = 12.sp, color = fg2)
            if (otherMode) Text(tr("{0} 正在运行，先回到那一页停止，再在这里开始。", listOf(tr("AI 变声"), tr("普通变声"), tr("虚拟声卡"), tr("语音转写变声")).getOrElse(st.liveMode) { "" }),
                fontSize = 12.sp, color = fg2)
            if (st.speakerMode && !st.liveOn && mode < 2) {
                Text(tr("普通模式（录播）：按住下方按钮录一句，松手自动转换并从扬声器播放；悬浮窗里也能按住录音。"),
                    fontSize = 12.sp, color = fg2)
                TextButton(tr("授权 Shizuku（切换到实时变声）"), onClick = { vm.setNormalMode(false) }, modifier = Modifier.fillMaxWidth())
                return@Column
            }
            if (mine && st.livePerf.isNotEmpty()) {
                // Performance status row: tap to expand per-stage timings (borrowed from mobile-rvc)
                var open by rememberSaveable { mutableStateOf(false) }
                // latency-help: when "Show latency numbers" is off, show "Smooth / Slow"; long-press shows the numbers temporarily for 5 seconds
                var peek by remember { mutableStateOf(false) }
                LaunchedEffect(peek) { if (peek) { kotlinx.coroutines.delay(5000); peek = false } }
                val fluent = st.livePerfFluent
                val perfText = if (!st.showLatNum && !peek && fluent != null) (if (fluent) tr("流畅") else tr("偏慢")) else st.livePerf
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .pointerInput(Unit) { detectTapGestures(onTap = { open = !open }, onLongPress = { peek = true }) }.padding(vertical = 2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(perfText + if (open) "  ▴" else "  ▾", Modifier.weight(1f), fontSize = 13.sp, color = fg, fontWeight = FontWeight.Medium)
                        Text(tr("延迟太高？"), fontSize = 12.sp, color = fg2, maxLines = 1,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { LatencyHelpUi.open() }.padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                    val warn = trDyn(st.liveMsg).lines().filter { it.startsWith("⚠") }
                    warn.forEach { Text(it, fontSize = 12.sp, color = fg2) }
                    if (open) {
                        Text(st.livePerfDetail, fontSize = 12.sp, color = fg2)
                        Text(trDyn(st.liveMsg.lines().first()), fontSize = 11.sp, color = fg2, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            } else if (st.liveMsg.isNotEmpty() && (mine || !st.liveOn)) Text(trDyn(st.liveMsg), fontSize = 12.sp, color = fg2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Button(
                onClick = { vm.startMode(mode) },
                enabled = !otherMode && !st.liveBenching,
                modifier = Modifier.fillMaxWidth(),
                colors = if (mine) ButtonDefaults.buttonColors(color = onPrimary) else ButtonDefaults.buttonColorsPrimary(),
            ) {
                Text(if (mine) tr("停止") else tr("开始"), fontWeight = FontWeight.SemiBold, color = if (mine) primary else onPrimary)
            }
        }
    }
    if (st.speakerMode && !st.liveOn && mode < 2) { ClipRecorder(vm, st, mode); return }
    // Hold-to-record preview (release to play back, swipe up to cancel); with push to talk it would only record the closed microphone
    if (mine && st.ptt) TalkButton(vm, st) else HoldToRecord(vm, st, enabled = mine)
}

/** Push to talk: the others hear the voice only while this, or the button in the floating window, is held */
@Composable
private fun TalkButton(vm: MainViewModel, st: UiState) {
    Box(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 12.dp).height(64.dp).clip(RoundedCornerShape(32.dp))
        .background(if (st.talking) Color(0xFFE5484D) else MiuixTheme.colorScheme.primary)
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                try {
                    vm.talk(true)
                    while (true) { val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break; if (!c.pressed) break; c.consume() }
                } finally { vm.talk(false) }   // also when the page disappears under the finger
            }
        }, contentAlignment = Alignment.Center) {
        Text(if (st.talking) tr("● 正在说话，松开就停") else tr("按住说话（现在听不到你）"), color = MiuixTheme.colorScheme.onPrimary, fontWeight = FontWeight.SemiBold)
    }
}

/** Record-and-play (speaker mode): hold to record, release to convert; swipe up to cancel */
@Composable
internal fun ClipRecorder(vm: MainViewModel, st: UiState, mode: Int, auto: Boolean = true) {
    val ctx = LocalContext.current
    val primary = MiuixTheme.colorScheme.primary
    var cancel by remember { mutableStateOf(false) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) Toast.makeText(ctx, tr("需要麦克风权限才能录音"), Toast.LENGTH_LONG).show()
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val cancelPx = with(density) { 72.dp.toPx() }
    val enabled = !st.clipBusy
    val rec = st.recording
    val bgc by animateColorAsState(when { !enabled -> MiuixTheme.colorScheme.surfaceContainer; cancel -> Color(0xFFE5484D)
        rec -> primary; else -> primary.copy(alpha = 0.12f) }, label = "clipc")
    val fgc = if (rec || cancel) MiuixTheme.colorScheme.onPrimary else if (enabled) primary else Summary
    Box(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 12.dp).height(64.dp)
        .clip(RoundedCornerShape(32.dp)).background(bgc)
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                if (!vm.hasMicPermission()) { perm.launch(android.Manifest.permission.RECORD_AUDIO); return@awaitEachGesture }
                cancel = false; vm.clipStart(mode)
                while (true) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                    cancel = (down.position.y - c.position.y) > cancelPx
                    if (!c.pressed) break
                    c.consume()
                }
                if (cancel) vm.clipCancel() else vm.clipStop(mode, auto)
                cancel = false
            }
        }, contentAlignment = Alignment.Center) {
        Text(when {
            st.clipBusy -> "${trDyn(st.clipStage)} ${(st.clipProgress * 100).roundToInt()}%"
            cancel -> tr("松开取消")
            rec -> tr("录音中 %d:%02d · 松手转换，上滑取消").format(st.recElapsedMs / 60000, st.recElapsedMs / 1000 % 60)
            else -> tr("按住 录一句")
        }, color = fgc, fontWeight = FontWeight.SemiBold)
    }
    if (st.clipBusy) LinearProgressIndicator(progress = st.clipProgress, modifier = Modifier.padding(PagePad).padding(bottom = 12.dp))
}

@Composable
private fun HoldToRecord(vm: MainViewModel, st: UiState, enabled: Boolean) {
    val primary = MiuixTheme.colorScheme.primary
    var pressed by remember { mutableStateOf(false) }
    var cancel by remember { mutableStateOf(false) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val cancelPx = with(density) { 72.dp.toPx() }
    val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.96f else 1f, label = "hold")
    val bgc by animateColorAsState(when { !enabled -> MiuixTheme.colorScheme.surfaceContainer; cancel -> androidx.compose.ui.graphics.Color(0xFFE5484D)
        pressed -> primary; else -> primary.copy(alpha = 0.12f) }, label = "holdc")
    val fgc = if (pressed || cancel) MiuixTheme.colorScheme.onPrimary else if (enabled) primary else Summary
    Box(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 12.dp).height(56.dp).graphicsLayer { scaleX = scale; scaleY = scale }
        .clip(androidx.compose.foundation.shape.RoundedCornerShape(28.dp)).background(bgc)
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                pressed = true; cancel = false; vm.holdPreview(true)
                while (true) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                    cancel = (down.position.y - c.position.y) > cancelPx
                    if (!c.pressed) break
                    c.consume()
                }
                vm.holdPreview(false, cancel); pressed = false; cancel = false
            }
        }, contentAlignment = Alignment.Center) {
        Text(when { !enabled -> tr("开始变声后可按住录制预览"); cancel -> tr("松开取消"); pressed -> tr("录制中 {0}s · 松手回放，上滑取消", st.previewLeft)
            st.previewPhase == 2 -> tr("转换中…"); st.previewPhase == 3 -> tr("播放中 {0}s · 按住重录", st.previewLeft); else -> tr("按住 录制预览") },
            color = fgc, fontWeight = FontWeight.SemiBold)
    }
}

// ------------------------------------------------------------------ Card grid / list

internal class Tile(val text: String, val sel: Boolean, val accent: Boolean = false, val sub: String? = null,
                    val onLong: (() -> Unit)? = null, val action: (@Composable () -> Unit)? = null, val onClick: () -> Unit)

/** Title + grid / list toggle (remembered globally) */
@Composable
private fun SectionHead(help: String, vm: MainViewModel, st: UiState, items: () -> List<HelpItem> = { emptyList() }) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SmallTitle(tr(help), Modifier.weight(1f))
        HelpIcon(help, items = items)
        Text(if (st.gridLayout) tr("▦ 网格") else tr("☰ 列表"), Modifier.padding(end = 24.dp).clip(RoundedCornerShape(10.dp))
            .clickable { vm.setGridLayout(!st.gridLayout) }.padding(horizontal = 10.dp, vertical = 4.dp),
            fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
    }
}

@Composable
private fun TileCell(t: Tile, grid: Boolean, modifier: Modifier) {
    val primary = MiuixTheme.colorScheme.primary
    val bg by animateColorAsState(if (t.sel) primary else MiuixTheme.colorScheme.secondaryContainer, label = "tile")
    val fg = if (t.sel) MiuixTheme.colorScheme.onPrimary else if (t.accent) primary else MiuixTheme.colorScheme.onSecondaryContainer
    Box(modifier.clip(RoundedCornerShape(16.dp)).background(bg)
        .pointerInput(t.text, t.onLong, t.onClick) { detectTapGestures(onTap = { t.onClick() }, onLongPress = { t.onLong?.invoke() }) }) {
        if (grid) Column(Modifier.fillMaxWidth().defaultMinSize(minHeight = 64.dp).padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(t.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (t.sub != null) Text(t.sub, fontSize = 11.sp, color = fg.copy(alpha = 0.7f), maxLines = 1)
            if (t.action != null) { Spacer(Modifier.height(4.dp)); t.action.invoke() }
        } else Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (t.sub != null) Text(t.sub, fontSize = 12.sp, color = fg.copy(alpha = 0.7f))
            }
            t.action?.invoke()
        }
    }
}

/** Default multi-row multi-column cards (3 columns); list mode has one per row */
@Composable
private fun TileGroup(tiles: List<Tile>, grid: Boolean, cols: Int = 3) {
    Column(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 4.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (grid) tiles.chunked(cols).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { t -> TileCell(t, true, Modifier.weight(1f)) }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        } else tiles.forEach { t -> TileCell(t, false, Modifier.fillMaxWidth()) }
    }
}

// ------------------------------------------------------------------ Preset row (built-in + saved + save / import)

@Composable
private fun PresetBar(vm: MainViewModel, st: UiState, mode: Int, builtins: List<String>, about: String?, subs: List<String>? = null, onBuiltin: (Int) -> Unit) {
    val selected = if (mode == 2) st.fxCardPreset else st.fxPreset
    val mine = st.userPresets[mode].orEmpty()
    var saving by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<com.taocrypt.micmask.UserPreset?>(null) }
    val primary = MiuixTheme.colorScheme.primary
    @Composable fun Chip(text: String, sel: Boolean, accent: Boolean = false, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
        val bg by animateColorAsState(if (sel) primary else MiuixTheme.colorScheme.secondaryContainer, label = "chip")
        Box(Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp)).background(bg)
            .pointerInput(text, onLong) { detectTapGestures(onTap = { onClick() }, onLongPress = { onLong?.invoke() }) }
            .padding(horizontal = 16.dp, vertical = 9.dp)) {
            Text(text, fontSize = 14.sp, color = if (sel) MiuixTheme.colorScheme.onPrimary else if (accent) primary else MiuixTheme.colorScheme.onSecondaryContainer)
        }
    }
    val entries = buildList {
        builtins.forEachIndexed { i, n -> add(Tile(tr(n), selected == n, sub = subs?.getOrNull(i)?.takeIf { it.isNotEmpty() }) { onBuiltin(i) }) }
        mine.forEach { p -> add(Tile("★ " + p.name, selected == p.name, onLong = { menu = p }) { vm.applyUserPreset(p) }) }
        add(Tile(tr("＋ 新建配置"), false, accent = true) { saving = true })
        add(Tile(tr("导入"), false, accent = true) { vm.importPresetFromClipboard() })
    }
    TileGroup(entries, st.gridLayout)
    if (about != null) Text("${tr(selected)}: $about", Modifier.padding(horizontal = 24.dp, vertical = 4.dp), fontSize = 12.sp, color = Summary)
    // The ★ preset being adjusted, once something differs from what is stored
    val base = mine.firstOrNull { it.name == if (selected == "自定义") st.fxBase[mode] else selected }
    if (base != null && !base.sounds(vm.currentPreset(mode, base.name, st))) TextButton(tr("把修改保存到 ★ {0}", base.name), onClick = { vm.updateUserPreset(mode, base.name) },
        modifier = Modifier.fillMaxWidth().padding(PagePad).padding(vertical = 6.dp), colors = ButtonDefaults.textButtonColorsPrimary())
    if (mine.isNotEmpty()) Text(tr("长按 ★ 预设可分享、重命名、删除"), Modifier.padding(horizontal = 24.dp, vertical = 4.dp), fontSize = 11.sp, color = Summary)
    if (saving) {
        var text by remember { mutableStateOf("") }
        var from by remember { mutableIntStateOf(0) }
        // null = the current settings; a built-in voice starts without extra volume or emotion layers
        val starts = remember { listOf<com.taocrypt.micmask.UserPreset?>(null) + mine + (if (mode == 2) cardPresets.map { (n, f) -> com.taocrypt.micmask.UserPreset(n, 2, 0f, f.toList()) }
            else pitchPresets.map { com.taocrypt.micmask.UserPreset(it.name, 1, it.semisAt(st.presetLevel), it.at(st.presetLevel).toList(), 0f, com.taocrypt.micmask.inject.ExprSel().encode()) }) }
        WindowDialog(show = true, title = tr("新建配置"), summary = if (mode == 1) tr("保存音调、音量、情绪和这一页的全部滑块。建好后直接调滑块，再点「把修改保存到」。")
            else tr("保存全部旋钮推子。建好后直接调整，再点「把修改保存到」。"), onDismissRequest = { saving = false }) {
            Column {
                TextField(value = text, onValueChange = { text = it.take(24) }, label = tr("名称"), singleLine = true)
                WindowDropdownPreference(items = starts.mapIndexed { i, p -> if (p == null) tr("当前设置") else if (i <= mine.size) "★ " + p.name else tr(p.name) },
                    selectedIndex = from, title = tr("从哪里开始"), help = "从哪里开始", onSelectedIndexChange = { from = it })
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("取消"), onClick = { saving = false }, modifier = Modifier.weight(1f))
                    TextButton(tr("保存"), onClick = { vm.createPreset(mode, text, starts[from]); saving = false }, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
    menu?.let { p ->
        var text by remember(p) { mutableStateOf(p.name) }
        WindowDialog(show = true, title = p.name, onDismissRequest = { menu = null }) {
            Column {
                TextField(value = text, onValueChange = { text = it.take(24) }, label = tr("名称"), singleLine = true)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("删除"), onClick = { vm.deleteUserPreset(mode, p.name); menu = null }, modifier = Modifier.weight(1f))
                    TextButton(tr("分享"), onClick = { vm.sharePreset(p); menu = null }, modifier = Modifier.weight(1f))
                    TextButton(tr("保存"), onClick = { vm.renameUserPreset(mode, p.name, text); menu = null }, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Voice changing (AI / pitch dual mode)

private fun LazyListScope.voicePage(vm: MainViewModel, st: UiState, open: (String) -> Unit) {
    item(key = "mode_switch") { ModeSwitch(vm, st) }
    item(key = "quick") { QuickButtons(vm, st) }
    when (st.voiceTab) { 0 -> aiPage(vm, st, open); 1 -> pitchPage(vm, st, open); 2 -> soundCardPage(vm, st); else -> speechPage(vm, st) }
}

@Composable
private fun ModeSwitch(vm: MainViewModel, st: UiState) {
    val primary = MiuixTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().padding(PagePad).padding(top = 4.dp, bottom = 4.dp)
        .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).background(MiuixTheme.colorScheme.secondaryContainer).padding(4.dp)) {
        // Three segments: English does not fit in full names, so short forms are used
        when (com.taocrypt.micmask.I18n.code) { "en" -> listOf("AI", "Basic", "Card", "Speech"); "fr" -> listOf("IA", "Base", "Carte", "Parole"); "ar" -> listOf("ذكاء", "أساسي", "بطاقة", "كلام")
            else -> listOf(tr("AI 变声"), tr("普通变声"), tr("虚拟声卡"), tr("语音转写变声")) }.forEachIndexed { i, n ->
            val sel = st.voiceTab == i
            val bg by animateColorAsState(if (sel) primary else androidx.compose.ui.graphics.Color.Transparent, tween(260), label = "seg$i")
            Box(Modifier.weight(1f).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).background(bg)
                .clickable {
                    // after-211: tapping a segment only flips the page and no longer switches mode directly while running (previously AI <-> Basic / Sound Card required stop + restart and was occasionally treated as a stop);
                    // when the other mode is running, that page shows "Another mode is running" and grays out the start button, and the running segment's title gets a small dot in front
                    if (st.voiceTab != i) vm.setVoiceTab(i)
                }.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                val fgSeg = if (sel) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (st.liveOn && st.liveMode == i) Box(Modifier.padding(end = 5.dp).size(6.dp).clip(CircleShape)
                        .background(if (sel) MiuixTheme.colorScheme.onPrimary else primary))
                    Text(n, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, softWrap = false, color = fgSeg)
                }
            }
        }
    }
}

@Composable
private fun GainBody(vm: MainViewModel, mode: Int, db: Float) {
            var input by remember { mutableStateOf(false) }
            // Round 6: -24 ~ +24 dB, 0.5 dB steps; tap the value to type it directly
            ControlHead("音量增益", "${fmtSigned(db)} dB", bold = true, onReset = if (db != 0f) ({ vm.setGain(mode, 0f) }) else null) { input = true }
            Slider(value = db, onValueChange = { vm.setGain(mode, snapTo(it, 0.5f)) },
                valueRange = com.taocrypt.micmask.GAIN_MIN..com.taocrypt.micmask.GAIN_MAX)
            Text(tr("对方听着太小声就调高；声音发炸、破音就调低。开着变声也能实时调。高增益时输出由限幅器压住峰值，不会硬削波。点数值可直接输入。"), fontSize = 12.sp, color = Summary)
            if (input) NumberInputDialog(tr("音量增益"), "dB", db, com.taocrypt.micmask.GAIN_MIN, com.taocrypt.micmask.GAIN_MAX, 0.5f, { input = false }) { vm.setGain(mode, it) }
}

/**
 * after-211: AI voice "post effects": after the AI output, apply the voice of Basic Voice (without pitch) or the effects of the Virtual Sound Card, with no separate parameters.
 * Switching during voice changing takes effect immediately; tapping "Go tune" jumps to the matching page (only switches the page, not the voice changing method).
 */
@Composable
private fun AiPostFxBody(vm: MainViewModel, st: UiState) {
    ControlHead("后期效果", bold = true)
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(tr("无") to com.taocrypt.micmask.AiPostFx.NONE, tr("普通变声") to com.taocrypt.micmask.AiPostFx.NORMAL,
            tr("虚拟声卡") to com.taocrypt.micmask.AiPostFx.CARD).forEach { (t, v) ->
            val on = st.aiPostFx == v
            Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp))
                .background(if (on) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer)
                .clickable { vm.setAiPostFx(v) }, contentAlignment = Alignment.Center) {
                Text(t, fontSize = 13.sp, maxLines = 1,
                    color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
    val src = st.aiPostFx
    if (src == com.taocrypt.micmask.AiPostFx.NONE) {
        Text(tr("AI 输出后再套一层「普通变声」或「虚拟声卡」的效果。"), fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
    } else {
        val preset = if (src == com.taocrypt.micmask.AiPostFx.CARD) st.fxCardPreset else st.fxPreset
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (src == com.taocrypt.micmask.AiPostFx.CARD) tr("套用声卡：{0}", tr(preset)) else tr("套用普通变声音色：{0}", tr(preset)),
                Modifier.weight(1f), fontSize = 13.sp)
            Text(tr("去调参 ›"), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary,
                modifier = Modifier.clickable { vm.setVoiceTab(src) })
        }
        Text(if (src == com.taocrypt.micmask.AiPostFx.NORMAL) tr("只用音色，不含音调；改动即时生效。")
            else tr("改旋钮推子即时生效。"), fontSize = 12.sp, color = Summary)
        val g = com.taocrypt.micmask.AiPostFx.gateDb(src, st.fx.toFloatArray(), st.fxCard.toFloatArray())
        if (g != null) Text(tr("所选来源开着噪声门（{0} dB），可能切掉字尾。", fmtSigned(g)),
            fontSize = 12.sp, color = MiuixTheme.colorScheme.error, modifier = Modifier.padding(top = 2.dp))
    }
    Text(tr("普通模式和传音「为对方变声」不支持。"), fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 2.dp))
}

/**
 * AI real-time voice changing "Advanced": collapsed by default.
 * 2026-12 rearrangement: grouped by function, ordered by usage frequency within a group (common groups first); experimental items moved into the default-collapsed "Experimental".
 * Layout only: each item's setting key, default value, effective logic and display conditions (NPU only on Snapdragon, experimental benchmark only on non-Dimensity, etc.) are unchanged.
 */
@Composable
private fun AiAdvanced(vm: MainViewModel, st: UiState) {
    var open by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(top = 14.dp).clip(RoundedCornerShape(8.dp)).clickable { open = !open }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(tr("高级"), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        val custom = st.aiTier != 0 || st.aiGate != com.taocrypt.micmask.LiveRvc.GATE_DB || st.aiFeatTh != 3 || st.aiSynTh != 4 || vm.aiVocoder() != 0 || vm.aiHubNpu() || vm.aiPitchBeside() || vm.indexCap() != com.taocrypt.micmask.IndexConvert.CAP_DEFAULT ||
            vm.aiSchedCustom()
        if (!open && custom) Text(tr("已自定义  "), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
        Text(if (open) tr("收起 ▴") else tr("展开 ▾"), fontSize = 13.sp, color = Summary)
    }
    if (!open) return
    // ① Performance and latency: tier is the most used, threads next, core assignment / ADPF rarely touched
    AdvGroupTitle(tr("性能与延迟"), tr("断音、卡顿或想再快一点时先调这里"))
    val best = com.taocrypt.micmask.SpeedProfile.suggested
    val profile = com.taocrypt.micmask.SpeedProfile.of(st.aiTier, st.aiFeatTh, st.aiSynTh, vm.aiF0Fcpe(), vm.fcpeReady())
    ControlHead("速度方案", modifier = Modifier.padding(top = 8.dp))
    SchedChips(com.taocrypt.micmask.SpeedProfile.entries.map { it.ordinal to tr(it.label) } + (-1 to tr("自定义")), profile?.ordinal ?: -1) { i ->
        com.taocrypt.micmask.SpeedProfile.entries.getOrNull(i)?.let { vm.setSpeedProfile(it) } }
    Text(tr("适合这台手机：{0}（最高 {1} GHz）。", tr(best.label), "%.1f".format(com.taocrypt.micmask.SpeedProfile.topKhz / 1e6f)) + " " + when (profile) {
        com.taocrypt.micmask.SpeedProfile.BUDGET -> tr("每 0.5 秒算一次，最省力，声音来得最晚")
        com.taocrypt.micmask.SpeedProfile.MID -> tr("每 0.3 秒算一次，速度和负担适中")
        com.taocrypt.micmask.SpeedProfile.HIGH -> tr("每 0.2 秒算一次，声音来得快，手机要够快")
        null -> tr("现在用的是你自己的设置")
    }, fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
    ControlHead("档位", modifier = Modifier.padding(top = 8.dp))
    // Display order: Auto / Fastest 0.15s / Low latency 0.2s, then Advanced 0.25s / Standard 0.3s / Power saving 0.5s;
    // tier values 0 / 5 / 4 / 3 / 1 / 2 (added later ones got new numbers, old values unchanged)
    for (row in listOf(listOf(0 to tr("自动"), 5 to tr("极速 0.15s"), 4 to tr("低延迟 0.2s")), listOf(3 to tr("高级 0.25s"), 1 to tr("标准 0.3s"), 2 to tr("省电 0.5s"))))
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        row.forEach { (i, t) ->
            val on = st.aiTier == i
            Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp))
                .background(if (on) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer)
                .clickable { vm.setAiTune(tier = i); vm.commitAiTune() }, contentAlignment = Alignment.Center) {
                Text(t, fontSize = 12.sp, maxLines = 1,
                    color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
    Text(when (st.aiTier) { 5 -> tr("最低延迟：每 0.15 秒推一次，比标准快约 0.3 秒，算力约是标准的两倍。需要很快的手机；配合「音高算法：FCPE」更轻。跟不上会自动退回标准 0.3s")
        4 -> tr("每 0.2 秒推一次，比标准快约 0.2 秒，算力约多 50%。需要高端手机；配合「音高算法：FCPE」更轻。跟不上会自动退回标准 0.3s"); 3 -> tr("比标准再快约 0.1 秒：用标准档模型每 0.25 秒推一次，算力多约 20%。只建议高端旗舰；跟不上会自动退回标准 0.3s"); 1 -> tr("手机跟不上会断音，且不会自动降档"); 2 -> tr("延迟多约 0.2 秒，算力省约 40%，发热少"); else -> tr("按测速选能跑稳的最低延迟档，频繁断音时自动降到省电") },
        fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
    SwitchPreference(checked = st.showLatNum, onCheckedChange = { vm.setShowLatNum(it) }, title = tr("显示延迟数值"), help = "显示延迟数值",
        summary = tr("关掉后状态行只显示「流畅 / 偏慢」，长按看数字"))

    val cores = Runtime.getRuntime().availableProcessors()
    ControlHead("特征线程", "${st.aiFeatTh}", Modifier.padding(top = 14.dp))
    Slider(value = st.aiFeatTh.toFloat(), onValueChange = { vm.setAiTune(feat = it.roundToInt()) }, valueRange = 1f..8f, steps = 6,
        onValueChangeFinished = { vm.commitAiTune() })
    ControlHead("合成线程", "${st.aiSynTh}", Modifier.padding(top = 8.dp))
    Slider(value = st.aiSynTh.toFloat(), onValueChange = { vm.setAiTune(syn = it.roundToInt()) }, valueRange = 1f..8f, steps = 6,
        onValueChangeFinished = { vm.commitAiTune() })
    Text(tr("本机系统报告 {0} 个可用核心。保持默认 3 / 4 时会按本机核心自动调小，一般不用改。要手动改的话：特征和合成两段同时在跑，加起来别超过大核数；拿不准就点「性能测试」让它比较。改档位或线程会重新加载模型，变声中会停顿几秒", cores),
        fontSize = 12.sp, color = Summary)
    // The pin-to-big-cores / ADPF switches were moved to "Experimental -> Scheduling diagnostics" in alpha.31 (together with the scheduling mode and backlog handling; Snapdragon / Dimensity defaults differ)

    // ② Sound quality and voice: silence threshold and retrieval ratio are the most used; the retrieval entry cap only affects later imports, so it goes last
    AdvGroupTitle(tr("音质与音色"), tr("像不像原音色、吞字和底噪；多数可在变声中直接调"))
    ControlHead("静音门限", "${st.aiGate.roundToInt()} dB", Modifier.padding(top = 14.dp))
    Slider(value = st.aiGate, onValueChange = { vm.setAiTune(gate = it.roundToInt().toFloat()) }, valueRange = -75f..com.taocrypt.micmask.LiveRvc.GATE_MAX, steps = 34,
        onValueChangeFinished = { vm.commitAiTune() })
    Text(tr("低于它的声音不送进模型（省电、去底噪）。越高越容易把说话当成静音：字被吞就调低，环境吵、有杂音才调高。默认 -60"), fontSize = 12.sp, color = Summary)

    var idx by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiIndex()) }
    val hasIdx = remember(st.liveVoice, st.liveVoices) { vm.voiceHasIndex() }
    ControlHead("检索比例（index）", if (idx <= 0.01f) tr("关") else "%.2f".format(idx), Modifier.padding(top = 14.dp))
    Slider(value = idx, onValueChange = { idx = (it * 20).roundToInt() / 20f; vm.setAiIndex(idx) }, valueRange = 0f..1f, steps = 19,
        onValueChangeFinished = { vm.commitAiTune() })
    Text(if (hasIdx) tr("越高越像原音色、口音和原声漏出越少，但咬字可能变糊；默认 0.3") else tr("当前音色没有检索索引：导入模型时把 .index 和 .pth 一起选上即可"),
        fontSize = 12.sp, color = Summary)
    // Voiceless segment protection (RVC protect): when retrieval is on, voiceless sounds / consonants / breath frames use retrieval features less; 0.5 = off
    var prot by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiProtect()) }
    ControlHead("无声段保护", if (prot >= 0.5f) tr("关") else "%.2f".format(prot), Modifier.padding(top = 14.dp))
    Slider(value = prot, onValueChange = { prot = ((it * 100).roundToInt() / 100f).coerceIn(0f, 0.5f); vm.setAiProtect(prot) }, valueRange = 0f..0.5f, steps = 49,
        onValueChangeFinished = { vm.commitAiTune() })
    Text(tr("检索开着时，没有音高的字头、辅音和呼吸声少用检索特征，减少咬字发糊、气声被唱出音调。越小保护越强，0.5 为关闭；检索比例为 0 时不起作用。默认 0.33"),
        fontSize = 12.sp, color = Summary)
    var dnIn by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiDnIn()) }
    SwitchPreference(checked = dnIn, onCheckedChange = { dnIn = it; vm.setAiDnIn(it) }, title = tr("输入降噪"), help = "输入降噪",
        summary = tr("送进模型前先压掉持续的底噪（风扇、电流声），免得被模型「唱」出来。改用无障碍录音后系统降噪不生效时尤其有用。实验功能，默认关"))
    var dnOut by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiDnOut()) }
    SwitchPreference(checked = dnOut, onCheckedChange = { dnOut = it; vm.setAiDnOut(it) }, title = tr("输出降噪"), help = "输出降噪",
        summary = tr("对变声后的声音再降一次噪，去掉合成出来的嘶声。可能让声音略发闷。实验功能，默认关"))
    // How many retrieval vectors to keep when importing an .index: 10k (default, same as old versions) / 30k / all (automatically limited by this device's memory)
    var icap by remember(vm.aiResetGen.intValue) { mutableIntStateOf(vm.indexCap()) }
    ControlHead("检索条数上限（导入时）", modifier = Modifier.padding(top = 14.dp))
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(10000 to tr("1 万"), 30000 to tr("3 万"), Int.MAX_VALUE to tr("全部")).forEach { (v, t) ->
            val on = icap == v
            Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp))
                .background(if (on) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer)
                .clickable { icap = v; vm.setIndexCap(v) }, contentAlignment = Alignment.Center) {
                Text(t, fontSize = 13.sp, maxLines = 1,
                    color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
    val capMax = remember { vm.indexCapMaxV2() }
    Text(tr("越多越像原音色，占内存越多（v2 约每 1 万条 30 MB）；改后需重新导入 .index 才生效。默认 1 万") +
        (if (icap == Int.MAX_VALUE) tr("；「全部」按本机内存自动限制，本机最多约 {0} 条（v2）", capMax / 1000 * 1000) else ""),
        fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))

    // ③ Inference backend: vocoder / pitch algorithm; HuBERT NPU and the NPU component are still shown only on Snapdragon (npuArch != null)
    AdvGroupTitle(tr("推理后端"), tr("声码器、音高和 NPU 加速用什么算，一般保持「自动」"))
    var voc by remember(st.liveBench, vm.aiResetGen.intValue) { mutableIntStateOf(vm.aiVocoder()) }
    var hubNpu by remember(st.liveBench, vm.aiResetGen.intValue) { mutableStateOf(vm.aiHubNpu() && vm.procOn("npu")) }
    val neonOk = remember { vm.neonVocoderSupported() }
    val npuArch = remember { vm.npuArch() }
    var npuHave by remember { mutableStateOf(vm.npuInstalled()) }
    // Re-check when returning to the foreground: after cleaner apps delete the component directory it shows "Not downloaded" instead of failing only at load time
    val npuLife = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(npuLife) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME && npuArch != null) npuHave = vm.npuInstalled()
        }
        npuLife.lifecycle.addObserver(obs)
        onDispose { npuLife.lifecycle.removeObserver(obs) }
    }
    ControlHead("声码器", modifier = Modifier.padding(top = 12.dp))
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (listOf(0 to tr("自动"), 1 to "ORT", 2 to "NEON", 4 to "GPU") + if (npuArch != null) listOf(3 to "NPU") else emptyList()).forEach { (i, t) ->
            val on = voc == i
            Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp))
                .background(if (on) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer)
                .clickable { voc = i; vm.setAiVocoder(i); vm.commitAiTune() }, contentAlignment = Alignment.Center) {
                Text(t, fontSize = 13.sp, maxLines = 1,
                    color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
    Text(when (voc) {
        1 -> tr("ONNX Runtime 整图推理（原来的方式）")
        2 -> if (!neonOk) tr("本机 CPU 不支持 fp16 运算，会改用 ORT") else tr("合成器最后一段改用原生 fp16 计算，音质更接近原模型；首次使用要处理模型几秒")
        3 -> if (npuHave) tr("合成器最后一段交给骁龙 NPU；每个音色首次使用要编译约 10 秒，出错自动改用 CPU") else tr("还没下载 NPU 组件，先用 CPU")
        4 -> if (!vm.gpuUsable()) tr("这台手机的显卡不支持计算着色器，会改用 CPU") else tr("合成器最后一段交给手机显卡，CPU 留给语音识别；任何芯片都能试。每个音色首次使用会核对声音，对不上就自动改用 CPU")
        else -> tr("加载时各方式都测一次，选最快的。显卡（GPU）只在「性能测试」里一起比较")
    }, fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
    F0Algo(vm)
    if (npuArch != null) {
        SwitchPreference(checked = hubNpu, onCheckedChange = { hubNpu = it; vm.setAiHubNpu(it); vm.commitAiTune() }, title = tr("HuBERT 用 NPU"), help = "HuBERT 用 NPU",
            summary = if (!npuHave) tr("还没下载 NPU 组件，先用 CPU")
                else tr("内容特征提取（HuBERT）交给骁龙 NPU；首次使用要改写并编译模型，约 10–20 秒；不比 CPU 快或校验不通过会自动留在 CPU"))
        NpuPack(vm, npuArch, npuHave) { npuHave = it }
    }
    Controls(vm, st)

    // ④ Experimental: collapsed by default (the expanded state is kept via rememberSaveable, no new setting key)
    var expOpen by rememberSaveable { mutableStateOf(false) }
    val expCustom = remember(vm.aiResetGen.intValue, expOpen) {
        vm.aiRms() > 0.01f || kotlin.math.abs(vm.aiFormant()) >= 0.05f || vm.aiFormantAlgo() != 0 || vm.aiPhaseLock() || vm.aiFusedNeon() || vm.aiSchedCustom() ||
            (com.taocrypt.micmask.CpuPin.qualcomm && vm.aiFirstSpeechGuard())
    }
    AdvFoldTitle(tr("实验功能"), tr("效果和稳定性还在验证，一般不需要动；调度诊断几项骁龙和天玑的默认不同"), expOpen, expCustom) { expOpen = !expOpen }
    if (expOpen) {
        SchedDiag(vm)
        var rms by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiRms()) }
        ControlHead("响度跟随", if (rms <= 0.01f) tr("关") else "%.2f".format(rms), Modifier.padding(top = 14.dp))
        Slider(value = rms, onValueChange = { rms = (it * 20).roundToInt() / 20f; vm.setAiRms(rms) }, valueRange = 0f..1f, steps = 19,
            onValueChangeFinished = { vm.commitAiTune() })
        Text(tr("让变声后的音量起伏跟着原声走，轻声说话也轻；越高越贴原声。默认关"), fontSize = 12.sp, color = Summary)
        var fmt by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiFormant()) }
        // Sliders round to 0.1
        fun setFmt(v: Float) { fmt = ((v * 10).roundToInt() / 10f).coerceIn(-6f, 6f); vm.setAiFormant(fmt) }
        ControlHead("共振峰", if (kotlin.math.abs(fmt) < 0.05f) tr("关") else "%+.1f".format(fmt), Modifier.padding(top = 14.dp))
        Slider(value = fmt, onValueChange = { setFmt(it) }, valueRange = -6f..6f,
            onValueChangeFinished = { vm.commitAiTune() })
        Text(tr("音高不变，只改声音的厚薄：往右更细更亮，往左更厚更沉。实验功能，默认 0"), fontSize = 12.sp, color = Summary)
        var fAlgo by remember(vm.aiResetGen.intValue) { mutableIntStateOf(vm.aiFormantAlgo()) }
        ControlHead("共振峰算法", modifier = Modifier.padding(top = 10.dp))
        SchedChips(listOf(0 to tr("PSOLA"), 1 to tr("包络（实验）")), fAlgo) { fAlgo = it; vm.setAiFormantAlgo(it) }
        Text(if (fAlgo == 1) tr("实验：只挪共振峰不动音高，含清辅音，更耗 CPU，约多 30 ms 延迟") else tr("默认算法：只处理有声的部分，几乎不耗 CPU、不加延迟"),
            fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
        var pl by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiPhaseLock()) }
        SwitchPreference(checked = pl, onCheckedChange = { pl = it; vm.setAiPhaseLock(it) }, title = tr("相位锁定"), help = "相位锁定",
            summary = tr("让每段合成的声音首尾相位接上，减轻块与块之间的轻微「嗒嗒」声。实验功能，切换会重新加载模型"))
        // First-sentence buffer protection (PR #9, experimental, off by default; since the 2.1.4-alpha.5 draft it is placed before the NEON merged compute): shown only on Snapdragon, and the shell is not enabled on non-Snapdragon either
        if (com.taocrypt.micmask.CpuPin.qualcomm) {
            var fsg by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiFirstSpeechGuard()) }
            SwitchPreference(checked = fsg, onCheckedChange = { fsg = it; vm.setAiFirstSpeechGuard(it) }, title = tr("首句缓冲保护（实验）"), help = "首句缓冲保护（实验）",
                summary = tr("静音后开口的第一句被吞时可以试试：静音时多留一点输出缓冲给第一句。会让开口延迟略增加，最多约一个块长。默认关，即时生效"))
        }
        val neonSelected = com.taocrypt.micmask.rvcCanUseNeon(voc)
        var fused by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiFusedNeon()) }
        val status = when {
            !neonOk -> tr("这台手机用不了，开着也会照原来的方式算")
            !neonSelected -> tr("现在的声码器用不到它，想试先把声码器切到「自动」或「NEON」")
            else -> tr("声码器用 NEON 时生效；每次会先核对声音，对不上就自动退回原来的算法")
        }
        SwitchPreference(checked = fused, enabled = true,
            onCheckedChange = {
                fused = it
                vm.setAiFusedNeon(it)
                if (neonOk && neonSelected) vm.commitAiTune()
            },
            title = tr("NEON 合并计算（实验）"), help = "NEON 合并计算（实验）",
            summary = tr("实验功能，默认关，一般不需要打开。把合成声音的几步计算合成一步，可能少卡一点、延迟低一点。") + " " + status)
        // alpha.31: the benchmark config is used only when the PR #3 scheduling is in effect (the 27 scheduling does not read it), so it is not shown under the 27 scheduling path
        if (!com.taocrypt.micmask.CpuPin.mediaTek && vm.aiSchedPr3()) {
            ControlHead("实验：CPU／NEON 联合测速（默认不需要）", modifier = Modifier.padding(top = 12.dp))
            Text(tr("用一段内置人声把线程数、核心分配和声码器的几种组合都试一遍，挑最不卡的一组。只在你点按钮时运行，结果只对当前音色和当前设置有效；需要先停止变声。用了反而更卡，就点「清除当前测速配置」回到原来的自动方式"),
                fontSize = 12.sp, color = Summary)
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(tr("CPU／NEON 实验测速"), onClick = { vm.calibrateVoice(false) }, enabled = !st.liveBenching && !st.benchTuning && !st.liveOn,
                    modifier = Modifier.weight(1f))
                TextButton(tr("清除当前测速配置"), onClick = { vm.calibrateVoice(true) }, enabled = !st.liveBenching && !st.benchTuning && !st.liveOn,
                    modifier = Modifier.weight(1f))
            }
        }
    }

    // Master switch for per-voice configuration (2.1.4-alpha.5 draft, off by default): placed above "Reset to defaults"; the scope of reset follows it
    SwitchPreference(checked = st.voiceCfgOn, onCheckedChange = { vm.setVoiceCfgEnabled(it) }, enabled = st.voicePending.isEmpty(),
        title = tr("音色独立配置"), help = "音色独立配置",
        summary = if (st.voiceCfgOn) tr("每个音色单独记住音高、增益、共振峰、检索等，切换音色时自动换上。关闭后所有音色共用此刻这套设置，已存的配置保留")
            else tr("关闭：所有音色共用同一套音高、增益、共振峰、检索等设置。打开后每个音色单独记住，切换时自动换上"))
    var resetAsk by remember { mutableStateOf(false) }
    Text(tr("恢复默认"), Modifier.padding(top = 12.dp).clip(RoundedCornerShape(8.dp)).clickable { resetAsk = true }.padding(vertical = 4.dp),
        fontSize = 14.sp, color = MiuixTheme.colorScheme.primary)
    if (resetAsk) ResetAiDialog(vm, st) { resetAsk = false }
}

/** "Reset to defaults" confirm dialog on the Advanced page: global items are restored as before; the current voice's voice parameters go back to factory values (pitch and gain untouched), other voices untouched; can also tick to clear every voice's separate configuration */
@Composable
private fun ResetAiDialog(vm: MainViewModel, st: UiState, onDismiss: () -> Unit) {
    var clearAll by remember { mutableStateOf(false) }
    WindowDialog(show = true, title = tr("恢复默认"),
        summary = if (st.voiceCfgOn) tr("高级参数恢复默认；当前音色「{0}」的共振峰、检索、保护、响度、相位锁定、音高算法回到默认值，音高和增益不变。其他音色的单独配置不受影响。", vm.voiceLabel(st.liveVoice))
            else tr("高级参数恢复默认；共振峰、检索、保护、响度、相位锁定、音高算法回到默认值（所有音色共用），音高和增益不变。"),
        onDismissRequest = onDismiss) {
        Column {
            // Master switch off: per-voice configuration is untouched, and no "Clear all" is offered
            if (st.voiceCfgOn) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { clearAll = !clearAll }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(state = ToggleableState(clearAll), onClick = { clearAll = !clearAll })
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(tr("同时清除所有音色的单独配置"), fontSize = 14.sp)
                    Text(tr("当前音色以默认值重新建立配置，其他音色的「已配置」标记会消失；之后切换到它们时沿用上一个音色的设置"), fontSize = 11.sp, color = Summary)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(tr("取消"), onClick = onDismiss, modifier = Modifier.weight(1f))
                TextButton(tr("恢复默认"), onClick = { vm.resetAiTune(clearAll && st.voiceCfgOn); onDismiss() }, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
}

/**
 * alpha.31 Scheduling diagnostics (under Experimental): scheduling mode, input backlog handling, pin to big cores, ADPF, NPU overload fall back to NEON.
 * Defaults follow the "scheduling mode actually in effect": Auto = Dimensity uses the PR #3 scheduling, other models (Snapdragon, etc.) use the 27 scheduling
 */
@Composable
private fun SchedDiag(vm: MainViewModel) {
    var gen by remember { mutableIntStateOf(0) }
    val g = gen + vm.aiResetGen.intValue
    val mode = remember(g) { vm.aiSchedMode() }
    val pr3 = remember(g) { vm.aiSchedPr3() }
    val backlog = remember(g) { vm.aiBacklog() }
    val mtk = com.taocrypt.micmask.CpuPin.mediaTek
    Text(tr("调度诊断"), Modifier.padding(top = 12.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    Text(tr("排查卡顿、延迟、咬字变差用。本机默认：{0}。改调度方式会重新加载模型", if (mtk) tr("天玑，走 PR #3 调度（积压 3 块、静音优先）") else tr("非天玑，走 27 版调度（积压不处理）")),
        fontSize = 12.sp, color = Summary)
    ControlHead("调度方式", modifier = Modifier.padding(top = 10.dp))
    SchedChips(listOf(0 to tr("自动"), 1 to tr("27 版调度"), 2 to tr("PR #3 调度")), mode) { vm.setAiSchedMode(it); gen++ }
    Text(tr("当前生效：{0}。27 版调度 = 和 2.1.1-alpha.27 一样：绑大核、处理跟不上时丢块补静音、不用测速配置；PR #3 调度 = 天玑优化：交给系统调度、用联合测速配置、积压与起播缓冲处理",
        if (pr3) tr("PR #3 调度") else tr("27 版调度")), fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
    ControlHead("输入积压处理", modifier = Modifier.padding(top = 10.dp))
    SchedChips(listOf(0 to tr("关"), 1 to tr("1.5 块"), 2 to tr("3 块")), backlog) { vm.setAiBacklog(it); gen++ }
    Text(tr("处理跟不上、录音越积越多时怎么办。积压超过 1.5 块就先压缩句间停顿（只删静音），超过上限才丢最旧的说话段。关 = 不处理（27 版行为），延迟可能越来越大。本路径默认：{0}",
        if (com.taocrypt.micmask.RvcSched.defaultBacklog(pr3) == com.taocrypt.micmask.RvcBacklog.OFF) tr("关") else tr("3 块")),
        fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
    var pin by remember(g) { mutableStateOf(vm.aiPin()) }
    SwitchPreference(checked = pin, onCheckedChange = { pin = it; vm.setAiPin(it); gen++ }, title = tr("推理绑大核（允许测速比较核心分配）"), help = "推理绑大核（允许测速比较核心分配）",
        summary = tr("27 版调度：开着就把推理固定在大核上（和 2.1.1-alpha.27 一样），关掉交给系统安排。PR #3 调度平时交给系统安排；测速时开着才允许比较几种核心分配。默认开；改后原有测速结果不再适用"))
    var adpf by remember(g) { mutableStateOf(vm.aiAdpfTight()) }
    SwitchPreference(checked = adpf, onCheckedChange = { adpf = it; vm.setAiAdpfTight(it); gen++ }, title = tr("性能提示收紧目标（ADPF）"), help = "性能提示收紧目标（ADPF）",
        summary = tr("开：告诉系统每块推理要在块长的 60% 内做完，系统更少主动降频，但更热；关：目标为整块（27 版行为）。本路径默认：{0}。即时生效", if (com.taocrypt.micmask.RvcSched.defaultAdpfTight(pr3)) tr("开") else tr("关")))
    var grey by remember(g) { mutableStateOf(vm.aiNpuGrey()) }
    SwitchPreference(checked = grey, onCheckedChange = { grey = it; vm.setAiNpuGrey(it); gen++ }, title = tr("NPU 校验不够时退 NEON"), help = "NPU 校验不够时退 NEON",
        summary = tr("NPU 声码器校验差一点（15–20 dB）没通过时，先试 NEON fp16（跟得上才用），否则用 ORT。关 = 27 版行为（直接按测速选）。只对骁龙 NPU 有用。本路径默认：{0}。下次加载模型生效", if (com.taocrypt.micmask.RvcSched.defaultNpuGrey(pr3)) tr("开") else tr("关")))
}

/** A row of option blocks in Scheduling diagnostics */
@Composable
internal fun SchedChips(items: List<Pair<Int, String>>, sel: Int, onPick: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { (i, t) ->
            val on = sel == i
            Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp))
                .background(if (on) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer)
                .clickable { onPick(i) }, contentAlignment = Alignment.Center) {
                Text(t, fontSize = 12.sp, maxLines = 1,
                    color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

/** Advanced page group subtitle + a one-line description */
@Composable
private fun AdvGroupTitle(title: String, desc: String) {
    Box(Modifier.padding(top = 20.dp).fillMaxWidth().height(1.dp).background(MiuixTheme.colorScheme.dividerLine))
    Text(title, Modifier.padding(top = 12.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MiuixTheme.colorScheme.primary)
    Text(desc, Modifier.padding(top = 2.dp), fontSize = 12.sp, color = Summary)
}

/** Collapsible group title on the Advanced page (Experimental): when collapsed, shows "Customized" if there are changes */
@Composable
private fun AdvFoldTitle(title: String, desc: String, open: Boolean, custom: Boolean, toggle: () -> Unit) {
    Box(Modifier.padding(top = 20.dp).fillMaxWidth().height(1.dp).background(MiuixTheme.colorScheme.dividerLine))
    Row(Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(8.dp)).clickable { toggle() }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MiuixTheme.colorScheme.primary)
        if (!open && custom) Text(tr("已自定义  "), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
        Text(if (open) tr("收起 ▴") else tr("展开 ▾"), fontSize = 13.sp, color = Summary)
    }
    Text(desc, fontSize = 12.sp, color = Summary)
}

/** Pitch algorithm (2.1.1-alpha.27): RMVPE (default) / FCPE (faster, smaller model the user imports, the voice may differ slightly) */
@Composable
private fun F0Algo(vm: MainViewModel) {
    var fcpe by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiF0Fcpe()) }
    var have by remember { mutableStateOf(vm.fcpeReady()) }
    var ask by remember { mutableStateOf(false) }
    ControlHead("音高算法", modifier = Modifier.padding(top = 12.dp))
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(false to "RMVPE", true to "FCPE").forEach { (v, t) ->
            val on = fcpe == v
            Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp))
                .background(if (on) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer)
                .clickable {
                    if (v && !vm.fcpeReady()) { ask = true; return@clickable }   // not imported yet: explain how
                    fcpe = v; vm.setAiF0(v)
                }, contentAlignment = Alignment.Center) {
                Text(t, fontSize = 13.sp, maxLines = 1,
                    color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
    Text(when {
        fcpe -> tr("FCPE：提取音高更快（约为 RMVPE 的 1/4）、模型小，冷启动更快；和 RMVPE 有少量音高差别，个别音色可能听起来略不同，不满意就切回 RMVPE。变声中切换即时生效")
        else -> tr("RMVPE：默认，最稳，与大多数 RVC 音色训练时用的一致")
    }, fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
    if (have) Text(tr("删除 FCPE 模型"), Modifier.padding(top = 4.dp).clip(RoundedCornerShape(6.dp)).clickable {
        vm.fcpeDelete(); have = false; fcpe = false
    }.padding(vertical = 4.dp), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
    if (ask) {
        top.yukonga.miuix.kmp.window.WindowDialog(show = true, title = tr("还缺 FCPE 模型"), onDismissRequest = { ask = false }) {
            Text(tr("离线版本不能下载。把 fcpe_q8.onnx 拷到手机，在 AI 变声页点「导入模型」导入，再回来选 FCPE。"), fontSize = 14.sp)
            top.yukonga.miuix.kmp.basic.TextButton(tr("知道了"), onClick = { ask = false }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
        }
    }
}

/** Snapdragon NPU component: the user imports Qualcomm's QNN runtime AAR (not hosted by this project) */
@Composable
private fun NpuPack(vm: MainViewModel, arch: String, have: Boolean, setHave: (Boolean) -> Unit) {
    var ask by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            ControlHead("NPU 组件")
            Text(if (have) tr("已安装（高通 QNN {0}，{1}）", QnnPack.VERSION, arch) else tr("未安装"), fontSize = 12.sp, color = Summary)
        }
        Text(if (have) tr("删除") else tr("导入"), Modifier.clip(RoundedCornerShape(8.dp)).clickable {
            if (have) { vm.npuDelete(); setHave(false) } else ask = true
        }.padding(horizontal = 10.dp, vertical = 6.dp), fontSize = 14.sp, color = MiuixTheme.colorScheme.primary)
    }
    if (ask) {
        top.yukonga.miuix.kmp.window.WindowDialog(show = true, title = tr("导入 NPU 组件"), onDismissRequest = { ask = false }) {
            Text(tr("离线版本不能下载。NPU 加速需要高通 QNN 运行库：在电脑上从 Maven Central 下载 {0}（com.qualcomm.qti:qnn-runtime:{1}），拷到手机，在 AI 变声页点「导入模型」选中它。App 会解压本机需要的文件并逐个校验。", QnnPack.AAR_NAME, QnnPack.VERSION),
                fontSize = 14.sp)
            Text(tr("使用即表示你同意高通的许可条款（禁止逆向等）。"), fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
            top.yukonga.miuix.kmp.basic.TextButton(tr("知道了"), onClick = { ask = false }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
        }
    }
}

// ------------------------------------------------------------------ AI Voice

private fun LazyListScope.aiPage(vm: MainViewModel, st: UiState, open: (String) -> Unit) {
    item { AiHeader(vm, st) }
    item {
        Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 6.dp)) {
            Column(Modifier.padding(16.dp)) {
                var semisInput by remember { mutableStateOf(false) }
                ControlHead("音高偏移", tr("{0} 半音", fmtSigned(st.aiSemis)), bold = true, onReset = if (st.aiSemis != 0f) ({ vm.setAiSemis(0f) }) else null) { semisInput = true }
                // Round 6: ±24 semitones, 0.1 precision; tap the value to type it directly
                Slider(value = st.aiSemis.coerceIn(-24f, 24f), onValueChange = { vm.setAiSemis(snapTo(it, 0.1f)) }, valueRange = -24f..24f)
                if (kotlin.math.abs(st.aiSemis) > 12f) Text(tr("超过 ±12 半音：音高超出模型常见范围，可能失真、发虚"), fontSize = 12.sp, color = MiuixTheme.colorScheme.error)
                if (semisInput) NumberInputDialog(tr("音高偏移"), tr("半音"), st.aiSemis, -24f, 24f, 0.1f, { semisInput = false }) { vm.setAiSemis(it) }
                // One-tap presets: choose by "your voice -> voice", then fine-tune with the sliders
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(tr("男声→女声") to 12f, tr("同性别") to 0f, tr("女声→男声") to -12f).forEach { (t, v) ->
                        val on = st.aiSemis == v
                        Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp))
                            .background(if (on) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer)
                            .clickable { vm.setAiSemis(v) }, contentAlignment = Alignment.Center) {
                            Text(t, fontSize = 13.sp, maxLines = 1,
                                color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
                        }
                    }
                }
                val n = st.aiSemis.roundToInt()
                if (kotlin.math.abs(st.aiSemis) <= 12f) Text(when {
                    n >= 10 -> tr("适合男声用女声音色。声音偏低沉可 +12，偏尖可回到 +10")
                    n >= 4 -> tr("介于两者之间，适合声线偏中性或想要少年/低沉女声的效果")
                    n > -4 -> tr("音高基本不变，适合与音色同性别。听起来偏闷或偏尖时 ±1~3 微调")
                    n > -10 -> tr("略降调，适合偏高的男声或想要低沉一些的效果")
                    else -> tr("适合女声用男声音色")
                }, fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 8.dp))
                Spacer(Modifier.height(18.dp))
                GainBody(vm, 0, st.aiGain)
                Spacer(Modifier.height(18.dp))
                AiPostFxBody(vm, st)
                AiAdvanced(vm, st)
            }
        }
    }
    item(key = "ai_privacy") { AiPrivacyCard(vm, st) }
    item { HelpTitle("本地音色") }
    if (st.liveVoices.isEmpty()) item {
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            Text(tr("还没有音色。点下面的「导入模型」导入模型 zip。"), Modifier.padding(16.dp), color = Summary)
        }
    }
    if (st.liveVoices.isNotEmpty()) item(key = "base-miss") {
        val miss = remember(st.liveVoices, st.importing, st.modelItems) { vm.baseMissing() }
        if (miss) Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp)) {
            Text(tr("还缺基础模型（HuBERT / RMVPE），音色暂时用不了：在 AI 变声页点「导入模型」导入 hubert 和 rmvpe 的 .onnx（或包含它们的模型 zip）。"),
                Modifier.padding(16.dp), fontSize = 13.sp, color = MiuixTheme.colorScheme.error)
        }
    }
    if (st.liveVoices.isNotEmpty()) item(key = "voices") {
        // Fold when there are too many voices: above 8 show only the first 6 (the selected voice is always shown) + "Show all"; see VoiceFold for the threshold
        var expanded by rememberSaveable { mutableStateOf(false) }
        val all = st.liveVoices
        val shown = com.taocrypt.micmask.VoiceFold.visible(all, st.liveVoice, expanded)
        ReorderList(shown, key = { it }, onMove = { a, b ->
            val (f, t) = com.taocrypt.micmask.VoiceFold.fullMove(all, shown, a, b)
            vm.moveVoice(f, t)
        }) { v, handle, _ -> VoiceItem(vm, st, v, handle) }
        if (com.taocrypt.micmask.VoiceFold.folds(all.size)) {
            Text(if (expanded) tr("收起") else tr("展开全部（共 {0} 个，已隐藏 {1} 个）", all.size, all.size - shown.size),
                fontSize = 14.sp, color = MiuixTheme.colorScheme.primary, fontWeight = FontWeight.Medium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp).clip(RoundedCornerShape(12.dp))
                    .clickable { expanded = !expanded }.padding(vertical = 10.dp))
        }
    }
    item { ImportRow(vm, st) }
    item {
        Text(tr("离线版本没有在线模型仓库：在电脑上准备好音色文件（.zip / .pth / .onnx / .index 等），拷到手机后点上面的「导入模型」添加。"),
            Modifier.padding(horizontal = 28.dp, vertical = 8.dp), fontSize = 13.sp, color = Summary)
    }
    item { SmallTitle(tr("更多")) }
    item {
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            ArrowPreference(title = tr("文件变声"), help = "文件变声", summary = tr("导入或录制音频整段转换，基于 RVC 合成"), onClick = { open("file") })
            ArrowPreference(title = tr("文字转语音"), help = "文字转语音", summary = tr("输入文字合成语音，基于 GPT-SoVITS 合成"), onClick = { open("tts") })
        }
    }
}


@Composable
private fun AiHeader(vm: MainViewModel, st: UiState) {
    HeroCard(vm, st, 0)
}

/** AI anonymity profile: average pitch (null = keep the current target) and melody range to speak with */
private class AiAnon(val name: String, val tgt: Float?, val spread: Float)

/** AI mode voiceprint protection: the model already replaces the timbre; this replaces the pitch level and melody, which still identify you */
@Composable
private fun AiPrivacyCard(vm: MainViewModel, st: UiState) {
    HelpTitle("AI 匿名方案")
    val on = st.aiF0Map >= 1f
    val profiles = listOf(AiAnon(tr("男声音色"), 120f, 2.5f), AiAnon(tr("中性音色"), 165f, 2.5f), AiAnon(tr("女声音色"), 210f, 3f), AiAnon(tr("平直语调"), null, 0.8f))
    TileGroup(listOf(Tile(tr("关"), st.aiF0Map <= 0f) { vm.setAiHabits(map = 0f) }) + profiles.map { p ->
        Tile(p.name, on && (p.tgt ?: st.aiF0Tgt) == st.aiF0Tgt && st.aiF0Spread == p.spread,
            sub = if (p.tgt != null) "${p.tgt.roundToInt()} Hz" else "±%.1f st".format(p.spread)) { vm.aiAnonPreset(p.tgt ?: st.aiF0Tgt, p.spread) }
    }, st.gridLayout)
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(top = 4.dp, bottom = 6.dp)) {
        Column(Modifier.padding(16.dp)) {
            AnonMeterInfo(vm, st)
            Spacer(Modifier.height(10.dp))
            ControlHead("替换音高习惯（平均音高与起伏）", if (st.aiF0Map <= 0f) tr("关") else "${(st.aiF0Map * 100).roundToInt()}%")
            Slider(value = st.aiF0Map, onValueChange = { vm.setAiHabits(map = snapTo(it, 0.05f)) }, valueRange = 0f..1f)
            if (st.aiF0Map > 0f) {
                ControlHead("目标平均音高", "${st.aiF0Tgt.roundToInt()} Hz", Modifier.padding(top = 10.dp))
                Slider(value = st.aiF0Tgt, onValueChange = { vm.setAiHabits(tgt = snapTo(it, 5f)) }, valueRange = 70f..400f)
                ControlHead("目标音高起伏", "%.1f st".format(st.aiF0Spread), Modifier.padding(top = 10.dp))
                Slider(value = st.aiF0Spread, onValueChange = { vm.setAiHabits(spread = snapTo(it, 0.1f)) }, valueRange = 0.5f..6f)
                Text(if (st.voiceCfgOn) tr("目标平均音高按音色分别记住（音色独立配置已开）") else tr("打开「实验功能」里的「音色独立配置」后，每个音色会记住自己的目标平均音高"),
                    fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 4.dp))
            }
            Text(tr("AI 音色换掉了音色，但你平时说话的音高和抑扬顿挫还在，也能认出是你。打开后换成上面的目标值；开到 100% 时「音高偏移」不再起作用。男声音色约 120 Hz，女声约 210 Hz"),
                fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

/** Anonymity meter readout: live (basic or AI mode) or the last record-then-play conversion */
@Composable
private fun AnonMeterInfo(vm: MainViewModel, st: UiState) {
    val ready = remember(st.modelItems) { vm.vpModelReady() }
    val live = st.liveOn
    val txt = when {
        !ready -> tr("导入声纹模型 {0} 后，这里会显示变声后还能不能认出是你", com.taocrypt.micmask.SpeakerEmbedder.MODEL)
        live && st.anonLive != null -> tr("实时检测：相似度 {0} · {1}", "%.2f".format(st.anonLive), com.taocrypt.micmask.AnonMeter.verdict(st.anonLive))
        live -> if (st.liveAi) tr("实时检测中：说几句话（约 15 秒）后显示") else tr("实时检测中：说几句话（约 8 秒）后显示")
        st.clipAnon != null -> tr("上次录音变声：相似度 {0} · {1}", "%.2f".format(st.clipAnon), com.taocrypt.micmask.AnonMeter.verdict(st.clipAnon))
        else -> tr("开始实时变声（普通或 AI）并说几句话，或用「先录音再播放」，这里会显示变声后还能不能认出是你")
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        HelpIcon("匿名检测", Modifier.offset(x = (-8).dp))
        // A result stands out; "import the model" is only a hint
        Text(txt, Modifier.weight(1f), fontSize = if (ready) 14.sp else 12.sp, fontWeight = if (ready) FontWeight.SemiBold else null, color = if (ready) MiuixTheme.colorScheme.onSurface else Summary)
    }
    if (ready) Text(tr("用本机声纹模型比较变声前后（同一段话）：0.35 以上 = 仍能认出，0.2 以下 = 认不出。只是一个识别模型的判断，别的系统结果可能不同。"),
        fontSize = 12.sp, color = Summary)
}

/** Find my best mask: tries variations of the basic voice on the last record-then-play take and saves the best as a profile */
@Composable
private fun MaskFindRow(vm: MainViewModel, st: UiState) {
    val p = st.maskFind
    val ready = remember(st.modelItems, st.clipFile, st.recording) { vm.maskFindReady() }
    if (!ready && p == null) return
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        HelpIcon("找到我的最佳面具", Modifier.offset(x = (-8).dp))
        if (p == null) TextButton(tr("找到我的最佳面具"), onClick = { vm.findBestMask() }, modifier = Modifier.weight(1f), enabled = !st.clipBusy && !st.recording)
        else {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(tr("正在试第 {0}/{1} 种面具…", ((p * com.taocrypt.micmask.inject.MaskFinder.TRIES).toInt() + 1).coerceAtMost(com.taocrypt.micmask.inject.MaskFinder.TRIES),
                    com.taocrypt.micmask.inject.MaskFinder.TRIES), fontSize = 13.sp)
                LinearProgressIndicator(progress = p, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
            TextButton(tr("取消"), onClick = { vm.cancelMaskFind() })
        }
    }
}

@Composable
private fun ImportRow(vm: MainViewModel, st: UiState) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.importModelFiles(uris)
    }
    var blendUris by remember { mutableStateOf<List<android.net.Uri>?>(null) }
    val blendPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.size == 2) blendUris = uris else if (uris.isNotEmpty()) vm.toast(tr("请正好选两个 .pth 文件"))
    }
    blendUris?.let { u ->
        var t by remember(u) { mutableStateOf(0.5f) }
        var name by remember(u) { mutableStateOf("mix") }
        WindowDialog(show = true, title = tr("混合两个音色"), onDismissRequest = { blendUris = null }) {
            Column {
                Text(tr("把两个 .pth 音色按比例融合成一个新声音（不存在的人）。两个文件要是同一种结构（同版本、同采样率）。"), fontSize = 13.sp, color = Summary)
                Spacer(Modifier.height(10.dp))
                ControlHead("混合比例", title = tr("第二个音色占 {0}%", (t * 100).toInt()), bold = true)
                Slider(value = t, onValueChange = { t = snapTo(it, 0.05f) }, valueRange = 0f..1f)
                Spacer(Modifier.height(8.dp))
                TextField(value = name, onValueChange = { name = it.take(24) }, label = tr("名称"), singleLine = true)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("取消"), onClick = { blendUris = null }, modifier = Modifier.weight(1f))
                    TextButton(tr("混合"), onClick = { vm.blendPth(u[0], u[1], t, name); blendUris = null }, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(PagePad).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(tr("导入模型"), onClick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f))
        TextButton(if (st.liveBenching) tr("测试中…") else if (st.benchTuning) tr("试线程中…") else tr("性能测试"), onClick = { vm.runLiveBench() },
            enabled = !st.liveBenching && !st.benchTuning && !st.liveOn, modifier = Modifier.weight(1f))
    }
    Row(Modifier.fillMaxWidth().padding(PagePad), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(tr("混合两个音色（.pth）"), onClick = { blendPicker.launch(arrayOf("*/*")) }, enabled = !st.importing, modifier = Modifier.weight(1f))
    }
    // Non-MediaTek models: experimental benchmark and clearing the config live under "Advanced -> Experimental" (sidefx fix); only Dimensity models (performance test = joint benchmark) get a clear button here
    if (com.taocrypt.micmask.CpuPin.mediaTek && vm.aiSchedPr3()) Row(Modifier.fillMaxWidth().padding(PagePad), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(tr("清除当前测速配置"), onClick = { vm.calibrateVoice(true) }, enabled = !st.liveBenching && !st.benchTuning && !st.liveOn,
            modifier = Modifier.weight(1f))
    }

}

/** round10: action icons of the local model list (uniform style: Material Outlined, 20dp icon, 44dp tappable area, contentDescription kept) */
@Composable
private fun VoiceActionIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, tint: Color = MiuixTheme.colorScheme.onSurfaceVariantSummary, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(44.dp), minHeight = 44.dp, minWidth = 44.dp) {
        Icon(icon, contentDescription = desc, modifier = Modifier.size(20.dp), tint = tint)
    }
}

@Composable
private fun VoiceItem(vm: MainViewModel, st: UiState, v: String, handle: Modifier = Modifier) {
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    val sel = v == st.liveVoice
    val primary = MiuixTheme.colorScheme.primary
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp), onClick = { vm.setLiveVoice(v) },
        insideMargin = PaddingValues(0.dp)) {
        Row(Modifier.padding(start = 2.dp, end = 4.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val label = vm.voiceLabel(v)
            val pinned = v in st.voicePins
            // Drag handle: after a long-press vibration, drag up and down to reorder
            Text("⋮⋮", handle.padding(horizontal = 8.dp, vertical = 10.dp), fontSize = 16.sp, color = Summary)
            Box(Modifier.size(42.dp).clip(CircleShape).background(if (sel) primary else primary.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                Text(label.take(1), fontWeight = FontWeight.Bold, color = if (sel) MiuixTheme.colorScheme.onPrimary else primary)
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                // The name takes the whole row width and up to 3 lines (the pin on the right + three icons already take most of the width, so a long name would be ellipsized on a single line);
                // "Configured" is no longer placed next to the name (the small tag in alpha.4 squeezed the name into an ellipsis) and merged into the sub-info line below
                Text(label, fontWeight = FontWeight.SemiBold, color = if (sel) primary else MiuixTheme.colorScheme.onSurface,
                    maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                val compat = remember(v, st.liveVoices) { vm.isCompatVoice(v) }
                val loading = v == st.voicePending
                if (loading) {
                    Text(tr("正在切换 · {0}", st.voiceStage.ifEmpty { tr("准备中…") }), fontSize = 12.sp, color = primary)
                    Spacer(Modifier.height(6.dp))
                    top.yukonga.miuix.kmp.basic.LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(end = 8.dp))
                } else
                Text("${if (compat) tr("兼容模式 · ") else ""}${if (pinned) tr("已置顶 · ") else ""}${if (sel) tr("使用中 · ") else ""}${if (v in st.voiceCfgs) tr("已配置 · ") else ""}%.1f MB".format(vm.voiceSizeMb(v)), fontSize = 12.sp, color = Summary)
            }
            Text(if (pinned) tr("取消置顶") else tr("置顶"), Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.togglePinVoice(v) }
                .padding(horizontal = 6.dp, vertical = 6.dp), fontSize = 13.sp, color = primary)
            // round10: edit / share / delete uniformly use Material Icons Outlined, icon 20dp, tappable area 44dp, vertically centered on the same row, evenly spaced and right-aligned; delete uses the error color
            VoiceActionIcon(Icons.Outlined.Edit, tr("编辑")) { renaming = true }
            VoiceActionIcon(Icons.Outlined.Share, tr("分享")) { exporting = true }
            VoiceActionIcon(Icons.Outlined.Delete, tr("删除"), tint = MiuixTheme.colorScheme.error) { deleting = true }
        }
    }
    if (exporting) VoiceExportDialog(vm, v) { exporting = false }
    if (renaming) {
        var text by remember(v) { mutableStateOf(vm.voiceLabel(v)) }
        WindowDialog(show = true, title = tr("编辑音色名称"), onDismissRequest = { renaming = false }) {
            Column {
                TextField(value = text, onValueChange = { text = it }, label = tr("显示名称"), singleLine = true)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("取消"), onClick = { renaming = false }, modifier = Modifier.weight(1f))
                    TextButton(tr("保存"), onClick = { vm.renameVoice(v, text); renaming = false }, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
    if (deleting) {
        WindowDialog(show = true, title = tr("删除音色"), summary = tr("删除「{0}」的全部模型文件？", vm.voiceLabel(v)), onDismissRequest = { deleting = false }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(tr("取消"), onClick = { deleting = false }, modifier = Modifier.weight(1f))
                TextButton(tr("删除"), onClick = { vm.deleteVoice(v); deleting = false }, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
}

/**
 * Export a voice (phone15): save as a zip that "Import model" can import directly (saved via SAF or shared via the system).
 * A copyright notice is shown before export; the base models (HuBERT / RMVPE) can optionally be included. The QNN library and local caches are not packed (see MainViewModel.voiceExportFiles).
 */
@Composable
private fun VoiceExportDialog(vm: MainViewModel, v: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var withBase by remember { mutableStateOf(false) }
    // Per-voice configuration: not attached by default (since the 2.1.4-alpha.5 draft it is not ticked by default even when the master switch is on); attached only if the user turns it on manually; grayed out when the voice has no separate configuration
    // Master switch off: configuration is not attached, and this item is not shown
    val cfgOn = remember { vm.vcfgEnabled() }
    val hasCfg = remember(v) { cfgOn && vm.vcfgHas(v) }
    var withCfg by remember { mutableStateOf(false) }
    val mb = remember(withBase) { vm.voiceExportBytes(v, withBase) / 1048576f }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        // Closing the dialog before launch would unregister this launcher together with the dialog, so the result is never received after choosing a location: the SAF empty file is already created but the export never started (0 B zip)
        if (uri != null) vm.exportVoiceTo(v, uri, withBase, withCfg && hasCfg)
        onDismiss()
    }
    WindowDialog(show = true, title = tr("导出音色"),
        summary = tr("请勿传播未经授权的角色/真人音色。导出的 zip 可在另一台手机「导入模型」直接导入（含显示名与检索索引），本机测速与 NPU 缓存不会打包。"),
        onDismissRequest = onDismiss) {
        Column {
            Text(tr("「{0}」约 {1} MB", vm.voiceLabel(v), "%.1f".format(mb)), fontSize = 14.sp)
            SwitchPreference(checked = withBase, onCheckedChange = { withBase = it }, title = tr("同时打包基础模型"), help = "同时打包基础模型",
                summary = tr("HuBERT / RMVPE，约 210 MB；对方还没有基础模型时才需要"))
            if (cfgOn) SwitchPreference(checked = withCfg && hasCfg, onCheckedChange = { withCfg = it }, enabled = hasCfg, title = tr("附带该音色的配置"), help = "附带该音色的配置",
                summary = if (hasCfg) tr("音高、共振峰、检索、保护、响度、增益、音高算法、相位锁定；对方导入后自动用这套设置")
                    else tr("这个音色还没有单独配置"))
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(tr("保存到文件"), onClick = { saver.launch(vm.voiceExportName(v)) }, modifier = Modifier.weight(1f))
                TextButton(tr("分享"), onClick = {
                    onDismiss()
                    vm.exportVoiceForShare(v, withBase, withCfg && hasCfg) { f ->
                        if (f != null) runCatching {
                            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                            val send = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            send.clipData = android.content.ClipData.newRawUri(f.name, uri)
                            ctx.startActivity(Intent.createChooser(send, tr("分享音色")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        }.onFailure { com.taocrypt.micmask.L.w("Export voice: failed to launch share ${it.message}") }
                    }
                }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
}

// ------------------------------------------------------------------ Pitch voice changing

// ------------------------------------------------------------------ Effect chain parameters (the pitch page and the sound card page share one chain, effective for all three modes)

private class FxCtl(val label: String, val idx: Int, val min: Float, val max: Float, val unit: String = "") {
    fun norm(v: Float) = ((v - min) / (max - min)).coerceIn(0f, 1f)
    fun denorm(n: Float) = min + (max - min) * n
    fun show(v: Float): String = when (unit) {
        "dB" -> "${if (v > 0) "+" else ""}${v.roundToInt()}dB"
        "Hz" -> if (v <= 25f) tr("关") else "${v.roundToInt()}Hz"
        "ms" -> "${v.roundToInt()}ms"
        "gate" -> if (v <= -79f) tr("关") else "${v.roundToInt()}dB"
        else -> "${(norm(v) * 100).roundToInt()}"
    }
}

private val ctlReverb = FxCtl("混响", FxChain.P_REVERB, 0f, 1f)
private val ctlRoom = FxCtl("房间", FxChain.P_ROOM, 0f, 1f)
private val ctlEcho = FxCtl("回声", FxChain.P_ECHO, 0f, 1f)
private val ctlEchoMs = FxCtl("延时", FxChain.P_ECHO_MS, 60f, 600f, "ms")
private val ctlEchoFb = FxCtl("反馈", FxChain.P_ECHO_FB, 0f, 0.85f)
private val ctlChorus = FxCtl("合唱", FxChain.P_CHORUS, 0f, 1f)
private val ctlComp = FxCtl("压缩", FxChain.P_COMP, 0f, 1f)
private val ctlDrive = FxCtl("激励", FxChain.P_DRIVE, 0f, 1f)
private val ctlSub = FxCtl("低音炮", FxChain.P_DUCK, 0f, 1f)
private val ctlGate = FxCtl("噪声门", FxChain.P_GATE, -80f, -30f, "gate")
private val ctlLowCut = FxCtl("低切", FxChain.P_LOWCUT, 20f, 400f, "Hz")
private val ctlLow = FxCtl("低", FxChain.P_LOW, -12f, 12f, "dB")
private val ctlMid = FxCtl("中", FxChain.P_MID, -12f, 12f, "dB")
private val ctlHigh = FxCtl("高", FxChain.P_HIGH, -12f, 12f, "dB")
private val ctlOut = FxCtl("总输出", FxChain.P_OUT, -12f, 12f, "dB")
private val ctlPre = FxCtl("爆音", FxChain.P_PREAMP, 0f, 36f, "dB")
private val ctlCrush = FxCtl("全损", FxChain.P_CRUSH, 0f, 1f)

internal fun fx(vararg kv: Pair<Int, Float>): FloatArray = FxChain.neutral().also { a -> kv.forEach { (k, v) -> a[k] = v } }

/** Fine controls of the shared effect chain shown in the sound card rack */
private val cardFineSpecs = listOf(FxChain.P_LOW_HZ, FxChain.P_MID_HZ, FxChain.P_MID_Q, FxChain.P_HIGH_HZ, FxChain.P_SUB_HZ, FxChain.P_GATE_REL,
    FxChain.P_COMP_ATK, FxChain.P_COMP_REL, FxChain.P_CHORUS_RATE, FxChain.P_CHORUS_DEPTH, FxChain.P_REV_PRE, FxChain.P_REV_TONE)

/** The built-in basic-mode voices (data in [VoicePresets], shared with tools/anoneval) */
internal val pitchPresets: List<VoicePreset> get() = VoicePresets.ALL
/** 🛡 per strength level: measured anonymity 0–4 ("○" = still recognisable, "" = not measured) */
internal fun shieldText(p: VoicePreset, level: Int): String = p.shields[level.coerceIn(0, 2)].let { if (it < 0) "" else if (it == 0) "○" else "🛡".repeat(it) }

internal val cardPresets = listOf(
    "原声" to fx(),
    "KTV" to fx(FxChain.P_REVERB to 0.45f, FxChain.P_ROOM to 0.65f, FxChain.P_ECHO to 0.18f, FxChain.P_ECHO_MS to 180f, FxChain.P_COMP to 0.35f, FxChain.P_HIGH to 2f),
    "唱歌" to fx(FxChain.P_REVERB to 0.35f, FxChain.P_ROOM to 0.55f, FxChain.P_CHORUS to 0.25f, FxChain.P_COMP to 0.45f, FxChain.P_HIGH to 3f, FxChain.P_LOWCUT to 90f),
    "喊麦" to fx(FxChain.P_ECHO to 0.45f, FxChain.P_ECHO_MS to 320f, FxChain.P_ECHO_FB to 0.45f, FxChain.P_DRIVE to 0.3f, FxChain.P_COMP to 0.7f, FxChain.P_MID to 4f, FxChain.P_REVERB to 0.2f),
    "炸房" to fx(FxChain.P_GATE to -80f, FxChain.P_LOWCUT to 260f, FxChain.P_LOW to 12f, FxChain.P_MID to 12f, FxChain.P_HIGH to 12f, FxChain.P_DRIVE to 0.603f, FxChain.P_COMP to 0.401f, FxChain.P_CHORUS to 0f, FxChain.P_ECHO to 0f, FxChain.P_ECHO_MS to 250f, FxChain.P_ECHO_FB to 0.85f, FxChain.P_REVERB to 0f, FxChain.P_ROOM to 0.5f, FxChain.P_OUT to 12f, FxChain.P_DUCK to 0.798f, FxChain.P_CRUSH to 1f, FxChain.P_PREAMP to 36f),
    "主播" to fx(FxChain.P_GATE to -50f, FxChain.P_LOWCUT to 80f, FxChain.P_COMP to 0.5f, FxChain.P_LOW to 2f, FxChain.P_HIGH to 2f, FxChain.P_REVERB to 0.08f),
    "大厅" to fx(FxChain.P_REVERB to 0.6f, FxChain.P_ROOM to 1f),
)

@Composable
private fun PresetRow(names: List<String>, selected: String, onPick: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(PagePad), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        names.forEachIndexed { i, n ->
            TextButton(n, onClick = { onPick(i) },
                colors = if (selected == n) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors())
        }
    }
}

/** Light / Medium / Strong for every built-in voice; the one in use is re-applied at once, the 🛡 under each tile follow */
@Composable
private fun StrengthRow(vm: MainViewModel, level: Int) {
    val names = listOf(tr("轻度"), tr("适中"), tr("强烈"))
    Column {
        HelpTitle("预设强度")
        PresetRow(names, names[level.coerceIn(0, 2)]) { vm.setPresetLevel(it) }
    }
}

/** Anonymity profiles of the basic mode: tiles with their measured strength, what the active one does, and the live check */
@Composable
private fun AnonProfiles(vm: MainViewModel, st: UiState) {
    val profiles = pitchPresets.filter { it.anon }
    val active = profiles.firstOrNull { it.name == st.fxPreset }
    TileGroup(listOf(Tile(tr("关"), active == null) { if (active != null) vm.applyBuiltin(pitchPresets[0]) }) +
        profiles.map { p -> Tile(tr(p.name), p === active, sub = shieldText(p, st.presetLevel)) { vm.applyBuiltin(p) } }, st.gridLayout)
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(top = 4.dp, bottom = 6.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            if (active != null) Text(PRESET_ABOUT[active.name].orEmpty(), Modifier.padding(bottom = 6.dp), fontSize = 13.sp)
            AnonMeterInfo(vm, st)
            MaskFindRow(vm, st)
        }
    }
}

@Composable
private fun GuideRow(open: (String) -> Unit) = ArrowPreference(title = tr("自制声音与匿名指南"), help = "自制声音与匿名指南",
    summary = tr("怎么做自己的声音、怎样最匿名又听得清、每个嗓音特征是什么"), onClick = { open("guide") })

/** Foldable group of the basic page; folded, it still shows how many values were changed */
private fun LazyListScope.specSection(vm: MainViewModel, st: UiState, title: String, group: Int, note: (() -> String)? = null, extra: (@Composable () -> Unit)? = null) =
    item(key = "spec_$group") {
        var folded by rememberFold("basic_$group", true)
        val n = FxSpec.ALL.count { (it.group == group || group == FxSpec.G_RESONANCE && (it.group == FxSpec.G_FORMANTS || it.group == FxSpec.G_VOWELS)) && st.fx.getOrElse(it.idx) { _ -> it.def } != it.def }
        Column {
            FoldTitle("basic_$group", tr(title), if (n > 0) tr("已改 {0} 项", n) else "", folded, title) { folded = it }
            if (!folded) SpecCard(vm, st.fx, 1, group, note?.invoke(), extra)
        }
    }

private fun LazyListScope.pitchPage(vm: MainViewModel, st: UiState, open: (String) -> Unit) {
    item { HeroCard(vm, st, 1) }
    item { Card(Modifier.fillMaxWidth().padding(PagePad).padding(top = 8.dp)) { GuideRow(open) } }
    val lv = st.presetLevel
    item { StrengthRow(vm, lv) }
    item { HelpTitle("匿名方案") { pitchPresets.filter { it.anon }.map { presetHelp(it.name, shieldText(it, lv) + " " + PRESET_ABOUT[it.name].orEmpty(), it.at(lv), it.semisAt(lv)) } } }
    item { AnonProfiles(vm, st) }
    val voices = pitchPresets.filter { !it.anon }
    item { SectionHead("声线预设", vm, st) { voices.map { presetHelp(it.name, (shieldText(it, lv) + " " + PRESET_ABOUT[it.name].orEmpty()).trim(), it.at(lv), it.semisAt(lv)) } } }
    item {
        PresetBar(vm, st, 1, voices.map { it.name }, voices.firstOrNull { it.name == st.fxPreset }?.let { PRESET_ABOUT[it.name] },
            subs = voices.map { shieldText(it, lv) }) { i -> vm.applyBuiltin(voices[i]) }
    }
    item { SmallTitle(tr("音调与音量")) }
    item {
        Card(Modifier.fillMaxWidth().padding(PagePad).animateContentSize()) {
            Column(Modifier.padding(16.dp)) {
                var pitchInput by remember { mutableStateOf(false) }
                // Reset to the current preset's pitch (built-in or custom preset), 0 when there is no matching preset
                val baseSemis = pitchPresets.firstOrNull { it.name == st.fxPreset }?.semisAt(st.presetLevel)
                    ?: st.userPresets[1].orEmpty().firstOrNull { it.name == st.fxPreset }?.semis ?: 0f
                ControlHead("音调", tr("{0} 半音", fmtSigned(st.pitchSemis)), bold = true,
                    onReset = if (st.pitchSemis != baseSemis) ({ vm.setPitchSemis(baseSemis) }) else null) { pitchInput = true }
                // Round 6: ±24 semitones, 0.1 precision; beyond ±12 it acts as a weird-voice effect (an anti-aliasing low-pass is added when pitching up)
                Slider(value = st.pitchSemis.coerceIn(-24f, 24f), onValueChange = { vm.setPitchSemis(snapTo(it, 0.1f)) }, valueRange = -24f..24f)
                if (st.fx.getOrElse(FxChain.P_F0_MAP) { 0f } >= 1f) Text(tr("「替换音高习惯」开到 100%，这个滑块现在不起作用；音高由「目标平均音高」决定。"), fontSize = 12.sp, color = MiuixTheme.colorScheme.primary)
                if (kotlin.math.abs(st.pitchSemis) > 12f) Text(tr("怪声特效：超过 ±12 半音，声音会明显失真（升调时自动加抗混叠）"), fontSize = 12.sp, color = MiuixTheme.colorScheme.primary)
                if (pitchInput) NumberInputDialog(tr("音调"), tr("半音"), st.pitchSemis, -24f, 24f, 0.1f, { pitchInput = false }) { vm.setPitchSemis(it) }
                Spacer(Modifier.height(14.dp))
                GainBody(vm, 1, st.pitchGain)
                if (st.maxPriv) Text(tr("「最大隐私」已开启：声纹保护都会自动开到足够强（在「设置 → 隐私」里改）"), Modifier.padding(top = 8.dp),
                    fontSize = 12.sp, color = MiuixTheme.colorScheme.primary)
                if (st.maskRedundant && !st.maxPriv) Text(tr("「遮蔽重复的声音特征」已开启（在「设置 → 隐私」里改）"), Modifier.padding(top = 8.dp),
                    fontSize = 12.sp, color = MiuixTheme.colorScheme.primary)
                if (st.outHp > 25f || st.outLp < 19900f || st.outNotch.isNotEmpty() || !st.outFmt.all) Text(tr("输出滤波已开启：{0}（在「设置」里改）", outFilterText(st)), Modifier.padding(top = 8.dp),
                    fontSize = 12.sp, color = MiuixTheme.colorScheme.primary)
                outLoudText(st).let { if (it.isNotEmpty()) Text(tr("输出音量：{0}（在「设置」里改）", it), Modifier.padding(top = 8.dp), fontSize = 12.sp, color = MiuixTheme.colorScheme.primary) }
            }
        }
    }
    item(key = "pad") {
        var folded by rememberFold("basic_pad", true)
        Column {
            FoldTitle("basic_pad", tr("触控板"), if (st.bendPitch != 0f || st.bendFmt != 0f) tr("已弯音") else "", folded, "触控板") { folded = it }
            if (!folded) TouchPadCard(vm, st)
        }
    }
    item(key = "looper") {
        var folded by rememberFold("basic_looper", true)
        Column {
            FoldTitle("basic_looper", tr("循环录音"), if (st.loop.state != Looper.EMPTY) loopText(st.loop) else "", folded, "循环录音") { folded = it }
            if (!folded) LooperCard(vm, st)
        }
    }
    item(key = "appvoices") {
        var folded by rememberFold("basic_appvoices", true)
        Column {
            FoldTitle("basic_appvoices", tr("按应用切换声音"), if (st.appVoices.isNotEmpty()) tr("{0} 个应用", st.appVoices.size) else "", folded, "按应用切换声音") { folded = it }
            if (!folded) AppVoicesCard(vm, st)
        }
    }
    item(key = "expr") {
        var folded by rememberFold("basic_expr", true)
        val e = st.expr
        Column {
            FoldTitle("basic_expr", tr("情绪 · 风格 · 身体状况"), (listOf(e.emo, e.style) + e.cond).filter { it.isNotEmpty() }.joinToString(" · ") { tr(it) }, folded, "情绪 · 风格 · 身体状况") { folded = it }
            if (!folded) ExpressionCard(vm, e)
        }
    }
    // Every vocal characteristic, grouped by what produces it; each card has an "Advanced" part with the fine controls
    specSection(vm, st, "声纹保护（防识别）", FxSpec.G_PRIVACY, { tr("McAdams 与通用嗓音会增加约 30 毫秒延迟（只在开启时）。替换音高习惯会忽略上方的音调滑块。每次随机嗓音：每次开始变声（或每段录音）换一个略有不同的声音，让不同通话更难对上。") })
    specSection(vm, st, "音高变化", FxSpec.G_PITCH, { tr("语调起伏：0% 单调（机器人），100% 自然，200% 夸张。颤音、抖动、语调会让变调器持续工作。") })
    specSection(vm, st, "音乐效果", FxSpec.G_MUSIC, { tr("音准修正、声码器跟随音高时会让变调器持续工作。和声每个声部增加约 20 毫秒的声音。") })
    specSection(vm, st, "发声方式", FxSpec.G_SOURCE)
    specSection(vm, st, "共鸣与音色", FxSpec.G_RESONANCE, { tr("共振峰与耳语会增加约 30 毫秒延迟（只在开启时）。保留原声音色 100% = 只变音高、不变成「花栗鼠」声。") }) {
        SpecExpander(vm, st.fx, 1, "单独调每个共振峰（F1–F4）", FxSpec.G_FORMANTS)
        SpecExpander(vm, st.fx, 1, "单独调每个元音（a e i o u）", FxSpec.G_VOWELS, tr("每个元音可单独调：张嘴（F1）和舌位前后（F2），只作用在听起来像这个元音的地方。前半秒还在学你的声音，之后才生效。"))
    }
    specSection(vm, st, "音量与动态", FxSpec.G_DYNAMICS, { tr("总音量在上方「音调与音量」里调。") })
    specSection(vm, st, "语速、停顿与音长", FxSpec.G_TIMING, { tr("语速和停顿只在普通模式「先录音再播放」时生效：实时变声不可能加快语速（话还没说完）。元音和辅音长度实时也有效：一句话最多变长 0.3 秒，下一个停顿再还回来。") })
    specSection(vm, st, "环境与效果", FxSpec.G_ENV)
    item {
        Text(tr("当前：{0}。这些设置只作用于普通变声模式，和声卡互不影响；AI 变声的「后期效果」选了「普通变声」时只套用其中的效果链部分（均衡、动态、空间等），不含音调与嗓音特征。", tr(st.fxPreset)),
            Modifier.padding(horizontal = 24.dp, vertical = 8.dp), fontSize = 12.sp, color = Summary)
    }
}

internal fun outBandText(hp: Float, lp: Float): String =
    "${if (hp <= 25f) "0" else hp.toInt().toString()}–${if (lp >= 19900f) "20000" else lp.toInt().toString()} Hz"
internal fun notchText(n: Pair<Float, Float>): String = listOf(n.first, n.second).distinct().joinToString("–") { fmtSigned(it).removePrefix("+") } + " Hz"
private fun outFilterText(st: UiState): String =
    outBandText(st.outHp, st.outLp) + (st.outNotch + (0..3).filter { !st.outFmt.on(it) }.map { st.outFmt.own[it] }.filter { it != OutFilter.Formants.AUTO }).let { l -> if (l.isEmpty()) "" else " · " + tr("去掉 {0}", l.joinToString { notchText(it) }) } +
        if (st.outFmt.all) "" else " · " + tr("只有 {0}", (0..3).filter { st.outFmt.on(it) }.joinToString { FMT[it] + if (st.outFmt.own[it] == OutFilter.Formants.AUTO) "" else " " + notchText(st.outFmt.own[it]) })
private val FMT = listOf("F1", "F2", "F3", "F4+")

/** The loudness stages in use, empty = none */
private fun outLoudText(st: UiState): String = listOfNotNull(if (st.outMax < 0f) tr("最高 {0} dB", st.outMax.toInt()) else null,
    if (st.outNorm > 0) tr("音量标准化") else null, if (st.outComp > 0f) tr("输出压缩") + " ${Math.round(st.outComp * 100)}%" else null).joinToString(" · ")

/** Marks the choices that measured best for anonymity */
private fun best(name: String, on: Boolean) = if (on) tr("🛡 {0}（最适合匿名）", name) else name

/** Touch pad: up/down bends the pitch, left/right the voice size (left = bigger), live while the finger is down */
@Composable
private fun TouchPadCard(vm: MainViewModel, st: UiState) {
    Card(Modifier.fillMaxWidth().padding(PagePad)) {
        Column(Modifier.padding(16.dp)) {
            Text(tr("按住滑动：上下 = 音高（±12 半音），左右 = 声音大小（左边更大）。松手回到原位；打开「保持」就停在松手的位置。只在普通变声里起作用。"),
                fontSize = 12.sp, color = Summary)
            Spacer(Modifier.height(10.dp))
            val accent = MiuixTheme.colorScheme.primary
            val line = Summary.copy(alpha = 0.35f)
            Box(Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(16.dp)).background(MiuixTheme.colorScheme.secondaryContainer)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        fun send(o: androidx.compose.ui.geometry.Offset) {
                            val x = (o.x / size.width).coerceIn(0f, 1f); val y = (o.y / size.height).coerceIn(0f, 1f)
                            vm.setBend((0.5f - y) * 24f, (x - 0.5f) * 24f)
                        }
                        val down = awaitFirstDown(); down.consume(); send(down.position)
                        while (true) {
                            val e = awaitPointerEvent(); val c = e.changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) break
                            c.consume(); send(c.position)
                        }
                        vm.releaseBend()
                    }
                }) {
                Canvas(Modifier.fillMaxSize()) {
                    drawLine(line, androidx.compose.ui.geometry.Offset(size.width / 2, 0f), androidx.compose.ui.geometry.Offset(size.width / 2, size.height), 2f)
                    drawLine(line, androidx.compose.ui.geometry.Offset(0f, size.height / 2), androidx.compose.ui.geometry.Offset(size.width, size.height / 2), 2f)
                    val cx = (st.bendFmt / 24f + 0.5f) * size.width; val cy = (0.5f - st.bendPitch / 24f) * size.height
                    drawCircle(accent, 18f, androidx.compose.ui.geometry.Offset(cx, cy))
                }
                Text(tr("高"), Modifier.align(Alignment.TopCenter).padding(6.dp), fontSize = 11.sp, color = Summary)
                Text(tr("低"), Modifier.align(Alignment.BottomCenter).padding(6.dp), fontSize = 11.sp, color = Summary)
                Text(tr("大"), Modifier.align(Alignment.CenterStart).padding(8.dp), fontSize = 11.sp, color = Summary)
                Text(tr("小"), Modifier.align(Alignment.CenterEnd).padding(8.dp), fontSize = 11.sp, color = Summary)
            }
            Text(tr("音高 {0} 半音 · 声音大小 {1} 半音", fmtSigned(st.bendPitch), fmtSigned(-st.bendFmt)), Modifier.padding(top = 8.dp), fontSize = 12.sp, color = Summary)
        }
    }
    SwitchPreference(checked = st.bendHold, onCheckedChange = { vm.setBendHold(it) }, title = tr("保持"), help = "触控板保持")
}

private fun loopText(l: LoopState): String {
    fun sec(ms: Int) = "%.1f".format(ms / 1000f)
    return when (l.state) {
        Looper.REC -> tr("录制中：{0} 秒（最长 {1} 秒）", sec(l.pos), Looper.MAX_S)
        Looper.PLAY -> tr("循环播放：{0} / {1} 秒", sec(l.pos), sec(l.ms))
        Looper.DUB -> tr("叠录中：{0} / {1} 秒", sec(l.pos), sec(l.ms))
        Looper.STOPPED -> tr("已停止：{0} 秒", sec(l.ms))
        else -> tr("还没有录音")
    }
}

/** Looper and scatter. The audio process owns the state, so it is asked 4 times a second while the card is open */
@Composable
private fun LooperCard(vm: MainViewModel, st: UiState) {
    val l = st.loop
    LaunchedEffect(st.liveOn) { vm.loopOp(Looper.OP_ASK); while (st.liveOn) { kotlinx.coroutines.delay(250); vm.loopOp(Looper.OP_ASK) } }
    @Composable fun RowScope.Btn(text: String, on: Boolean, op: Int) =
        top.yukonga.miuix.kmp.basic.TextButton(text, onClick = { vm.loopOp(op) }, modifier = Modifier.weight(1f), enabled = st.liveOn && on)
    Card(Modifier.fillMaxWidth().padding(PagePad)) {
        Column(Modifier.padding(16.dp)) {
            Text(if (st.liveOn) loopText(l) else tr("先开始实时变声，再录循环"), fontSize = 14.sp)
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn(when (l.state) { Looper.REC -> tr("结束并循环"); Looper.PLAY -> tr("叠录"); Looper.DUB -> tr("结束叠录"); Looper.STOPPED -> tr("播放"); else -> tr("录制") }, true, Looper.OP_REC)
                Btn(tr("停止"), l.state != Looper.EMPTY && l.state != Looper.STOPPED, Looper.OP_STOP)
            }
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn(if (l.undone) tr("恢复叠录") else tr("撤销叠录"), l.undo, Looper.OP_UNDO)
                Btn(tr("从头播放"), l.ms > 0, Looper.OP_RESTART)
                Btn(tr("清除"), l.state != Looper.EMPTY, Looper.OP_CLEAR)
            }
            ControlHead("打散", if (l.scatter == 0) tr("关") else "${l.scatter} / ${Looper.TYPES}", onReset = if (l.scatter != 0) ({ vm.setScatter(0, l.depth) }) else null)
            Slider(value = l.scatter.toFloat(), onValueChange = { vm.setScatter(it.roundToInt(), l.depth) }, valueRange = 0f..Looper.TYPES.toFloat())
            ControlHead("打散程度", "${l.depth * 100 / Looper.DEPTHS}%")
            Slider(value = l.depth.toFloat(), onValueChange = { vm.setScatter(l.scatter, it.roundToInt()) }, valueRange = 0f..Looper.DEPTHS.toFloat())
            Text(tr("循环录的是变声后的声音，对方会听到；自己要听到请打开耳返。停止变声后循环会删除。"), Modifier.padding(top = 6.dp), fontSize = 12.sp, color = Summary)
        }
    }
}

/** Per-app voices: app → preset, switched when that app records (live basic mode); the voice from before comes back afterwards */
@Composable
private fun AppVoicesCard(vm: MainViewModel, st: UiState) {
    var picking by remember { mutableStateOf<String?>(null) }    // package whose voice is being chosen
    var addApp by remember { mutableStateOf(false) }
    val names = st.userPresets[1].orEmpty().map { it.name } + pitchPresets.map { it.name }.filter { n -> st.userPresets[1].orEmpty().none { it.name == n } }
    Card(Modifier.fillMaxWidth().padding(PagePad)) {
        Column(Modifier.padding(16.dp)) {
            Text(tr("某个应用开始用麦克风时自动换成它的声音（实时普通变声中）；它停下后恢复原来的声音。你在这期间改过声音的话，就保留你的修改。"), fontSize = 12.sp, color = Summary)
            st.appVoices.forEach { (pkg, preset) ->
                Row(Modifier.fillMaxWidth().clickable { picking = pkg }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(vm.appLabel(pkg), fontSize = 15.sp)
                        Text(tr(preset), fontSize = 12.sp, color = Summary)
                    }
                    TextButton(tr("删除"), onClick = { vm.setAppVoice(pkg, null) })
                }
            }
            Spacer(Modifier.height(8.dp))
            TextButton(tr("添加应用"), onClick = { addApp = true }, modifier = Modifier.fillMaxWidth())
            if (st.recApp.isNotEmpty() && st.recApp !in st.appVoices) TextButton(tr("给正在录音的 {0} 设置", vm.appLabel(st.recApp)), onClick = { picking = st.recApp },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp), colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }
    if (addApp) {
        // Reading every app's name opens every APK: off the UI thread, or the app hangs
        val apps by produceState<List<Pair<String, String>>?>(null) { value = withContext(Dispatchers.IO) { vm.launcherApps() } }
        WindowDialog(show = true, title = tr("选择应用"), onDismissRequest = { addApp = false }) {
            LazyColumn(Modifier.height(420.dp)) {
                if (apps == null) item { Text(tr("加载中…"), Modifier.padding(vertical = 10.dp), fontSize = 15.sp, color = Summary) }
                items(apps.orEmpty().filter { it.first !in st.appVoices }) { (pkg, label) ->
                    Text(label, Modifier.fillMaxWidth().clickable { addApp = false; picking = pkg }.padding(vertical = 10.dp), fontSize = 15.sp)
                }
            }
            TextButton(tr("取消"), onClick = { addApp = false }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        }
    }
    picking?.let { pkg ->
        WindowDialog(show = true, title = vm.appLabel(pkg), summary = tr("用哪个声音？"), onDismissRequest = { picking = null }) {
            LazyColumn(Modifier.height(420.dp)) {
                items(names) { n ->
                    Text((if (st.userPresets[1].orEmpty().any { it.name == n }) "★ " else "") + tr(n),
                        Modifier.fillMaxWidth().clickable { vm.setAppVoice(pkg, n); picking = null }.padding(vertical = 10.dp), fontSize = 15.sp)
                }
            }
            TextButton(tr("取消"), onClick = { picking = null }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        }
    }
}

// ------------------------------------------------------------------ Virtual Sound Card

private fun LazyListScope.soundCardPage(vm: MainViewModel, st: UiState) {
    if (st.speakerMode && !st.liveOn) {
        item {
            Card(Modifier.fillMaxWidth().padding(PagePad).padding(top = 4.dp, bottom = 12.dp)) {
                Column(Modifier.padding(18.dp)) {
                    Text(tr("声卡需要 Shizuku"), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(tr("当前是外放模式：没有 Shizuku 授权时，变声和语音改为扬声器外放，声卡效果不可用。授权 Shizuku 后即可使用。"),
                        fontSize = 13.sp, color = Summary)
                    Spacer(Modifier.height(10.dp))
                    TextButton(tr("授权 Shizuku"), onClick = { vm.requestShizuku() }, modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
        return
    }
    item { HeroCard(vm, st, 2) }
    item { SoundCardRack(vm, st) }
    if (st.aiPostFx == com.taocrypt.micmask.AiPostFx.CARD) item(key = "card_ai_postfx") {
        Text(tr("AI 变声的「后期效果」选了「虚拟声卡」：这里的参数也会套到 AI 输出上，AI 变声中改动即时生效。"),
            Modifier.fillMaxWidth().padding(PagePad).padding(top = 6.dp), fontSize = 12.sp, color = Summary)
    }
}

/** Speech mode: what you say is recognised (Whisper) and spoken by a synthetic voice; the target never hears the mic */
private fun LazyListScope.speechPage(vm: MainViewModel, st: UiState) {
    item { HeroCard(vm, st, 3) }
    val mine = st.liveOn && st.liveMode == 3
    if (mine) item(key = "speech_live") {
        Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 12.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val s = st.speechState
                Text(when { s == "loading" -> tr("正在加载语音模型…"); s == "listening" -> tr("在听，说完停一下就会念出来")
                    s == "speaking" -> tr("正在念…"); s.startsWith("error:") -> tr("语音模型出错：{0}", s.removePrefix("error:")); else -> tr("准备中…") },
                    fontWeight = FontWeight.SemiBold)
                var typed by rememberSaveable { mutableStateOf("") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HelpIcon("打字让它念")
                    TextField(value = typed, onValueChange = { typed = it.take(500) }, label = tr("打字让它念"), singleLine = true, modifier = Modifier.weight(1f))
                    TextButton(tr("念"), onClick = { vm.speechSay(typed); typed = "" }, enabled = typed.isNotBlank(), modifier = Modifier.padding(start = 8.dp))
                }
                if (st.speechLines.isEmpty()) Text(tr("识别出的句子会显示在这里（只在内存里，不写日志）"), fontSize = 12.sp, color = Summary)
                st.speechLines.forEach { l -> Text((if (l.lang.isNotEmpty()) "[${l.lang}] " else "") + l.text, fontSize = 14.sp) }
            }
        }
    }
    item(key = "speech_models") {
        LaunchedEffect(Unit) { vm.speechRefresh() }
        val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u -> if (u != null) vm.speechImport(u) }
        HelpTitle("语音模型")
        Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 12.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (st.speechModels.isEmpty()) Text(tr("还没有模型。需要一个 Whisper 识别模型和至少一个语音（Piper / Kokoro）。"), fontSize = 13.sp)
                st.speechModels.forEach { m ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(m.name, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(when (m.kind) { com.taocrypt.micmask.speech.SpeechKind.ASR -> tr("识别"); else -> tr("语音") } +
                                " · " + m.lang.ifEmpty { tr("多语言") }, fontSize = 12.sp, color = Summary)
                        }
                        Icon(MiuixIcons.Delete, tr("删除"), Modifier.clip(CircleShape).clickable { vm.speechDelete(m) }.padding(8.dp))
                    }
                }
                TextButton(if (st.speechBusy) tr("正在导入…") else tr("导入模型文件夹"), onClick = { pick.launch(null) }, enabled = !st.speechBusy,
                    modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColorsPrimary())
                Text(tr("模型来自 sherpa-onnx 的发布页：在电脑上下载并解压，例如 sherpa-onnx-whisper-tiny（识别，多语言）和 vits-piper-en_US-amy-low、vits-piper-de_DE-thorsten-medium 或 kokoro-multi-lang（语音），再把整个文件夹拷到手机上导入。tiny 识别最快，base 更准但更慢。"),
                    fontSize = 12.sp, color = Summary)
            }
        }
    }
    item(key = "speech_cfg") {
        val c = st.speechCfg
        val asrs = st.speechModels.filter { it.kind == com.taocrypt.micmask.speech.SpeechKind.ASR }
        val voices = st.speechModels.filter { it.kind != com.taocrypt.micmask.speech.SpeechKind.ASR }
        val langs = voices.map { it.lang }.filter { it.isNotEmpty() }.distinct()
        SmallTitle(tr("设置"))
        Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 12.dp)) {
            if (asrs.size > 1) WindowDropdownPreference(items = asrs.map { it.name }, selectedIndex = asrs.indexOfFirst { it.rel == c.asr }.coerceAtLeast(0),
                title = tr("识别模型"), help = "识别模型", onSelectedIndexChange = { vm.setSpeechCfg(c.copy(asr = asrs[it].rel)) })
            if (voices.size > 1) WindowDropdownPreference(items = voices.map { it.name }, selectedIndex = voices.indexOfFirst { it.rel == c.voice }.coerceAtLeast(0),
                title = tr("默认语音"), help = "默认语音", summary = tr("听出别的语言时，自动换成那种语言的语音"), onSelectedIndexChange = { vm.setSpeechCfg(c.copy(voice = voices[it].rel)) })
            WindowDropdownPreference(items = listOf(tr("自动识别")) + langs, selectedIndex = langs.indexOf(c.lang) + 1,
                title = tr("说话语言"), help = "说话语言", onSelectedIndexChange = { vm.setSpeechCfg(c.copy(lang = if (it == 0) "" else langs[it - 1])) })
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HelpIcon("说话人编号（多说话人语音）")
                    TextField(value = c.sid.toString(), onValueChange = { v -> vm.setSpeechCfg(c.copy(sid = v.filter(Char::isDigit).take(4).toIntOrNull() ?: 0)) },
                        label = tr("说话人编号（多说话人语音）"), singleLine = true, modifier = Modifier.weight(1f))
                }
                ControlHead("speech:语速", title = tr("语速 {0}×", "%.2f".format(c.speed)))
                Slider(value = c.speed, onValueChange = { vm.setSpeechCfg(c.copy(speed = snapTo(it, 0.05f))) }, valueRange = 0.5f..2f)
                ControlHead("停顿多久算一句", title = tr("停顿多久算一句 {0} 秒", "%.1f".format(c.pause)))
                Slider(value = c.pause, onValueChange = { vm.setSpeechCfg(c.copy(pause = snapTo(it, 0.1f))) }, valueRange = 0.3f..1.5f)
                Text(tr("请戴耳机：不然对方的声音会被麦克风收进来，也被念出去。"), fontSize = 12.sp, color = Summary)
            }
            SwitchPreference(checked = c.fresh, onCheckedChange = { vm.setSpeechCfg(c.copy(fresh = it)) }, title = tr("每次换新声音"), help = "每次换新声音",
                summary = tr("每次开始时随机选语音、说话人和语速，两次通话听起来不是同一个人"))
            SwitchPreference(checked = c.fillers, onCheckedChange = { vm.setSpeechCfg(c.copy(fillers = it)) }, title = tr("去掉口头禅"), help = "去掉口头禅",
                summary = tr("嗯、呃、um、uh、äh、euh 不念出来"))
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                ControlHead("替换词语")
                TextField(value = c.replace, onValueChange = { vm.setSpeechCfg(c.copy(replace = it.take(4000))) }, label = tr("每行一条：原词 = 新词"),
                    modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun KnobRow(vm: MainViewModel, st: UiState, ctls: List<FxCtl>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        ctls.forEach { c -> Knob(tr(c.label), c.norm(st.fxCard[c.idx]), size = if (ctls.size > 3) 56.dp else 64.dp, text = c.show(st.fxCard[c.idx]), reset = c.norm(FxChain.neutral()[c.idx]), help = FxSpec.ALL[c.idx].label) { vm.setFx(2, c.idx, c.denorm(it)) } }
    }
}

@Composable
private fun SoundCardRack(vm: MainViewModel, st: UiState) {
    Column {
        SectionHead("场景预设", vm, st) { cardPresets.map { (n, v) -> presetHelp(n, CARD_ABOUT[n].orEmpty(), v) } }
        PresetBar(vm, st, 2, cardPresets.map { it.first }, CARD_ABOUT[st.fxCardPreset]) { i -> vm.applyFxPreset(2, cardPresets[i].first, cardPresets[i].second) }
        SmallTitle(tr("空间"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KnobRow(vm, st, listOf(ctlReverb, ctlRoom, ctlChorus))
                KnobRow(vm, st, listOf(ctlEcho, ctlEchoMs, ctlEchoFb))
            }
        }
        SmallTitle(tr("动态"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                KnobRow(vm, st, listOf(ctlComp, ctlDrive, ctlSub, ctlPre))
                KnobRow(vm, st, listOf(ctlGate, ctlLowCut, ctlCrush))
            }
        }
        SmallTitle(tr("均衡 / 总线"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                listOf(ctlLow, ctlMid, ctlHigh, ctlOut).forEach { c ->
                    Fader(tr(c.label), c.norm(st.fxCard[c.idx]), text = c.show(st.fxCard[c.idx]), reset = c.norm(FxChain.neutral()[c.idx]), help = FxSpec.ALL[c.idx].label) { vm.setFx(2, c.idx, c.denorm(it)) }
                }
            }
        }
        HelpTitle("精细调节")
        Card(Modifier.fillMaxWidth().padding(PagePad).animateContentSize()) {
            var open by rememberSaveable { mutableStateOf(false) }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(if (open) tr("▾ 高级设置") else tr("▸ 高级设置"), Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 8.dp),
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MiuixTheme.colorScheme.primary)
                if (open) cardFineSpecs.forEach { SpecSlider(vm, st.fxCard, 2, FxSpec.ALL[it]) }
            }
        }
        Text(tr("双击旋钮或推子复位。耳返开关在设置里，外放会啸叫，请戴耳机。"), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), fontSize = 12.sp, color = Summary)
    }
}

// ------------------------------------------------------------------ Sound pack

private fun LazyListScope.soundBoardPage(vm: MainViewModel, st: UiState, open: (String) -> Unit) {
    item(key = "sfx_tabs") { SfxTabs(vm, st) }
    if (st.sfxTab == 3) { libraryItems(vm, st); return }
    item(key = "sfx_head") { SfxHeader(vm, st, open) }
    val fx = st.sfxTab != 1; val phrases = st.sfxTab == 2
    val mine = st.sounds.filter { com.taocrypt.micmask.SoundBoard.isFx(it) == fx && com.taocrypt.micmask.SoundBoard.isPhrase(it.pack) == phrases && !com.taocrypt.micmask.SoundBoard.isRec(it.pack) }
    item(key = "sfx_title_${st.sfxTab}") { SectionHead(if (phrases) "常用语" else if (fx) "音效包" else "本地音频", vm, st) }
    st.sfxSel?.let { sel -> item(key = "sfx_selbar") { SfxSelBar(vm, st, sel, mine) } }
    if (mine.isEmpty()) item(key = "sfx_empty") {
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            Text(if (phrases) tr("还没有常用语。在上面选一个声音，几秒钟就准备好。") else if (fx) tr("音效包是空的。添加 mp3 音效、导入 .mim3 音效包，或从下方仓库下载。") else tr("还没有本地音频。导入手机里的音乐或录音。"), Modifier.padding(16.dp), color = Summary)
        }
    }
    mine.groupBy { it.pack }.forEach { (pack, list) ->
        if (fx) item(key = "sfx_pack_$pack") {
            val info = remember(pack, list.size) { vm.packInfo(pack) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Subheading: group name in bold small text in body color + a color bar on the left + count, to distinguish it from the big "Sound Pack" heading above
                Row(Modifier.weight(1f).padding(start = 28.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(width = 3.dp, height = 14.dp).clip(RoundedCornerShape(2.dp)).background(MiuixTheme.colorScheme.primary))
                    Text((if (pack == com.taocrypt.micmask.SoundBoard.PACK_FX) tr("预设音效") else pack), Modifier.padding(start = 8.dp),
                        fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = MiuixTheme.colorScheme.onBackground)
                    Text(tr(" {0} 个", list.size) + (info?.author?.takeIf { it.isNotBlank() }?.let { " · by $it" } ?: ""), fontSize = 12.sp, color = Summary, maxLines = 1)
                }
                var askDel by remember(pack) { mutableStateOf(false) }
                // Preset sound group: only sounds the user added themselves can be deleted; when all are presets, "Delete" is not shown
                val delCount = list.count { !com.taocrypt.micmask.SoundBoard.isPreset(it) }
                if (delCount > 0) Text(tr("删除"), Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = st.sfxBusy.isEmpty()) { askDel = true }
                    .padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, color = Color(0xFFE5484D))
                if (askDel) WindowDialog(show = true, title = tr("删除分组"), summary = tr("「{0}」里的 {1} 个音效会全部删除，不能恢复。", if (pack == com.taocrypt.micmask.SoundBoard.PACK_FX) tr("预设音效") else pack, delCount) + if (delCount < list.size) tr("预设音效保留。") else "",
                    onDismissRequest = { askDel = false }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(tr("取消"), onClick = { askDel = false }, modifier = Modifier.weight(1f))
                        TextButton(tr("删除"), onClick = { vm.deleteGroup(pack); askDel = false }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                    }
                }
                Text(tr("导出音效包"), Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = st.sfxBusy.isEmpty()) { vm.exportGroup(pack) }
                    .padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
                // Switch: when off it is not shown in the floating window (still playable inside the app as usual)
                top.yukonga.miuix.kmp.basic.Switch(checked = pack !in st.packsOff, onCheckedChange = { vm.togglePack(pack, it) },
                    modifier = Modifier.padding(start = 4.dp, end = 24.dp))
            }
            if (pack in st.packsOff) Text(tr("已关闭，不在悬浮窗显示"), Modifier.padding(horizontal = 28.dp).padding(bottom = 4.dp), fontSize = 12.sp, color = Summary)
            info?.description?.takeIf { it.isNotBlank() }?.let { Text(it, Modifier.padding(horizontal = 28.dp).padding(bottom = 4.dp), fontSize = 12.sp, color = Summary) }
        }
        item(key = "sfx_grid_${pack}_${st.gridLayout}") { SoundTiles(vm, st, list) }
    }
}

@Composable
private fun SfxTabs(vm: MainViewModel, st: UiState) {
    val primary = MiuixTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().padding(PagePad).padding(top = 4.dp, bottom = 4.dp)
        .clip(RoundedCornerShape(16.dp)).background(MiuixTheme.colorScheme.secondaryContainer).padding(4.dp)) {
        listOf(tr("音效包"), tr("本地音频"), tr("常用语"), tr("录音")).forEachIndexed { i, n ->
            val sel = st.sfxTab == i
            val bg by animateColorAsState(if (sel) primary else Color.Transparent, tween(260), label = "sfxseg$i")
            Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(bg).clickable { vm.setSfxTab(i) }.padding(vertical = 10.dp),
                contentAlignment = Alignment.Center) {
                Text(n, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                    color = if (sel) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

@Composable
private fun SfxHeader(vm: MainViewModel, st: UiState, open: (String) -> Unit) {
    LaunchedEffect(Unit) { vm.refreshSounds() }
    val fxPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) vm.importSounds(uris, fx = true) }
    val localPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) vm.importSounds(uris, fx = false) }
    var pendingAdd by remember { mutableStateOf<List<android.net.Uri>>(emptyList()) }
    val addPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) pendingAdd = uris }
    if (pendingAdd.isNotEmpty()) {
        val mark = if (st.sfxTab == 2) com.taocrypt.micmask.SoundBoard.PHRASE else ""   // keeps groups made on the phrases tab on that tab
        val groups = remember { vm.fxGroups().filter { com.taocrypt.micmask.SoundBoard.isPhrase(it) == mark.isNotEmpty() && !com.taocrypt.micmask.SoundBoard.isRec(it) } }
        var g by remember { mutableStateOf(groups.firstOrNull { it != com.taocrypt.micmask.SoundBoard.PACK_FX } ?: (mark + tr("我的音效"))) }
        WindowDialog(show = true, title = tr("添加 {0} 个音效到分组", pendingAdd.size), onDismissRequest = { pendingAdd = emptyList() }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (groups.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    groups.forEach { x ->
                        val label = if (x == com.taocrypt.micmask.SoundBoard.PACK_FX) tr("预设音效") else x
                        TextButton(label, onClick = { g = x }, colors = if (g == x) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors())
                    }
                }
                TextField(value = if (g == com.taocrypt.micmask.SoundBoard.PACK_FX) tr("预设音效") else g,
                    onValueChange = { g = it.take(40) }, label = tr("分组名（填新名字即新建分组）"), singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("取消"), onClick = { pendingAdd = emptyList() }, modifier = Modifier.weight(1f))
                    TextButton(tr("添加"), onClick = {
                        val target = if (g == tr("预设音效")) com.taocrypt.micmask.SoundBoard.PACK_FX else if (g.startsWith(mark)) g else mark + g
                        vm.importToGroup(pendingAdd, target); pendingAdd = emptyList()
                    }, enabled = g.isNotBlank(), modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
    val fx = st.sfxTab != 1; val phrases = st.sfxTab == 2
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(top = 4.dp, bottom = 8.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val sending = st.sounds.firstOrNull { it.id == st.sfxPlaying }
            Text(when {
                sending != null -> tr("正在送进麦克风：{0}", com.taocrypt.micmask.SoundBoard.label(sending))
                st.sfxPreview != null -> tr("试听中（扬声器）：{0}", st.sounds.firstOrNull { it.id == st.sfxPreview }?.name.orEmpty())
                else -> tr("点卡片试听（扬声器），点「送麦」播给对方")
            }, fontWeight = FontWeight.SemiBold)
            Text(tr("送麦会叠加在变声之后，没在变声时自动用声卡模式打开麦克风通道。悬浮窗里点素材也是送麦。"), fontSize = 12.sp, color = Summary)
            Row(verticalAlignment = Alignment.CenterVertically) {
                HelpIcon("只发送常用语和音效", Modifier.offset(x = (-8).dp))
                Text(tr("只发送常用语和音效（麦克风关闭）"), Modifier.weight(1f), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.Switch(checked = st.micOff, onCheckedChange = { vm.setMicOff(it) })
            }
            if (phrases) {
                Text(tr("现成的英文句子和段落，由合成语音朗读，里面没有任何人的真实声音。选一个声音："), fontSize = 12.sp, color = Summary)
                if (st.sfxBusy.isNotEmpty()) Text(st.sfxBusy, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("女声"), onClick = { vm.installPhrases("f") }, enabled = st.sfxBusy.isEmpty(), modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                    TextButton(tr("男声"), onClick = { vm.installPhrases("m") }, enabled = st.sfxBusy.isEmpty(), modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
            ControlHead("sfx:音量", "${(st.sfxGain * 100).roundToInt()}%")
            Slider(value = st.sfxGain, onValueChange = { vm.setSfxGain((it * 20).roundToInt() / 20f) }, valueRange = 0f..1.5f)
            Row(verticalAlignment = Alignment.CenterVertically) {
                HelpIcon("送麦时循环", Modifier.offset(x = (-8).dp))
                Text(tr("送麦时循环"), Modifier.weight(1f), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.Switch(checked = st.sfxLoop, onCheckedChange = { vm.setSfxLoop(it) })
            }
            // Also play through the speaker while sending sound (separate switches for sound packs and local audio)
            Row(verticalAlignment = Alignment.CenterVertically) {
                HelpIcon("送麦时外放", Modifier.offset(x = (-8).dp))
                Text(tr("送麦时外放"), Modifier.weight(1f), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.Switch(checked = if (fx) st.sfxMonFx else st.sfxMonLocal, onCheckedChange = { vm.setSfxMonitor(fx, it) })
            }
            Text(tr("送给对方的同时在本机播放（扬声器或当前耳机），音量跟随媒体音量。外放可能被麦克风收进去，建议戴耳机。"), fontSize = 12.sp, color = Summary)
            if (fx && !phrases) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(tr("制作音效包"), onClick = { open("mim3") }, enabled = st.sfxBusy.isEmpty(), modifier = Modifier.weight(1f))
                TextButton(if (st.sfxBusy.isNotEmpty()) st.sfxBusy else tr("导入音效包"), onClick = { fxPicker.launch(arrayOf("*/*")) },
                    enabled = st.sfxBusy.isEmpty(), modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (fx) TextButton(tr("添加音效"), onClick = { addPicker.launch(arrayOf("audio/*")) }, enabled = st.sfxBusy.isEmpty(), modifier = Modifier.weight(1f))
                else TextButton(if (st.sfxBusy.isNotEmpty()) st.sfxBusy else tr("导入本地音频"), onClick = { localPicker.launch(arrayOf("audio/*")) },
                    enabled = st.sfxBusy.isEmpty(), modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                TextButton(tr("全部停止"), onClick = { vm.stopPreview(); vm.stopSound() }, enabled = st.sfxPlaying != null || st.sfxPreview != null, modifier = Modifier.weight(1f))
            }
            Text(if (fx) tr("音效包为 .mim3 文件：「制作音效包」把手机里的音频打包成 .mim3，「导入音效包」导入别人分享的 .mim3；「添加音效」支持 mp3 等常见音频，可自选分组；每个分组标题右侧「导出音效包」可打包分享。")
                else tr("支持 mp3、m4a、wav、ogg、flac 等常见音频。"), fontSize = 12.sp, color = Summary)
        }
    }
}

/** Multi-select action bar: selected count / select all / rename (when 1 is selected) / delete / done */
@Composable
private fun SfxSelBar(vm: MainViewModel, st: UiState, sel: Set<String>, all: List<com.taocrypt.micmask.SoundBoard.Sound>) {
    var ask by remember { mutableStateOf(false) }
    val ids = all.filterNot { com.taocrypt.micmask.SoundBoard.isPreset(it) }.map { it.id }.toSet()
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("已选 {0} 个", sel.size), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(if (sel.containsAll(ids) && ids.isNotEmpty()) tr("全不选") else tr("全选"),
                    onClick = { vm.sfxSelSet(if (sel.containsAll(ids)) emptySet() else ids) }, modifier = Modifier.weight(1f))
                TextButton(tr("重命名"), enabled = sel.size == 1, onClick = { vm.sfxRename(sel.first()) }, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(tr("完成"), onClick = { vm.sfxSelEnd() }, modifier = Modifier.weight(1f))
                TextButton(tr("删除 {0}", sel.size), enabled = sel.isNotEmpty(), onClick = { ask = true }, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
    if (ask) WindowDialog(show = true, title = tr("删除 {0} 个音效", sel.size), summary = tr("删除后不能恢复。"), onDismissRequest = { ask = false }) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(tr("取消"), onClick = { ask = false }, modifier = Modifier.weight(1f))
            TextButton(tr("删除"), onClick = { vm.deleteSelectedSounds(); ask = false }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }
}

@Composable
private fun SoundTiles(vm: MainViewModel, st: UiState, list: List<com.taocrypt.micmask.SoundBoard.Sound>) {
    var edit by remember { mutableStateOf<com.taocrypt.micmask.SoundBoard.Sound?>(null) }
    val primary = MiuixTheme.colorScheme.primary
    val sel = st.sfxSel
    val tiles = list.map { s ->
        val d = s.durMs / 1000
        val prev = st.sfxPreview == s.id
        val send = st.sfxPlaying == s.id
        if (sel != null) {
            val on = s.id in sel
            Tile((if (on) "✓ " else "") + com.taocrypt.micmask.SoundBoard.label(s), on, sub = "%d:%02d".format(d / 60, d % 60), onLong = { vm.sfxSelToggle(s.id) }) { vm.sfxSelToggle(s.id) }
        } else
        Tile((if (prev) "▶ " else "") + com.taocrypt.micmask.SoundBoard.label(s), prev, sub = if (send) tr("送麦中") else "%d:%02d".format(d / 60, d % 60), onLong = { vm.sfxSelStart(s.id) },
            action = {
                val fav = s.info?.fav == true
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (fav) "★" else "☆", Modifier.clip(RoundedCornerShape(10.dp)).clickable { vm.setSoundInfo(s, (s.info ?: com.taocrypt.micmask.RecInfo()).copy(fav = !fav)) }.padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 14.sp, color = if (prev) MiuixTheme.colorScheme.onPrimary else primary)
                    Text(if (send) tr("■ 停止") else tr("送麦"), Modifier.clip(RoundedCornerShape(10.dp))
                        .background(if (send) Color(0xFFE5484D) else primary.copy(alpha = 0.15f))
                        .clickable { vm.playSound(s.id) }.padding(horizontal = 10.dp, vertical = 4.dp),
                        fontSize = 12.sp, color = if (send) Color.White else if (prev) MiuixTheme.colorScheme.onPrimary else primary)
                }
            }) { vm.previewSound(s.id) }
    }
    TileGroup(tiles, st.gridLayout)
    if (sel == null && (st.gridLayout || list.isNotEmpty())) Text(tr("长按进入多选（删除、重命名）"), Modifier.padding(horizontal = 24.dp), fontSize = 11.sp, color = Summary)
    LaunchedEffect(st.sfxRename) { st.sfxRename?.let { id -> list.firstOrNull { it.id == id }?.let { edit = it; vm.sfxRenameDone() } } }
    edit?.let { s ->
        var text by remember(s.id) { mutableStateOf(s.name) }
        WindowDialog(show = true, title = tr("编辑素材"), onDismissRequest = { edit = null }) {
            Column {
                TextField(value = text, onValueChange = { text = it.take(40) }, label = tr("名称"), singleLine = true)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("取消"), onClick = { edit = null }, modifier = Modifier.weight(1f))
                    TextButton(tr("保存"), onClick = { vm.renameSound(s, text); edit = null }, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Settings

/** Floating window appearance: ball size / opacity, control window size / opacity (the floating window listens for config changes and rebuilds immediately) */
@Composable
private fun FloatLookSettings() {
    val ctx = LocalContext.current
    val sp = remember { com.taocrypt.micmask.Prefs.main(ctx) }
    var ball by remember { mutableStateOf(sp.getInt("lf_ball_dp", 45).toFloat()) }
    var ballA by remember { mutableStateOf(sp.getFloat("lf_ball_alpha", 0.9f)) }
    var scale by remember { mutableStateOf(sp.getFloat("lf_panel_scale", 0.85f)) }
    var panelA by remember { mutableStateOf(sp.getFloat("lf_panel_alpha", 1f)) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        @Composable fun row(help: String, v: String, value: Float, range: ClosedFloatingPointRange<Float>, on: (Float) -> Unit, done: () -> Unit) {
            ControlHead(help, v, Modifier.padding(top = 6.dp))
            Slider(value = value, onValueChange = on, valueRange = range, onValueChangeFinished = done)
        }
        row(help = "悬浮球大小", "${ball.roundToInt()} dp", ball, 32f..80f, { ball = it.roundToInt().toFloat() }) { sp.edit().putInt("lf_ball_dp", ball.roundToInt()).apply() }
        row(help = "悬浮球不透明度", "${(ballA * 100).roundToInt()}%", ballA, 0.2f..1f, { ballA = (it * 20).roundToInt() / 20f }) { sp.edit().putFloat("lf_ball_alpha", ballA).apply() }
        row(help = "控制窗内容缩放", "${(scale * 100).roundToInt()}%", scale, 0.7f..1.5f, { scale = (it * 20).roundToInt() / 20f }) { sp.edit().putFloat("lf_panel_scale", scale).apply() }
        row(help = "控制窗不透明度", "${(panelA * 100).roundToInt()}%", panelA, 0.3f..1f, { panelA = (it * 20).roundToInt() / 20f }) { sp.edit().putFloat("lf_panel_alpha", panelA).apply() }
        var ah by remember { mutableStateOf(sp.getBoolean("lf_autohide", true)) }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            HelpIcon("收起后自动贴边半隐藏", Modifier.offset(x = (-8).dp))
            Column(Modifier.weight(1f)) { Text(tr("收起后自动贴边半隐藏"), fontSize = 14.sp); Text(tr("3 秒不操作，悬浮球缩进屏幕边缘一半"), fontSize = 12.sp, color = Summary) }
            Switch(checked = ah, onCheckedChange = { ah = it; sp.edit().putBoolean("lf_autohide", it).apply() })
        }
        Text(tr("点模式按钮启动，再点一次停止；拖动悬浮球可贴边。控制窗右下角「⤡」长按后拖动，可自由调宽和高；双击「⤡」恢复默认大小。"), fontSize = 12.sp, color = Summary, modifier = Modifier.padding(vertical = 6.dp))
        Text(tr("恢复默认"), Modifier.clip(RoundedCornerShape(8.dp)).clickable {
            // Written in one go so the floating window rebuilds only once; window width and height are restored too
            sp.edit().remove("lf_ball_dp").remove("lf_ball_alpha").remove("lf_panel_scale").remove("lf_panel_alpha")
                .remove("lf_autohide").remove("lf_panel_w").remove("lf_panel_h").apply()
            ball = 45f; ballA = 0.9f; scale = 0.85f; panelA = 1f; ah = true
        }.padding(vertical = 4.dp), fontSize = 14.sp, color = MiuixTheme.colorScheme.primary)
    }
}

/** Collapsible group title (borrowed from mobile-rvc): when collapsed, a summary of the current value is shown next to the title; the collapsed state is stored in ui prefs fold_<key> */
@Composable
internal fun FoldTitle(key: String, title: String, summary: String, folded: Boolean, help: String? = null, onToggle: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth().clickable {
            val f = !folded; ctx.getSharedPreferences("ui", 0).edit().putBoolean("fold_$key", f).apply(); onToggle(f)
        }.padding(start = 12.dp, end = 20.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (folded) "▸" else "▾", Modifier.width(16.dp), fontSize = 14.sp, color = Summary)
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Summary)
        if (folded && summary.isNotEmpty()) Text(summary, Modifier.weight(1f).padding(start = 10.dp), fontSize = 12.sp, color = Summary,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        else Spacer(Modifier.weight(1f))
        if (help != null) HelpIcon(help, title = title)
    }
}

@Composable
internal fun rememberFold(key: String, default: Boolean = false): androidx.compose.runtime.MutableState<Boolean> {
    val ctx = LocalContext.current
    return remember { mutableStateOf(ctx.getSharedPreferences("ui", 0).getBoolean("fold_$key", default)) }
}

/**
 * Settings page "Voiceprint": a dropdown to choose Off / Voiceprint gate (CAM++) / Voice focus (Alkove), mutually exclusive, default off. The gate applies only to AI real-time voice changing, focus to every mode and to record-then-play.
 * Gate: enroll a voiceprint (about 10 seconds), threshold, delete; Focus: Timbre learns a voiceprint (about 8 seconds), delete; when not registered it runs on the nearest human voice.
 */
@Composable
private fun VoiceprintCard(vm: MainViewModel, st: UiState, mode: Int, setMode: (Int) -> Unit) {
    val prog by vm.vpProgress.collectAsStateWithLifecycle()
    var gen by remember { mutableIntStateOf(0) }
    val data = remember(gen) { vm.vpData() }
    val model = remember(gen, prog) { vm.vpModelReady() }
    val fTime = remember(gen) { vm.focusPrintTime() }
    val fModel = remember(gen, prog) { vm.focusModelsReady() }
    var thr by remember { mutableFloatStateOf(vm.vpThr()) }
    var permFor by remember { mutableIntStateOf(1) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) vm.toast(tr("需要麦克风权限才能录音"))
        else if (permFor == 2) vm.focusEnroll { gen++ } else vm.vpEnroll { gen++ }
    }
    val busy = prog != null
    val fmt = { t: Long -> java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(t)) }
    WindowDropdownPreference(items = listOf(tr("关"), tr("声纹门限"), tr("声纹聚焦（Alkove）")), selectedIndex = mode, title = tr("声纹模式"), help = "声纹模式",
        summary = when (mode) {
            1 -> when {
                data == null -> tr("未录入声纹，录入后生效。像你本人的声音正常变声，旁人说话变声后压低 20 dB（AI 实时变声）")
                !model -> tr("打开时会下载声纹模型（约 27 MB）")
                else -> tr("像你本人的声音正常变声，旁人说话变声后压低 20 dB（AI 实时变声）。叠加在静音门限之后")
            }
            2 -> when {
                !fModel -> tr("选择时会下载声纹聚焦模型（约 4.5 MB）")
                fTime == null -> tr("未注册声纹：按就近人声运行，保留离麦克风最近、最响的人声。注册后只保留你的声音。所有模式都有效")
                else -> tr("只保留你的声音，先去掉旁人说话和背景声再变声。所有模式都有效")
            }
            else -> tr("默认关闭。声纹门限（仅 AI 变声）：不像你的声音压低 20 dB；声纹聚焦（所有模式）：从混杂的声音里只留下你的声音再变声")
        },
        enabled = !busy,
        onSelectedIndexChange = { m -> if (m != mode) vm.setVpMode(m) { r -> setMode(r); gen++ } })
    if (busy && mode == 0) Text(prog ?: "", Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 12.sp, color = Summary)
    if (mode == 1) {
        // 2.1.1-alpha.6: enrollment is also possible during voice changing, via the real-time chain (same recording source / device / system processing as scoring, so the score is more accurate); when not changing voice it still records with the built-in mic inside the app
        ArrowPreference(help = "录入声纹", title = if (data == null) tr("录入声纹") else tr("重新录入声纹"),
            summary = prog ?: when {
                data == null && st.liveOn -> tr("变声中录入（推荐）：用平常的音量连续说约 {0} 秒，直接取实时链路的声音", com.taocrypt.micmask.Voiceprint.ENROLL_S)
                data == null -> tr("在安静环境用平常的音量连续说约 {0} 秒。建议开着变声录入，分数更准", com.taocrypt.micmask.Voiceprint.ENROLL_S)
                data.source == com.taocrypt.micmask.Voiceprint.SRC_LIVE -> tr("已录入（变声中） · {0}", fmt(data.time))
                else -> tr("已录入（未变声时） · {0}。开着变声重新录入，分数更准", fmt(data.time))
            },
            onClick = {
                if (busy) vm.vpCancelEnroll()
                else if (!vm.hasMicPermission()) { permFor = 1; perm.launch(android.Manifest.permission.RECORD_AUDIO) }
                else vm.vpEnroll { gen++ }
            })
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            ControlHead("放行阈值", tr("放行 {0} / 压低 {1}", "%.2f".format(thr), "%.2f".format(com.taocrypt.micmask.VpDecision.thresholds(thr).second)))
            Slider(value = thr, onValueChange = { thr = (it * 20).roundToInt() / 20f; vm.setVpThr(thr) }, valueRange = 0.1f..0.7f, steps = 11,
                onValueChangeFinished = { vm.commitAiTune() })
            Text(tr("相似度（近两次平均）高于放行阈值判为本人；低于压低阈值（放行 − 0.07）判为旁人，变声后的声音压低 20 dB；两者之间保持上一判定，本人说完再放行 0.7 秒。本人的字被压低就调低，旁人声音漏进来就调高。默认 {0}", "%.2f".format(com.taocrypt.micmask.SpeakerGate.DEFAULT_THR)), fontSize = 12.sp, color = Summary)
            // after-211: suggest a threshold from the similarity measured when the enrolled person speaks, one-tap apply; never changed automatically
            if (data != null) VpSuggestRow(vm, st, gen, thr) { thr = it }
        }
        if (data != null && !busy) ArrowPreference(title = tr("删除声纹"), help = "删除声纹", summary = tr("删除录入的声纹并关闭声纹门限"),
            onClick = { vm.vpDelete(); setMode(0); gen++ })
    }
    if (mode == 2) {
        ArrowPreference(help = "注册声纹（Alkove）", title = if (fTime == null) tr("注册声纹（Alkove）") else tr("重新注册声纹（Alkove）"),
            summary = prog ?: if (fTime == null) tr("可选。在安静环境用平常的音量连续说约 {0} 秒，学够自动结束", com.taocrypt.micmask.AlkoveStore.ENROLL_S)
                else tr("已注册 · {0}", fmt(fTime)),
            enabled = !st.liveOn,
            onClick = {
                if (busy) vm.vpCancelEnroll()
                else if (!vm.hasMicPermission()) { permFor = 2; perm.launch(android.Manifest.permission.RECORD_AUDIO) }
                else vm.focusEnroll { gen++ }
            })
        if (st.liveOn) Text(tr("变声中不能录入，先关闭变声"), Modifier.padding(horizontal = 16.dp), fontSize = 12.sp, color = Summary)
        if (fTime != null && !busy) ArrowPreference(title = tr("删除声纹（Alkove）"), help = "删除声纹（Alkove）", summary = tr("删除后按就近人声运行"),
            onClick = { vm.focusDelete(); gen++ })
    }
}

/** Voiceprint gate suggested threshold (after-211): during voice changing, every 5 seconds fetch from the injection process the similarity of the enrolled person's speech, and once enough is collected show the suggested value and "Apply" */
@Composable
private fun VpSuggestRow(vm: MainViewModel, st: UiState, gen: Int, thr: Float, apply: (Float) -> Unit) {
    var sug by remember(gen) { mutableStateOf(vm.vpSuggestion(refresh = false)) }
    LaunchedEffect(gen, st.liveOn) {
        while (st.liveOn) {
            sug = withContext(Dispatchers.IO) { vm.vpSuggestion(refresh = true) }
            kotlinx.coroutines.delay(5000)
        }
    }
    val s = sug
    Column(Modifier.padding(top = 8.dp)) {
        if (s == null) {
            if (st.liveOn) Text(tr("建议阈值：开着声纹门限正常说话，攒够 {0} 次你本人语音的相似度后在这里给出", com.taocrypt.micmask.VpSuggest.MIN_SAMPLES), fontSize = 12.sp, color = Summary)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("建议放行阈值 {0}", "%.2f".format(s.thr)), Modifier.weight(1f), fontSize = 14.sp)
            if (kotlin.math.abs(s.thr - thr) >= 0.001f)
                top.yukonga.miuix.kmp.basic.TextButton(tr("采用"), onClick = { apply(s.thr); vm.vpApplySuggestion(s.thr) })
            else Text(tr("已采用"), color = Summary)
        }
        Text(tr("根据录入后你本人说话时实测的 {0} 次相似度（低分位 {1}、中位 {2}）减去余量 {3} 得出，范围 {4}–{5}；只在你点「采用」时修改。录入后这段时间旁人说话多的话，建议值会偏低",
            s.n, "%.2f".format(s.low), "%.2f".format(s.median), "%.2f".format(com.taocrypt.micmask.VpSuggest.MARGIN),
            "%.2f".format(com.taocrypt.micmask.VpSuggest.LO), "%.2f".format(com.taocrypt.micmask.VpSuggest.HI)), fontSize = 12.sp, color = Summary)
        if (s.clamp < 0) Text(tr("你本人的相似度偏低，建议值已到下限：建议在平时使用的环境里开着变声重新录入声纹"), fontSize = 12.sp, color = Summary)
    }
}

private fun LazyListScope.settingsPage(vm: MainViewModel, st: UiState, open: (String) -> Unit) {
    item {
        var f by rememberFold("voice")
        val sum = listOf(if (vm.scopeAuto()) tr("自动识别") else tr("手动 {0} 个", vm.whitelist().size),
            if (st.liveAec) tr("降噪开") else tr("降噪关"), if (st.liveMonitor) tr("耳返开") else tr("耳返关"),
            if (st.liveFloat) tr("悬浮窗开") else tr("悬浮窗关")).joinToString(" · ")
        Column {
        FoldTitle("voice", tr("变声设置"), sum, f, help = "变声设置") { f = it }
        if (!f) Card(Modifier.fillMaxWidth().padding(PagePad)) {
            val n = vm.whitelist().size
            var auto by remember { mutableStateOf(vm.scopeAuto()) }
            WindowDropdownPreference(items = listOf(tr("自动识别"), tr("手动选择")), selectedIndex = if (auto) 0 else 1, title = tr("生效范围"), help = "生效范围",
                summary = if (st.liveOn) tr("变声中不可修改，先关闭变声") else if (auto) tr("任何应用开始录音都会变声，不用选应用") else tr("只对下面选中的目标应用变声"),
                enabled = !st.liveOn, onSelectedIndexChange = { auto = it == 0; vm.setScopeAuto(auto) })
            if (!auto) ArrowPreference(title = tr("目标应用"), help = "目标应用", summary = if (st.liveOn) tr("变声中不可修改，先关闭变声") else if (n == 0) tr("未选择，只做本机试听") else tr("已选 {0} 个应用", n),
                enabled = !st.liveOn, onClick = { if (st.liveOn) vm.toast(tr("请先关闭变声，再修改目标应用")) else open("whitelist") })
            var mic by remember(vm.aiResetGen.intValue) { mutableIntStateOf(vm.aiMic()) }
            val micCtx = LocalContext.current
            // phone15: "Bluetooth headset" needs BLUETOOTH_CONNECT (API 31+): requested on selection, no switch if denied
            // 2.1.4-alpha.2 B1: the first time "Bluetooth headset" is chosen, show an explanation once (Bluetooth mic = call mode, video / music turn mono)
            var btHint by remember { mutableStateOf(false) }
            val btPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
                if (ok) { mic = 3; vm.setAiMic(3); if (!vm.btMicHintSeen()) btHint = true }
                else android.widget.Toast.makeText(micCtx, tr("没有蓝牙权限，无法使用蓝牙耳机麦克风"), android.widget.Toast.LENGTH_LONG).show()
            }
            WindowDropdownPreference(items = listOf(tr("自动"), tr("机身麦"), tr("耳机麦"), tr("蓝牙耳机")), selectedIndex = mic, title = tr("输入通道"), help = "输入通道",
                summary = when (mic) {
                    1 -> tr("始终使用机身麦克风"); 2 -> tr("使用耳机麦克风，未连接时用机身")
                    3 -> tr("使用蓝牙耳机麦克风（通话音质，约 16 kHz），断开时自动回退") + vm.btInputNames().let { if (it.isEmpty()) tr("（当前未连接）") else "（$it）" } +
                        tr("。期间耳机处于通话模式，播放的视频 / 音乐会变成单声道、音质下降，建议用机身麦")
                    else -> tr("连接耳机时自动使用耳机麦克风")
                },
                onSelectedIndexChange = {
                    if (it == 3 && !vm.btConnectGranted()) btPerm.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
                    else { mic = it; vm.setAiMic(it); if (it == 3 && !vm.btMicHintSeen()) btHint = true }
                })
            if (mic == 3) {
                var lazy by remember { mutableStateOf(vm.btLazy()) }
                SwitchPreference(checked = lazy, onCheckedChange = { lazy = it; vm.setBtLazy(it) }, title = tr("按需占用"), help = "按需占用",
                    summary = if (lazy) tr("已开：目标应用停止录音 3 秒后释放蓝牙通话链路，视频 / 音乐恢复立体声；开麦时先用机身麦顶上，约 0.5–1.5 秒后切到蓝牙麦")
                    else tr("已关：变声期间一直占用蓝牙通话链路（开头不会混入机身麦，但视频 / 音乐一直是单声道）"))
            }
            if (btHint) WindowDialog(show = true, title = tr("蓝牙耳机麦克风"), onDismissRequest = { btHint = false; vm.setBtMicHintSeen() }) {
                Text(tr("用蓝牙耳机的麦克风时，系统会让耳机进入通话模式：期间播放的视频、音乐会变成单声道，音质也明显下降（只有约 16 kHz）。这是蓝牙通话协议的限制，不是 MicMask 的问题。"), fontSize = 14.sp)
                Text(tr("建议：输入通道用机身麦，耳机只用来听。一定要用蓝牙麦时，可打开下面的「按需占用」，只在目标应用录音时占用通话链路。"), fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(top = 8.dp))
                TextButton(tr("改用机身麦"), onClick = { btHint = false; vm.setBtMicHintSeen(); mic = 1; vm.setAiMic(1) },
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                TextButton(tr("知道了"), onClick = { btHint = false; vm.setBtMicHintSeen() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    colors = ButtonDefaults.textButtonColorsPrimary())
            }
            SwitchPreference(checked = st.liveAec, onCheckedChange = { if (it != st.liveAec) vm.toggleLiveAecAnywhere() }, title = tr("降噪模式"), help = "降噪模式",
                summary = (if (st.liveAec) tr("已开：回声消除 + 降噪") else tr("已关：原始麦克风，音质优先")) + if (st.liveOn) tr("（切换会重启变声）") else "")
            var aecOn by remember { mutableStateOf(vm.aecMode() != 0) }
            SwitchPreference(checked = aecOn, onCheckedChange = { aecOn = it; vm.setAecMode(if (it) 1 else 0) }, title = tr("回声消除"), help = "回声消除",
                summary = if (aecOn) tr("实验功能，已开：消除耳返/录制预览外放进麦克风的回声；通话录音源的系统回声消除确实生效时、或耳返关闭时自动旁路。消不掉 QQ 等应用外放出来的对方声音，外放请戴耳机") else tr("实验功能，默认关闭。外放耳返时可打开试试"))
            SwitchPreference(checked = st.liveMonitor, onCheckedChange = { vm.requestLiveMonitor(it) }, title = tr("实时耳返"), help = "实时耳返",
                summary = tr("变声后的声音送到耳机"))
            SwitchPreference(checked = st.liveMuted, onCheckedChange = { if (it != st.liveMuted) vm.togglePanicMute() }, title = tr("紧急静音"), help = "紧急静音",
                summary = tr("关掉手机麦克风，只发送静音。对所有应用有效，包括电话，直到你关掉；悬浮窗也有「静音」按钮"))
            var cr by remember { mutableStateOf(vm.callRecycle()) }
            SwitchPreference(checked = cr, onCheckedChange = { cr = it; vm.setCallRecycle(it) }, title = tr("通话接管"), help = "通话接管",
                summary = tr("通话开始后对方无声时，自动重新接管"))
            var rc by remember { mutableStateOf(vm.recCompat()) }
            SwitchPreference(checked = rc, onCheckedChange = { rc = it; vm.setRecCompat(it) }, title = tr("兼容录音"), help = "兼容录音",
                summary = tr("录音失败时自动启用，打开则始终使用"))
            SwitchPreference(checked = st.liveFloat, onCheckedChange = { vm.setLiveFloat(it) }, title = tr("悬浮窗开关"), help = "悬浮窗开关",
                summary = tr("单击展开 · 双击打开 App · 长按关闭"))
            if (st.liveFloat) FloatLookSettings()
        }
        }
    }
    micItems(vm, st)
    flowItems(vm, st)
    item(key = "outfilter") {
        var f by rememberFold("outfilter", true)
        val prof = com.taocrypt.micmask.inject.OutFilter.PROFILES
        val sel = prof.indexOfFirst { it.second.first == st.outHp && it.second.second == st.outLp }
        Column {
            FoldTitle("outfilter", tr("输出滤波"), (if (sel == 0 && st.outNotch.isEmpty() && st.outFmt.all) tr("关") else outFilterText(st) + (if (sel != 0 && (st.outCut || st.outNotch.isNotEmpty() || !st.outFmt.all)) " · " + tr("彻底去除") else "")) + (if (st.outHum) " · " + tr("去除嗡声") else ""), f, help = "输出滤波") { f = it }
            if (!f) Card(Modifier.fillMaxWidth().padding(PagePad)) {
                SwitchPreference(checked = st.outHum, onCheckedChange = { vm.setOutHum(it) }, title = tr("去除电源嗡声"), help = "去除电源嗡声",
                    summary = tr("电网嗡声的微小频率漂移会被记录，可用来推断录音的时间和大致地点"))
                WindowDropdownPreference(items = prof.map { tr(it.first) } + tr("自定义"), selectedIndex = if (sel < 0) prof.size else sel, title = tr("频带"), help = "输出频带",
                    summary = tr("最后一道处理，对所有模式（普通、AI、声卡、语音转写）和音效都生效。"),
                    onSelectedIndexChange = { i -> prof.getOrNull(i)?.second?.let { (h, l) -> vm.setOutFilter(h, l) } })
                SwitchPreference(checked = st.outCut || st.outNotch.isNotEmpty() || !st.outFmt.all, enabled = st.outNotch.isEmpty() && st.outFmt.all, onCheckedChange = { vm.setOutCut(it) }, title = tr("彻底去除频带外的声音"), help = "彻底去除频带外的声音",   // a notch or a formant choice always removes both
                    summary = tr("频带外的声音完全消失，而不只是变小；延迟增加约 40 毫秒"))
                var notch by remember { mutableStateOf<Int?>(null) }   // which one is being edited; the list's size = a new one
                st.outNotch.forEachIndexed { i, n -> ArrowPreference(title = tr("陷波") + " " + notchText(n), help = "陷波", summary = tr("点按修改或删除"), onClick = { notch = i }) }
                if (st.outNotch.size < FxChain.NOTCHES) ArrowPreference(title = tr("＋ 添加陷波"), help = "陷波",
                    summary = tr("在频带里彻底去掉一个频率或一段频率；延迟共约 80 毫秒"), onClick = { notch = st.outNotch.size })
                var range by remember { mutableStateOf<Int?>(null) }   // the formant whose range is being edited
                val fm = st.outFmt
                for (i in 0..3) { val on = fm.on(i)
                    SwitchPreference(checked = on, enabled = !on || fm.off or (1 shl i) != 15, onCheckedChange = { vm.setOutFormants(fm.copy(off = fm.off xor (1 shl i))) }, title = tr("让 {0} 通过", FMT[i]), help = "只保留选中的共振峰",   // the last one stays on
                        summary = when (i) { 0 -> tr("张嘴程度；声音的大部分力量和音高都在这里"); 1 -> tr("舌位；和 F1 一起决定元音"); 2 -> tr("唇形和喉部；个人音色"); else -> tr("F3 以上的所有声音，包括 s、f 这类辅音") })
                    ArrowPreference(title = tr("{0} 的范围", FMT[i]), help = "共振峰范围", onClick = { range = i },
                        summary = if (fm.own[i] == OutFilter.Formants.AUTO) tr("自动：跟随你的声音") else notchText(fm.own[i]) + if (on) "" else " · " + tr("彻底去除")) }
                range?.let { i -> fun own(r: Pair<Float, Float>) = vm.setOutFormants(fm.copy(own = fm.own.mapIndexed { k, o -> if (k == i) r else o }))
                    val auto = OutFilter.Formants.AUTO
                    NotchDialog(fm.own[i].takeIf { it != auto }, { range = null }, if (fm.own[i] != auto) ({ own(auto) }) else null, FMT[i]) { own(it) } }
                if ((st.outNotch.isNotEmpty() || !fm.all) && OutFilter.left(st.outHp, st.outLp, st.outNotch + fm.holes(DoubleArray(4) { micmask.core.FormantEnvShifter.DEF_HZ[it].toDouble() })) < 100f)
                    Text(tr("剩下的声音太少，对方可能什么都听不到"), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 13.sp, color = MiuixTheme.colorScheme.error)
                notch?.let { i -> NotchDialog(st.outNotch.getOrNull(i), { notch = null }, if (i < st.outNotch.size) ({ vm.setOutNotches(st.outNotch.filterIndexed { k, _ -> k != i }) }) else null) { n ->
                    vm.setOutNotches(st.outNotch.filterIndexed { k, _ -> k != i } + n) } }
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    // log sliders, like the other frequency controls
                    fun toN(v: Float, lo: Float, hi: Float) = (kotlin.math.ln(v / lo) / kotlin.math.ln(hi / lo)).coerceIn(0f, 1f)
                    fun fromN(n: Float, lo: Float, hi: Float) = lo * kotlin.math.exp(n * kotlin.math.ln(hi / lo))
                    ControlHead("输出低切（高通）", if (st.outHp <= 25f) tr("关") else "${st.outHp.toInt()} Hz")
                    Slider(value = toN(st.outHp, 20f, 2000f), onValueChange = { vm.setOutFilter(snapTo(fromN(it, 20f, 2000f), 10f).let { v -> if (v < 25f) 20f else v }, st.outLp) })
                    ControlHead("输出高切（低通）", if (st.outLp >= 19900f) tr("关") else "${st.outLp.toInt()} Hz")
                    Slider(value = toN(st.outLp, 1000f, 20000f), onValueChange = { vm.setOutFilter(st.outHp, snapTo(fromN(it, 1000f, 20000f), 100f).let { v -> if (v > 19900f) 20000f else v }) })
                }
            }
        }
    }
    item(key = "outloud") {
        var f by rememberFold("outloud", true)
        Column {
            FoldTitle("outloud", tr("输出音量"), outLoudText(st).ifEmpty { tr("关") }, f, help = "输出音量") { f = it }
            if (!f) Card(Modifier.fillMaxWidth().padding(PagePad)) {
                WindowDropdownPreference(items = OutFilter.MAX_DB.map { best(if (it == 0f) tr("关") else "${it.toInt()} dB", it == OutFilter.BEST_MAX) }, selectedIndex = OutFilter.MAX_DB.indexOf(st.outMax).coerceAtLeast(0),
                    title = tr("最大输出音量"), help = "最大输出音量", summary = tr("发出的声音永远不会比这更响；更轻的声音不变"), onSelectedIndexChange = { vm.setOutLoud(max = OutFilter.MAX_DB[it]) })
                WindowDropdownPreference(items = listOf(tr("关"), tr("轻度"), best(tr("强力"), true)), selectedIndex = st.outNorm,
                    title = tr("音量标准化"), help = "音量标准化", summary = tr("小声和大声说话听起来一样响"), onSelectedIndexChange = { vm.setOutLoud(norm = it) })
                WindowDropdownPreference(items = OutFilter.COMPS.map { best(if (it == 0f) tr("关") else "${Math.round(it * 100)}%", it == 1f) }, selectedIndex = OutFilter.COMPS.indexOf(st.outComp).coerceAtLeast(0),
                    title = tr("输出压缩"), help = "输出压缩", summary = tr("压平每个词里的轻重变化"), onSelectedIndexChange = { vm.setOutLoud(comp = OutFilter.COMPS[it]) })
            }
        }
    }
    item(key = "recfmt") {
        var f by rememberFold("recfmt", true)
        var r by remember { mutableStateOf(vm.recFormat()) }
        fun set(n: RecFormat) { r = n; vm.setRecFormat(n) }
        val wavKbps = r.rate * r.bits / 1000
        Column {
            FoldTitle("recfmt", tr("录音质量和位深"), tr("{0} Hz · {1} 位 · {2} kbps", r.rate, r.bits, wavKbps) + if (st.outBits == 8) " · " + tr("实时 8 位") else "", f, help = "录音质量") { f = it }
            if (!f) Card(Modifier.fillMaxWidth().padding(PagePad)) {
                WindowDropdownPreference(items = listOf(tr("标准"), tr("通话（降噪最强）"), tr("语音识别"), tr("原始（不处理）")), selectedIndex = r.source, title = tr("录音来源"), help = "录音来源",
                    summary = tr("录音里有沙沙声时，选「通话」；「原始」噪声最多。"), onSelectedIndexChange = { set(r.copy(source = it)) })
                WindowDropdownPreference(items = RecFormat.RATES.map { "$it Hz" }, selectedIndex = RecFormat.RATES.indexOf(r.rate), title = tr("采样率"), help = "采样率",
                    summary = tr("只影响录音；实时变声固定 48000 Hz。"), onSelectedIndexChange = { set(r.copy(rate = RecFormat.RATES[it])) })
                WindowDropdownPreference(items = listOf(tr("8 位"), tr("16 位"), tr("24 位"), tr("32 位浮点")), selectedIndex = RecFormat.BITS.indexOf(r.bits), title = tr("位深"), help = "位深",
                    summary = tr("录音和保存的 AI 结果（WAV）。当前录音码率 {0} kbps。", wavKbps), onSelectedIndexChange = { set(r.copy(bits = RecFormat.BITS[it])) })
                WindowDropdownPreference(items = listOf(tr("8 位"), tr("16 位")), selectedIndex = if (st.outBits == 8) 0 else 1, title = tr("实时输出位深"), help = "实时输出位深",
                    summary = tr("实时变声时对方听到的声音；手机最多只能送出 16 位"), onSelectedIndexChange = { vm.setOutBits(if (it == 0) 8 else 16) })
                WindowDropdownPreference(items = RecFormat.KBPS.map { "$it kbps" }, selectedIndex = RecFormat.KBPS.indexOf(r.m4aKbps), title = tr("M4A 码率"), help = "M4A 码率",
                    summary = tr("导出为 M4A 时使用。"), onSelectedIndexChange = { set(r.copy(m4aKbps = RecFormat.KBPS[it])) })
            }
        }
    }
    item {
        var f by rememberFold("vp")
        var mode by remember { mutableIntStateOf(vm.vpMode()) }
        Column {
            FoldTitle("vp", tr("声纹识别"), when (mode) { 1 -> tr("声纹门限"); 2 -> tr("声纹聚焦"); else -> tr("已关") }, f, help = "声纹模式") { f = it }
            if (!f) Card(Modifier.fillMaxWidth().padding(PagePad)) { VoiceprintCard(vm, st, mode) { mode = it } }
        }
    }
    item {
        var f by rememberFold("mode")
        Column {
            FoldTitle("mode", tr("运行模式"), (if (st.cable) tr("音频线") else if (st.privMode) tr("系统权限实时") else if (st.speakerMode) tr("普通模式（录播）") else tr("Shizuku 实时")) +
                (if (st.zygMode && st.zygAvail && st.zygTargets.isNotEmpty()) tr(" · 进程内供音") else ""), f, help = "运行模式") { f = it }
            if (!f) PermModeCard(vm, st, open)
        }
    }
    item { SmallTitle(tr("隐私")) }
    item {
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            SwitchPreference(checked = st.ptt, onCheckedChange = { vm.setPtt(it) }, title = tr("按住说话"), help = "按住说话",
                summary = tr("只有按住按钮时对方才听得到你。按钮在变声页和悬浮窗里，所有实时模式都能用"))
            if (st.ptt) {
                val ctx = LocalContext.current
                WindowDropdownPreference(items = listOf(tr("只用屏幕按钮"), tr("音量减"), tr("音量加"), tr("有线耳机按键")), selectedIndex = st.pttKey, title = tr("实体按键"), help = "实体按键",
                    summary = tr("在其他应用里也能按住说话；按住时音量不变"), onSelectedIndexChange = { vm.setPttKey(it) })
                if (st.pttKey != 0 && !st.pttKeyOk) ArrowPreference(title = tr("允许使用按键"), help = "实体按键", summary = tr("还没有开启：在系统的无障碍设置里打开「MicMask 按键说话」"),
                    onClick = { runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } })
            }
            SwitchPreference(checked = st.bleepSounds, onCheckedChange = { vm.setBleep(sounds = it) }, title = tr("去掉笑声、咳嗽和叹气"), help = "去掉笑声、咳嗽和叹气",
                summary = tr("对方听到的是静音。声音会晚 {0} 秒", "%.1f".format(com.taocrypt.micmask.speech.Bleeper.DELAY_S)))
            SwitchPreference(checked = st.bleepOn, onCheckedChange = { vm.setBleep(on = it) }, title = tr("屏蔽词"), help = "屏蔽词",
                summary = tr("说到这些词时，对方只听到哔声。声音会晚 {0} 秒", "%.1f".format(com.taocrypt.micmask.speech.Bleeper.DELAY_S)))
            if (st.bleepOn) {
                val bad = com.taocrypt.micmask.speech.WordPieces.unknown(st.bleepWords)
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    TextField(value = st.bleepWords, onValueChange = { vm.setBleep(words = it) }, label = tr("每行一个词，只支持英文字母"), modifier = Modifier.fillMaxWidth())
                    if (bad.isNotEmpty()) Text(tr("听不出这些词，不会屏蔽：{0}", bad.joinToString(", ")), Modifier.padding(top = 6.dp), fontSize = 12.sp, color = MiuixTheme.colorScheme.error)
                    Text(tr("不是每次都能听出来：别指望它挡住绝不能说出去的内容"), Modifier.padding(top = 6.dp), fontSize = 12.sp, color = Summary)
                }
                SwitchPreference(checked = st.bleepTone, onCheckedChange = { vm.setBleep(tone = it) }, title = tr("用哔声代替"), help = "用哔声代替", summary = tr("关：静音。AI 变声里总是静音"))
            }
            SwitchPreference(checked = st.appLock, onCheckedChange = { vm.setAppLock(it) }, title = tr("应用锁"), help = "应用锁",
                summary = if (st.appLock && !com.taocrypt.micmask.AppLock.possible(LocalContext.current)) tr("没有生效：手机没有设置锁屏") else tr("打开 MicMask 时要输入手机的锁屏密码或指纹；也会挡住截屏"))
            if (!st.appLock) SwitchPreference(checked = st.secureScreen, onCheckedChange = { vm.setSecureScreen(it) }, title = tr("禁止截屏"), help = "禁止截屏",
                summary = tr("截屏、录屏和最近任务里都看不到 MicMask 的画面"))
            SwitchPreference(checked = st.maxPriv, onCheckedChange = { vm.setMaxPrivacy(it) }, title = tr("最大隐私"), help = "最大隐私",
                summary = tr("一次打开所有防识别功能：不可还原、情绪遮蔽、每次随机嗓音、隐藏麦克风、去除背景声、呼吸声和嗡声、打乱停顿、遮蔽重复的声音特征"))
            SwitchPreference(checked = st.maskRedundant, onCheckedChange = { vm.setMaskRedundant(it) }, title = tr("遮蔽重复的声音特征"), help = "遮蔽重复的声音特征",
                summary = tr("换了音色后仍会暴露你的特征：语调、音量、力度、发音时长、声带和元音习惯。「最大隐私」已包含"))
            SwitchPreference(checked = st.hideSpeech, onCheckedChange = { vm.setHideSpeech(it) }, title = tr("躲开语音分析"), help = "躲开语音分析",
                summary = tr("一次打开所有针对情绪、语调、重音、音量、呼吸、「嗯」和节奏的保护"))
            SwitchPreference(checked = st.pauseShuffle, onCheckedChange = { vm.setPauseShuffle(it) }, title = tr("打乱停顿节奏"), help = "打乱停顿节奏",
                summary = tr("普通、声卡和 AI 变声：每次停顿随机变长或变短（最多 0.25 秒），让你的说话节奏认不出来；会多一点延迟"))
            var askWipe by remember { mutableStateOf(false) }
            ArrowPreference(title = tr("清除我的声音数据"), help = "清除我的声音数据", summary = tr("录音、声纹、日志等所有带有你真实声音的文件"), onClick = { askWipe = true })
            if (askWipe) WindowDialog(show = true, title = tr("清除我的声音数据"), onDismissRequest = { askWipe = false }) {
                Text(tr("会删除：全部录音、先录音再播放的片段、文件变声结果、TTS 参考音频和合成结果、声纹门限和声纹聚焦（包括注入进程里的副本）、日志、崩溃报告和缓存。"), fontSize = 14.sp)
                Text(tr("会保留：音色模型、设置和预设、TTS 收藏，录音库，以及已经存到「音乐/MicMask」的文件。"), fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
                Text(tr("删除后无法恢复。"), fontSize = 14.sp, color = MiuixTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(tr("取消"), onClick = { askWipe = false }, modifier = Modifier.weight(1f))
                    TextButton(tr("清除"), onClick = { askWipe = false; vm.wipeVoiceData() }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
    item { SmallTitle(tr("其他")) }
    item {
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            ArrowPreference(title = tr("外观"), help = "外观", summary = tr("深浅色、莫奈取色、液态玻璃"), onClick = { open("theme") })
            ArrowPreference(title = tr("日志"), help = "日志", summary = tr("查看、筛选、导出日志"), onClick = { open("logs") })
            ArrowPreference(title = tr("音频还原"), help = "音频还原", summary = tr("应用没声音时点这里还原"), onClick = { vm.repairAudio() })
            ArrowPreference(title = tr("停止注入"), help = "停止注入", summary = tr("变声停不下来时点这里"), onClick = { vm.forceStopInjectors() })
            var askReset by remember { mutableStateOf(false) }
            ArrowPreference(title = tr("重置换源"), help = "重置换源", summary = tr("某个应用一直没声音时点这里重试"), onClick = { askReset = true })
            if (askReset) WindowDialog(show = true, title = tr("重置换源"), onDismissRequest = { askReset = false }) {
                Text(tr("清掉本机记住的换源结果（哪些应用换录音方式无效、通话录音方式会被抢占），下次变声重新判定。确定重置？"), fontSize = 14.sp)
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(tr("取消"), onClick = { askReset = false }, modifier = Modifier.weight(1f))
                    TextButton(tr("重置"), onClick = { askReset = false; vm.clearSwitchRecords() }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
            GuideRow(open)
            ArrowPreference(title = tr("模型下载链接"), help = "模型下载链接", summary = tr("每种模型在哪里下载：把链接复制到浏览器"), onClick = { open("links") })
            ArrowPreference(title = tr("使用教程"), help = "使用教程", summary = tr("安装、模式、AI 变声与常见问题"), onClick = { open("manual") })
            var bw by remember { mutableStateOf(vm.batteryWhitelisted()) }
            ArrowPreference(title = tr("电池白名单"), help = "电池白名单", summary = if (bw) tr("已加入。只影响 App 进程（界面、悬浮窗），不影响 shell 注入进程里的变声推理") else tr("未加入，点此一键加入。只影响 App 进程（界面、悬浮窗），对 shell 注入进程里的变声推理无效，切后台卡顿通常不是它造成的"),
                onClick = { vm.addBatteryWhitelist { bw = it } })
            BackupRestorePreference(vm, st)
            ArrowPreference(title = tr("关于 MicMask"), help = "关于 MicMask", summary = tr("v{0} · 更新、反馈、赞赏", com.taocrypt.micmask.BuildConfig.VERSION_NAME), onClick = { open("about") })
        }
    }
}

@Composable
private fun ThemePage(ui: UiPrefs) {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        SmallTitle(tr("语言"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            WindowDropdownPreference(items = listOf(tr("跟随系统"), "简体中文", "English", "Français", "العربية"),
                selectedIndex = com.taocrypt.micmask.I18n.lang.coerceIn(0, 4), title = tr("界面语言"), help = "界面语言",
                summary = tr("日志以英文为主（不随界面语言变化）"),
                onSelectedIndexChange = { v ->
                    if (v != com.taocrypt.micmask.I18n.lang) {
                        com.taocrypt.micmask.I18n.set(ctx, v)
                        com.taocrypt.micmask.LiveService.refresh(ctx)
                        (ctx as? android.app.Activity)?.recreate()
                    }
                })
        }
        SmallTitle(tr("主题"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            WindowDropdownPreference(items = listOf(tr("跟随系统"), tr("浅色"), tr("深色")), selectedIndex = ui.mode, title = tr("深浅色"), help = "深浅色",
                onSelectedIndexChange = { ui.mode = it; ui.save() })
            SwitchPreference(checked = ui.oled, onCheckedChange = { ui.oled = it; ui.save() }, title = tr("纯黑背景"), help = "纯黑背景",
                summary = tr("深色模式下背景改为纯黑，OLED 屏更省电"), enabled = ui.mode != 1)
            SwitchPreference(checked = ui.monet, onCheckedChange = { ui.monet = it; ui.save() }, title = tr("莫奈取色"), help = "莫奈取色",
                summary = tr("按壁纸或所选主色生成整套配色"))
            if (ui.monet) WindowDropdownPreference(items = KeyColors.map { it.first }, selectedIndex = ui.key, title = tr("主色"), help = "主色",
                onSelectedIndexChange = { ui.key = it; ui.save() })
        }
        SmallTitle(tr("底栏"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            SwitchPreference(checked = ui.glass, onCheckedChange = { ui.glass = it; ui.save() }, title = tr("液态玻璃"), help = "液态玻璃",
                summary = if (Build.VERSION.SDK_INT >= 33) tr("关闭后改用高斯模糊") else tr("需要 Android 13 及以上"),
                enabled = Build.VERSION.SDK_INT >= 33)
        }
    }
}

/** Realistic knob: drag up and down to adjust the value, 270 degree travel */
@Composable
fun Knob(label: String, value: Float, size: Dp = 64.dp, text: String? = null, reset: Float? = null, help: String, onChange: (Float) -> Unit) {
    val track = MiuixTheme.colorScheme.secondaryContainer
    val accent = MiuixTheme.colorScheme.primary
    val body = MiuixTheme.colorScheme.surfaceContainerHigh
    val cur by androidx.compose.runtime.rememberUpdatedState(value)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val start = remember { value }
        val hap = rememberHaptics()
        Canvas(Modifier.size(size).pointerInput(Unit) {
            detectDragGestures { ch, drag -> ch.consume(); val nv = (cur - drag.y / 300f + drag.x / 600f).coerceIn(0f, 1f); hap.onValue(cur, nv, reset ?: start); onChange(nv) }
        }.pointerInput(Unit) { detectTapGestures(onDoubleTap = { hap.edge(); onChange(reset ?: start) }) }) {
            val r = this.size.minDimension / 2
            val sw = r * 0.14f
            drawArc(track, 135f, 270f, false, style = Stroke(sw, cap = StrokeCap.Round),
                topLeft = Offset(sw / 2, sw / 2), size = androidx.compose.ui.geometry.Size(r * 2 - sw, r * 2 - sw))
            drawArc(accent, 135f, 270f * value, false, style = Stroke(sw, cap = StrokeCap.Round),
                topLeft = Offset(sw / 2, sw / 2), size = androidx.compose.ui.geometry.Size(r * 2 - sw, r * 2 - sw))
            drawCircle(body, r * 0.68f)
            val a = ((135f + 270f * value) * PI / 180).toFloat()
            drawLine(accent, center + Offset(cos(a), sin(a)) * (r * 0.25f), center + Offset(cos(a), sin(a)) * (r * 0.6f),
                strokeWidth = sw * 0.7f, cap = StrokeCap.Round)
        }
        Text(label, fontSize = 12.sp)
        Text(text ?: "${(value * 100).roundToInt()}", fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        HelpIcon(help, title = label)
    }
}

/** Tuning fader: vertical drag */
@Composable
fun Fader(label: String, value: Float, text: String? = null, reset: Float? = null, help: String, onChange: (Float) -> Unit) {
    val track = MiuixTheme.colorScheme.secondaryContainer
    val accent = MiuixTheme.colorScheme.primary
    val cap = MiuixTheme.colorScheme.onSurface
    val cur by androidx.compose.runtime.rememberUpdatedState(value)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val start = remember { value }
        val hap = rememberHaptics()
        Canvas(Modifier.width(44.dp).height(180.dp).pointerInput(Unit) {
            detectVerticalDragGestures { ch, dy -> ch.consume(); val nv = (cur - dy / size.height).coerceIn(0f, 1f); hap.onValue(cur, nv, reset ?: start); onChange(nv) }
        }.pointerInput(Unit) { detectTapGestures(onDoubleTap = { hap.edge(); onChange(reset ?: start) }) }) {
            val cx = size.width / 2
            val top = 12f; val bot = size.height - 12f
            drawLine(track, Offset(cx, top), Offset(cx, bot), strokeWidth = 8f, cap = StrokeCap.Round)
            val y = bot - (bot - top) * value
            drawLine(accent, Offset(cx, y), Offset(cx, bot), strokeWidth = 8f, cap = StrokeCap.Round)
            for (i in 0..10) { val ty = top + (bot - top) * i / 10f; drawLine(track, Offset(cx + 10f, ty), Offset(cx + 18f, ty), 2f) }
            drawRoundRect(cap, topLeft = Offset(cx - 18f, y - 10f), size = androidx.compose.ui.geometry.Size(36f, 20f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f))
        }
        Text(label, fontSize = 12.sp)
        Text(text ?: "${(value * 100).roundToInt()}", fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        HelpIcon(help, title = label)
    }
}


// ------------------------------------------------------------------ Whitelist picker

private class AppInfo(val pkg: String, val label: String, val icon: ImageBitmap?, val installed: Long, val system: Boolean, val game: Boolean = false)

@Composable
private fun WhitelistPage(vm: MainViewModel, zyg: Boolean = false, restart: List<String> = emptyList()) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs.main(ctx) }
    var all by remember { mutableStateOf<List<AppInfo>?>(null) }
    // zyg=true: the in-process audio supply whitelist (the module's Zygisk loads only in these apps), separate from the AudioPolicy target apps
    var sel by remember { mutableStateOf(if (zyg) vm.zygTargets() else vm.whitelist()) }
    var q by remember { mutableStateOf("") }
    // Sort: 0=name (default) 1=install time (new -> old); remembers the last choice (new key wlSort2, the old wlSort has the opposite 0/1 meaning, deprecated)
    var sort by remember { mutableStateOf(prefs.getInt("wlSort2", 0)) }
    var showSys by remember { mutableStateOf(prefs.getBoolean("wlSystem", false)) }
    // Direction: install time defaults to new -> old, name defaults to A -> Z; tapping the current item again toggles
    var desc by remember { mutableStateOf(prefs.getBoolean("wlDesc2", sort == 1)) }
    LaunchedEffect(Unit) {
        if (zyg) vm.checkZygRestart()
        all = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val launchable = pm.queryIntentActivities(launch, PackageManager.MATCH_ALL).map { it.activityInfo.packageName }.toSet()
            pm.getInstalledPackages(0).mapNotNull { pi ->
                val ai = pi.applicationInfo ?: return@mapNotNull null
                if (pi.packageName == ctx.packageName) return@mapNotNull null
                // round7 N12: system apps with uid < 10000 (system phone com.android.phone / incallui, etc.) cannot be taken over by injection, so they are not listed (already-selected ones are kept so they can be unselected)
                if (ai.uid < android.os.Process.FIRST_APPLICATION_UID && pi.packageName !in sel) return@mapNotNull null
                // 2.1.4: in-process audio supply does not list critical system processes (SystemUI, launcher, GMS, phone, settings...; the module loader also hard-rejects them); already-selected ones are kept and marked red so they can be unselected
                if (zyg && pi.packageName !in sel && com.taocrypt.micmask.inject.ZygDeny.isCritical(pi.packageName)) return@mapNotNull null
                val sys = (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0 &&
                    (ai.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                // By default only user apps with a launcher icon are listed; after ticking "System apps" all are listed (including system and icon-less ones), already-selected ones are always kept
                AppInfo(pi.packageName, ai.loadLabel(pm).toString(),
                    runCatching { ai.loadIcon(pm).toBitmap(96, 96).asImageBitmap() }.getOrNull(),
                    pi.firstInstallTime, sys || pi.packageName !in launchable,
                    @Suppress("DEPRECATION") (ai.category == android.content.pm.ApplicationInfo.CATEGORY_GAME || (ai.flags and android.content.pm.ApplicationInfo.FLAG_IS_GAME) != 0))
            }
        }
    }
    val collator = remember { java.text.Collator.getInstance(java.util.Locale.CHINA) }
    Column(Modifier.fillMaxSize()) {
        TextField(value = q, onValueChange = { q = it }, label = tr("搜索应用"), singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val primary = MiuixTheme.colorScheme.primary
            Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(MiuixTheme.colorScheme.secondaryContainer).padding(3.dp)) {
                listOf(tr("名称"), tr("安装时间")).forEachIndexed { i, t ->
                    val on = sort == i
                    val bg by animateColorAsState(if (on) primary else Color.Transparent, label = "wlsort")
                    Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp)).background(bg)
                        .clickable {
                            if (on) desc = !desc else { sort = i; desc = i == 1 }
                            prefs.edit().putInt("wlSort2", sort).putBoolean("wlDesc2", desc).apply()
                        },
                        contentAlignment = Alignment.Center) {
                        Text(if (on) t + if (desc) " ↓" else " ↑" else t, fontSize = 13.sp, maxLines = 1, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
                    }
                }
            }
            Row(Modifier.padding(start = 12.dp).clip(RoundedCornerShape(10.dp))
                .clickable { showSys = !showSys; prefs.edit().putBoolean("wlSystem", showSys).apply() }.padding(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(state = ToggleableState(showSys), onClick = { showSys = !showSys; prefs.edit().putBoolean("wlSystem", showSys).apply() })
                Text(tr("系统应用"), fontSize = 13.sp, modifier = Modifier.padding(start = 6.dp))
            }
        }
        val src = all
        if (src == null) Text(tr("正在读取应用列表…"), Modifier.padding(24.dp))
        else {
            val asc: Comparator<AppInfo> = if (sort == 1) compareBy { it.installed }
                else Comparator { x, y -> collator.compare(x.label, y.label) }
            val byOrder = if (desc) asc.reversed() else asc
            // Selected ones pinned to the top, the rest sorted by the chosen method
            val list = src.filter { (showSys || !it.system || it.pkg in sel) &&
                    (q.isBlank() || it.label.contains(q, true) || it.pkg.contains(q, true)) }
                .sortedWith(compareBy<AppInfo> { it.pkg !in sel }.then(byOrder))
            val fmt = remember { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA) }
            if (zyg) Text(tr("进程内供音只在勾选的应用里加载（默认不选任何应用）。已在运行的应用需重启后生效；游戏的反作弊可能检测到进程内加载的代码。"),
                fontSize = 12.sp, color = Summary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            if (zyg) Text(tr("为防止卡开机，系统界面、桌面、Google 服务、电话、设置等关键系统应用不会列出，模块也不会在其中加载。"),
                fontSize = 12.sp, color = Summary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
            // round10: after ticking / saving, detect targets that are running and were started before being added to the whitelist -> prompt to restart, with one-tap restart (root am force-stop)
            if (zyg && restart.isNotEmpty()) {
                val names = restart.joinToString("、") { p -> src.firstOrNull { it.pkg == p }?.label ?: p }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("需重启这些应用才能生效：{0}", names), fontSize = 12.sp, color = MiuixTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                    TextButton(tr("一键重启"), onClick = { vm.restartZygTargets() }, modifier = Modifier.padding(start = 8.dp))
                }
            }
            Text(tr("{0} 个应用", list.size) + if (sel.isNotEmpty()) tr(" · 已选 {0} 个置顶", sel.size) else "", fontSize = 12.sp, color = Summary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            LazyColumn(Modifier.weight(1f)) {
                items(list, key = { it.pkg }) { a ->
                    val on = a.pkg in sel
                    val denied = zyg && com.taocrypt.micmask.inject.ZygDeny.isCritical(a.pkg)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (a.icon != null) Image(a.icon, null, Modifier.size(40.dp)) else Spacer(Modifier.size(40.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(a.label + (if (a.system) tr(" · 系统") else "") + (if (zyg && a.game) tr(" · 游戏（反作弊风险）") else ""), fontWeight = FontWeight.Medium)
                            if (denied) Text(tr("系统关键应用，模块不会加载，请取消勾选"), fontSize = 11.sp, color = Color(0xFFE53935))
                            Text("${a.pkg} · ${fmt.format(java.util.Date(a.installed))}", fontSize = 11.sp, color = Summary, maxLines = 1)
                        }
                        Checkbox(state = ToggleableState(on), onClick = cb@{
                            if (denied && !on) { vm.toast(tr("系统关键应用，模块不会加载，请取消勾选")); return@cb }
                            sel = if (!on) sel + a.pkg else sel - a.pkg
                            if (zyg) {
                                vm.setZygTargets(sel)
                                // Game: in-process audio supply loads code into its process, anti-cheat may detect it
                                if (!on && a.game) android.widget.Toast.makeText(ctx, tr("{0} 是游戏：进程内供音会把代码加载进游戏进程，可能被反作弊检测，请自行斟酌", a.label), android.widget.Toast.LENGTH_LONG).show()
                                else if (!on) vm.toast(tr("已加入；若该应用正在运行，需重启它才生效"))
                            } else vm.setWhitelist(sel)
                        })
                    }
                }
            }
        }
    }
}


// ------------------------------------------------------------------ Create Sound Pack

@Composable
private fun Mim3Page(vm: MainViewModel, st: UiState) {
    val ctx = LocalContext.current
    var group by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableStateOf("") }
    var desc by rememberSaveable { mutableStateOf("") }
    var alsoImport by rememberSaveable { mutableStateOf(true) }
    val items = remember { androidx.compose.runtime.mutableStateListOf<com.taocrypt.micmask.SoundBoard.PackItem>() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { u -> if (items.none { it.uri == u }) items += com.taocrypt.micmask.SoundBoard.PackItem(u, com.taocrypt.micmask.SoundBoard.safe(com.taocrypt.micmask.SoundBoard.displayName(ctx, u)), com.taocrypt.micmask.SoundBoard.audioExt(ctx, u)) }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item { SmallTitle(tr("包信息")) }
        item {
            Card(Modifier.fillMaxWidth().padding(PagePad)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextField(value = group, onValueChange = { group = it.take(40) }, label = tr("分组名（导入后显示的分组）"), singleLine = true)
                    TextField(value = author, onValueChange = { author = it.take(40) }, label = tr("创作者"), singleLine = true)
                    TextField(value = desc, onValueChange = { desc = it.take(200) }, label = tr("简介（可选）"))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("打包后同时导入本机"), Modifier.weight(1f), fontSize = 14.sp)
                        top.yukonga.miuix.kmp.basic.Switch(checked = alsoImport, onCheckedChange = { alsoImport = it })
                    }
                }
            }
        }
        item {
            Row(Modifier.padding(top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                SmallTitle(tr("音效 {0} 个", items.size), Modifier.weight(1f))
                TextButton(tr("添加音频"), onClick = { picker.launch(arrayOf("audio/*")) }, modifier = Modifier.padding(end = 12.dp))
            }
        }
        if (items.isEmpty()) item {
            Text(tr("点「添加音频」选择多个 mp3（也支持 ogg/m4a/wav/flac），文件原样打包不转码。"), Modifier.padding(horizontal = 28.dp, vertical = 4.dp), fontSize = 13.sp, color = Summary)
        }
        items(items.size, key = { items[it].uri.toString() }) { i ->
            val it0 = items[i]
            Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp)) {
                Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        TextField(value = it0.name, onValueChange = { v -> val k = items.indexOfFirst { x -> x.uri == it0.uri }; if (k >= 0) items[k] = it0.copy(name = v.take(40)) },
                            label = tr("名称 · .{0}", it0.ext), singleLine = true)
                    }
                    IconButton(onClick = { items.removeAll { x -> x.uri == it0.uri } }) { Icon(MiuixIcons.Delete, tr("移除")) }
                }
            }
        }
        item {
            Column(Modifier.padding(PagePad).padding(vertical = 12.dp)) {
                TextButton(if (st.sfxBusy.isNotEmpty()) st.sfxBusy else tr("打包为音效包"),
                    onClick = { vm.buildMim3(group, author, desc, items.toList(), alsoImport) },
                    enabled = st.sfxBusy.isEmpty() && items.isNotEmpty() && group.isNotBlank(), modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColorsPrimary())
                Text(tr("保存到 Download/MicMask/<分组名>.mim3，可直接发给别人导入。"),
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp), fontSize = 12.sp, color = Summary)
            }
        }
    }
}


/** Settings page "Permission mode": two card buttons Shizuku (real-time injection) / Basic (speaker playback), the description at the bottom changes with the selected mode */
@Composable
private fun PermModeCard(vm: MainViewModel, st: UiState, open: (String) -> Unit) {
    val primary = MiuixTheme.colorScheme.primary
    // After the authorization state changes refreshInjectState updates qqShizuku / speakerMode, and this is used as the key to re-read
    val permitted = remember(st.qqShizuku, st.speakerMode, st.forceNormal, st.rootMode, st.privMode) { com.taocrypt.micmask.inject.MicInjector.shizukuPermitted() }
    // When Shizuku is not authorized it actually works in Basic mode, and the selected state is also shown as Basic mode
    val effNormal = st.forceNormal || !permitted
    Card(Modifier.fillMaxWidth().padding(PagePad)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // 0=Shizuku 1=ROOT 2=Basic
                listOf(0 to tr("Shizuku 模式"), 1 to tr("ROOT 模式"), 2 to tr("普通模式")).forEach { (mode, name) ->
                    val isNormal = mode == 2
                    // When system permission mode is in effect none of the three buttons is selected, and tapping any one exits system permission mode (same as the original logic when st.privMode=false)
                    val sel = !st.cable && !st.privMode && (if (isNormal) effNormal else !effNormal && st.rootMode == (mode == 1))
                    val selMode = !st.cable && !st.privMode && !isNormal && !st.forceNormal && st.rootMode == (mode == 1)
                    val bg by animateColorAsState(if (sel) primary else MiuixTheme.colorScheme.surfaceContainer, label = "perm")
                    val fg = if (sel) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurface
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(bg)
                        .clickable(enabled = !st.liveOn) { if (!sel || (!isNormal && !permitted)) vm.setPermMode(mode) }
                        .padding(vertical = 14.dp, horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(name, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = fg, maxLines = 1)
                        Text(if (isNormal) tr("无需授权") else if (selMode && permitted) tr("已授权") else if (selMode) tr("未授权") else tr("点击切换"), fontSize = 12.sp, color = fg.copy(alpha = 0.75f))
                    }
                }
            }
            Text(when {
                st.liveOn -> tr("变声中不能切换，先关闭变声。")
                st.cable -> tr("音频线模式：变声从这部手机的耳机孔出来，进入另一部手机的麦克风。不需要 Shizuku 或 Root，普通电话也能用。")
                st.privMode -> tr("系统权限模式：MicMask 已作为系统特权应用安装（Magisk/KernelSU 模块），自带音频路由权限，注入服务在 App 内运行，不需要 Shizuku 或 Root 授权。适用于 shell 没有 MODIFY_AUDIO_ROUTING 的机型。实验功能。")
                effNormal -> tr("普通模式：不使用 Shizuku。变声和音效从扬声器外放，AI/普通变声为「录一句再放」的录播方式，声卡不可用；对方可能听到原声。") +
                    if (!st.forceNormal && !permitted) (if (st.rootMode) tr("\nRoot 未授权，点上方「ROOT 模式」重新申请。") else tr("\nShizuku 未授权，点上方「Shizuku 模式」申请。")) else ""
                st.rootMode -> tr("ROOT 模式：不需要 Shizuku，用 su 拉起注入服务（降为 shell 身份），功能与 Shizuku 模式相同。实验功能，没在 Magisk 上测过。")
                else -> tr("Shizuku 模式：把变声直接送进目标应用的麦克风，支持实时 AI 变声、普通变声和虚拟声卡。")
            }, fontSize = 12.sp, color = Summary)
        }
        CableRows(vm, st)
        // Shown only when the app has been granted MODIFY_AUDIO_ROUTING (system permission module flashed)
        if (st.privAvail) WindowDropdownPreference(items = listOf(tr("关"), tr("开启")), selectedIndex = if (st.privMode) 1 else 0, title = tr("系统权限模式"), help = "系统权限模式",
            summary = if (st.liveOn) tr("变声中不可修改，先关闭变声") else if (st.privMode) tr("已开启：App 自带音频路由权限，不需要 Shizuku / Root") else tr("已检测到系统权限，可开启"),
            enabled = !st.liveOn, onSelectedIndexChange = { vm.setPrivMode(it == 1) })
        // In-process audio supply (module Zygisk part): shown only when the module is detected or the user has turned it on before
        if (st.zygAvail || st.zygMode) {
            WindowDropdownPreference(items = listOf(tr("关"), tr("开启")), selectedIndex = if (st.zygMode) 1 else 0, title = tr("进程内供音（模块）"), help = "进程内供音（模块）",
                summary = when {
                    st.liveOn -> tr("变声中不可修改，先关闭变声")
                    !st.zygAvail -> tr("不可用：") + com.taocrypt.micmask.inject.MicInjector.zygUnavailableWhy()
                    com.taocrypt.micmask.inject.MicInjector.zygModuleMismatch != null -> com.taocrypt.micmask.inject.MicInjector.zygModuleMismatch!!
                    st.zygMode && st.zygTargets.isEmpty() -> tr("已开启，但还没选目标应用：未选时仍走 AudioPolicy 注入")
                    st.zygMode -> tr("已开启：变声直接送进所选应用的录音读取，不走 AudioPolicy 注入；不可用时自动回退")
                    else -> tr("模块已生效，可开启")
                },
                enabled = !st.liveOn, onSelectedIndexChange = { vm.setZygMode(it == 1) })
            if (st.zygMode) ArrowPreference(title = tr("进程内供音目标应用"), help = "进程内供音目标应用",
                summary = if (st.liveOn) tr("变声中不可修改，先关闭变声") else if (st.zygTargets.isEmpty()) tr("未选择（默认空）")
                    else if (st.zygRestart.isNotEmpty()) tr("已选 {0} 个应用；{1} 个正在运行，需重启才生效（点进去可一键重启）", st.zygTargets.size, st.zygRestart.size)
                    else tr("已选 {0} 个应用；已在运行的应用需重启才生效", st.zygTargets.size),
                enabled = !st.liveOn, onClick = { if (st.liveOn) vm.toast(tr("请先关闭变声，再修改目标应用")) else open("zygtargets") })
        }
        // 2.1.4: module anti-boot-hang self-rescue -- shown after the module was automatically downgraded / disabled, tapping opens the recovery dialog
        if (st.moduleMode == "soft" || st.moduleMode == "partial" || st.moduleMode == "hard")
            ArrowPreference(title = tr("模块自救"), help = "模块自救", summary = when (st.moduleMode) {
                "hard" -> tr("模块已整体停用（上次开机异常），点此恢复")
                "partial" -> tr("模块已部分恢复，另一项仍关闭；点此查看")
                else -> tr("上次开机异常，模块已自动关闭系统权限与进程内供音，点此恢复")
            }, onClick = { vm.showModuleRescue() })
    }
}

/** Drawn over the whole app while the app lock is closed: hides everything and takes every touch */
@Composable
internal fun LockCover(unlock: () -> Unit) {
    Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.background).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } },
        contentAlignment = Alignment.Center) {
        TextButton(tr("解锁"), onClick = unlock, colors = ButtonDefaults.textButtonColorsPrimary())
    }
}
