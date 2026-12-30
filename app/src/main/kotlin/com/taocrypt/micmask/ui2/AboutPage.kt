package com.taocrypt.micmask.ui2

import com.taocrypt.micmask.ui2.chrome.FoldContent
import com.taocrypt.micmask.ui2.chrome.FoldArrow
import androidx.compose.ui.graphics.luminance
import com.taocrypt.micmask.tr

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.width
import androidx.compose.ui.res.painterResource
import top.yukonga.miuix.kmp.basic.Icon
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.taocrypt.micmask.BuildConfig
import com.taocrypt.micmask.MainViewModel
import androidx.compose.runtime.collectAsState
import top.yukonga.miuix.kmp.preference.SwitchPreference
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** All external links of the About page are collected here; to change an address, touch only this place. */
object AboutLinks {
    const val HOME = "https://github.com/Taocrypt/MicMask"
    const val RELEASES = "https://github.com/Taocrypt/MicMask/releases"
    const val ISSUES = "https://github.com/Taocrypt/MicMask/issues"
    /** Official website (tentatively the main repo's GitHub Pages, site not built yet) */
    const val SITE = "https://micmask.taocrypt.com/"
    /** Standalone module download page on the website (site/module/index.html: full disclaimer to read + download only after a countdown) */
    const val SITE_MODULE = "${SITE}module/"
    /** One zip with the base models and the real-time kit, built by tools/starter_pack.py */
    const val STARTER = "https://github.com/samer226/MicMask-offline/releases/download/starter-1/MicMask-starter-1.zip"
    const val STARTER_MB = 200
    /** The releases of this fork: the original has other version numbers */
    const val FORK_RELEASES = "https://github.com/samer226/MicMask-offline/releases"

    /**
     * Projects used, grouped by purpose (order set by the user on 12-15 16:33): real-time voice changing → virtual sound card → voiceprint voice changing → text to speech → pitch detection and voice processing →
     * inference runtimes → system permissions and injection → screen components; the order within the groups is the user's too. Used by the summary on the About page and by the projects page; the README has the same groups and order.
     */
    val REF_GROUPS get() = listOf(
        tr("实时变声") to listOf(
            Triple("RVC WebUI", tr("Retrieval-based Voice Conversion 音色转换"), "https://github.com/RVC-Project/Retrieval-based-Voice-Conversion-WebUI"),
            Triple("atri-vc", tr("本项目的起点，实时 RVC 安卓实现"), "https://github.com/spider996/atri-vc"),
            Triple("mobile-rvc", tr("手机端实时变声参考（状态行、分享导入、文件变声分段等思路）；原生 NEON fp16 声码器内核移植自此项目（MIT）"), "https://github.com/nasuiyile/mobile-rvc"),
            Triple("RVC-Android", tr("安卓端 RVC 推理方案参考（性能优化思路）"), "https://github.com/ouor/RVC-Android"),
        ),
        // test4: new "Virtual Sound Card" group (GTCRN stays in "Pitch extraction and voice processing")
        tr("虚拟声卡") to listOf(
            Triple("MicUp", tr("重模块超时自动旁路等思路参考（papergray，MIT），代码自写"), "https://github.com/papergray/MicUp"),
            Triple("RNNoise", tr("声卡「清理」卡的降噪与语音判定（Xiph.Org，BSD-3-Clause），随 APK 附带"), "https://github.com/xiph/rnnoise"),
            Triple("Quve", tr("声卡调音台「伴奏 → 抓取播放」的 Quve 方式：只回环的 AudioPolicy、排除用途写法的混音规则与 sink 回退改编自此项目（nanbeimerco，GPL-3.0），保留其版权声明"), "https://github.com/nanbeimerco/Quve"),
            Triple("scrcpy", tr("伴奏抓取 scrcpy 方式：回环并外放的播放音频源思路参考（Genymobile，Apache-2.0），代码自写"), "https://github.com/Genymobile/scrcpy"),
            Triple("ViPER4Shizuku", tr("伴奏抓取自建录音 sink 时归属 shell 包的做法参考（TheIceJi，GPL-3.0）"), "https://github.com/Jirayu-ninl/ViPER4Shizuku"),
            Triple("kX Project", tr("声卡「kX 机架」：FX8010 指令语义与 LOG/EXP 算法依据其头文件与文档，插件微码表抽取自其插件源码并保留各插件版权行（Eugene Gavrilov 等，GPL-2.0 或更高，以 GPL-3.0 随附）；解释器代码自写"), "https://github.com/kxproject/kx-audio-driver"),
            Triple("libjamesdsp", tr("声卡「高级」卡的 JamesDSP 音效引擎（james34602，GPL-2.0，按「任一版本」以 GPL-3.0 随附），单独原生库，按需加载"), "https://github.com/james34602/JamesDSPManager"),
            Triple("RootlessJamesDSP", tr("JamesDSP 原生封装接口与预设导入格式参考（ThePBone，GPL-3.0），代码自写"), "https://github.com/ThePBone/RootlessJamesDSP"),
        ),
        tr("声纹变声") to listOf(
            Triple("MeanVC2", tr("实验性的声纹变声引擎：零样本流式音色转换（ASLP-lab，代码与权重 Apache-2.0），模型按需导入"), "https://github.com/ASLP-lab/MeanVC2"),
            Triple("MeanVC2-ONNX", tr("MeanVC2 的 ONNX 导出（kiarina，Apache-2.0）；MicMask 的 MeanVC2 流式推理与声纹提取逐行移植自其 meanvc2_onnx"), "https://github.com/kiarina/meanvc2_onnx"),
            Triple("Vocos", tr("MeanVC2 使用的声码器（Copyright (c) 2023 Charactr Inc.，MIT）"), "https://github.com/gemelo-ai/vocos"),
            Triple("LavaSR", tr("MeanVC2 高频补全模型（Yatharth Sharma，Apache-2.0），由 MicMask 转换为 ONNX（含 fp16 / int8 版本），按需导入"), "https://github.com/ysharma3501/LavaSR"),
            Triple("NovaSR", tr("MeanVC2 高频补全的轻量模型（Yatharth Sharma，Apache-2.0），由 MicMask 转换为 ONNX，按需导入"), "https://github.com/ysharma3501/NovaSR"),
            Triple("WavLM", tr("说话人编码器的语音表征模型 WavLM-Large（Copyright (c) Microsoft Corporation，MIT）"), "https://github.com/microsoft/unilm/tree/master/wavlm"),
            Triple(tr("说话人编码器（UniSpeech）"), tr("提取音色用的 WavLM-Large + ECAPA-TDNN 说话人验证模型（Microsoft，CC BY-SA 3.0；kiarina 导出为 ONNX 并 int8 量化），按需导入，不随 APK 分发"), "https://github.com/microsoft/UniSpeech/tree/main/downstreams/speaker_verification"),
        ),
        tr("文字转语音") to listOf(
            Triple("GPT-SoVITS", tr("文本转语音与语气参考"), "https://github.com/RVC-Boss/GPT-SoVITS"),
            Triple("Firefox Translations", tr("语音转写变声的离线翻译模型（Mozilla，MPL-2.0），由 MicMask 转换为 ONNX，按需导入"), "https://github.com/mozilla/firefox-translations-models"),
        ),
        tr("音高提取与人声处理") to listOf(
            Triple("FCPE", tr("可选的快速音高提取模型（MIT），由 MicMask 转成 ONNX 并量化，按需导入"), "https://github.com/CNChTu/FCPE"),
            Triple("Alkove", tr("可选的声纹聚焦（端侧目标人声提取，Apache-2.0），原生库随 APK，模型按需导入"), "https://github.com/alkove-ai/alkove"),
            Triple("GTCRN", tr("AI 变声「输入降噪」默认用的超轻量流式降噪模型（Rong Xiaobin，MIT），随 APK 附带"), "https://github.com/Xiaobin-Rong/gtcrn"),
            Triple("android-realtime-voice-isolation", tr("GTCRN 在安卓上逐帧流式调用的做法参考（André Naumann，MIT），代码自写"), "https://github.com/sk2andy/android-realtime-voice-isolation"),
        ),
        tr("推理运行时") to listOf(
            Triple("LiteRT", tr("Google 端侧推理引擎（Apache-2.0），天玑 NPU 声码器（测试中）经它调用联发科 NPU"), "https://github.com/google-ai-edge/LiteRT"),
            Triple("ONNX Runtime", tr("端侧推理引擎"), "https://github.com/microsoft/onnxruntime"),
        ),
        tr("系统权限与注入") to listOf(
            Triple("Shizuku", tr("免 Root 获取 shell 权限，注入麦克风"), "https://github.com/RikkaApps/Shizuku"),
        ),
        // Order within the group: Haze → Miuix → NetPilot (uiround3: MiuixExample went together with the OS3 animated background)
        tr("界面组件") to listOf(
            Triple("Haze", tr("柔光玻璃、模糊顶栏与下拉面板的背景模糊（Apache-2.0）"), "https://github.com/chrisbanes/haze"),
            Triple("Miuix", tr("界面组件库；连续曲率圆角用其 miuix-squircle（Apache-2.0）"), "https://github.com/compose-miuix-ui/miuix"),
            Triple("NetPilot", tr("模糊顶栏、玻璃返回按钮、柔光玻璃底栏、宽屏侧栏、下拉弹窗、按钮弹簧动画与省电时关闭模糊的设计参考（Apache-2.0）"), "https://github.com/katiusu/NetPilot"),
        ),
    )
    val REFS get() = REF_GROUPS.flatMap { it.second }
}

/** Hands a link to the browser (this app itself never connects) */
internal fun openUrl(ctx: Context, url: String) {
    val ok = runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    if (!ok) Toast.makeText(ctx, tr("没有可打开链接的应用"), Toast.LENGTH_SHORT).show()
}


@Composable
fun AboutPage(openDisclaimer: () -> Unit = {}, openRefs: () -> Unit = {}, openPrivacy: () -> Unit = {}, openFeedback: () -> Unit = {}) {
    val ctx = LocalContext.current
    val icon = remember {
        runCatching { ctx.packageManager.getApplicationIcon(ctx.packageName).toBitmap(288, 288).asImageBitmap() }.getOrNull()
    }
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val pad = PaddingValues(horizontal = 12.dp)
    var boom by remember { mutableStateOf(0) }   // Easter egg: tap the icon for fireworks
    if (boom > 0) Fireworks(boom) { boom = 0 }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
        com.taocrypt.micmask.ui2.chrome.ChromeTopSpacer()
        // ---- Header ----
        Column(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (icon != null) Image(icon, null, Modifier.size(88.dp).clip(RoundedCornerShape(22.dp))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { boom++ })
            Spacer(Modifier.height(12.dp))
            Text("MicMask", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text(tr("安卓实时变声 · 直通游戏与通话麦克风"), fontSize = 13.sp, color = summary, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // All three capsules share the style: icon + text; background follows Monet colors, toned down to a low-saturation light / dark shade
                val cs = MiuixTheme.colorScheme
                val dark = cs.background.luminance() < 0.5f
                val logo = androidx.compose.ui.graphics.lerp(androidx.compose.ui.graphics.Color(0xFF8E6CE0), cs.primary, 0.35f)
                val gray = androidx.compose.ui.graphics.lerp(cs.onSurface, cs.primary, 0.2f)
                fun tone(c: androidx.compose.ui.graphics.Color) =
                    androidx.compose.ui.graphics.lerp(cs.surface, c, if (dark) 0.22f else 0.14f) to
                        androidx.compose.ui.graphics.lerp(c, if (dark) androidx.compose.ui.graphics.Color.White else androidx.compose.ui.graphics.Color.Black, if (dark) 0.25f else 0.15f)
                val (vb, vf) = tone(cs.primary); val (gb, gf) = tone(gray); val (wb, wf) = tone(logo)
                Pill(com.taocrypt.micmask.R.drawable.ic_tag, "v${BuildConfig.VERSION_NAME}", vb, vf) { openUrl(ctx, AboutLinks.FORK_RELEASES) }
                Pill(com.taocrypt.micmask.R.drawable.ic_github, "GitHub", gb, gf) { openUrl(ctx, AboutLinks.HOME) }
                Pill(com.taocrypt.micmask.R.drawable.ic_globe, "Website", wb, wf) { openUrl(ctx, AboutLinks.SITE) }
            }
        }

        // ---- Version info (update + device info, device info collapsed by default) ----
        SmallTitle(tr("版本信息"))
        Card(Modifier.fillMaxWidth().padding(pad)) {
            ArrowPreference(title = tr("离线版本"),
                summary = tr("此版本永不联网：没有网络权限，不检查更新、不统计、不下载。模型和组件请用「导入」从本地文件添加。"), onClick = {})
            val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "-"
            Collapsible("Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL} · $abi") {
                InfoRow(tr("系统"), "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                InfoRow(tr("设备"), "${Build.MANUFACTURER} ${Build.MODEL}")
                InfoRow(tr("架构"), abi)
                InfoRow(tr("版本"), "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                InfoRow(tr("构建"), (if (Regex("alpha|beta|rc", RegexOption.IGNORE_CASE).containsMatchIn(BuildConfig.VERSION_NAME)) tr("测试版") else tr("正式版")) +
                    if (BuildConfig.DEBUG) " · debug" else "")
                InfoRow(tr("包名"), ctx.packageName)
            }
        }

        // ---- Feedback ----
        SmallTitle(tr("交流反馈"))
        Card(Modifier.fillMaxWidth().padding(pad)) {
            ArrowPreference(title = tr("反馈问题"), summary = tr("GitHub Issues，附上日志更快定位"), onClick = openFeedback)
        }

        // ---- Other: anonymous statistics, privacy notice, disclaimer, reference projects ----
        SmallTitle(tr("其他"))
        Card(Modifier.fillMaxWidth().padding(pad)) {
            ArrowPreference(title = tr("隐私说明"), summary = tr("当前版本未启用统计"), onClick = openPrivacy)
            ArrowPreference(title = tr("免责声明"), summary = tr("版权归属、使用准则与隐私"), onClick = openDisclaimer)
            ArrowPreference(title = tr("参考项目"), summary = AboutLinks.REFS.joinToString(" · ") { it.first }, onClick = openRefs)
        }
        Text("© 2026 Taocrypt · Made with AI & ❤️",
            fontSize = 11.sp, color = summary, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp))
    }
}

@Composable
private fun InfoRow(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(k, fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Text(v, fontSize = 14.sp, textAlign = TextAlign.End, modifier = Modifier.padding(start = 16.dp))
    }
}

/** Collapsible card content: a one-line header summary + expand / collapse arrow, collapsed by default */
@Composable
internal fun Collapsible(summary: String, content: @Composable () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(if (open) tr("收起") else summary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.weight(1f))
            FoldArrow(open, MiuixTheme.colorScheme.onSurfaceVariantSummary, Modifier.padding(start = 8.dp))
        }
        FoldContent(open) { Column(Modifier.padding(bottom = 8.dp)) { content() } }
    }
}


@Composable
private fun Pill(icon: Int, text: String, bg: androidx.compose.ui.graphics.Color, fg: androidx.compose.ui.graphics.Color, onClick: (() -> Unit)? = null) {
    Row(Modifier.clip(RoundedCornerShape(50)).background(bg).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 10.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, Modifier.size(14.dp), tint = fg)
        Spacer(Modifier.width(4.dp))
        Text(text, fontSize = 12.sp, color = fg)
    }
}
