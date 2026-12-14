package com.taocrypt.micmask.ui2

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.inject.Expression
import com.taocrypt.micmask.inject.FxSpec
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** The vocal features by card of the basic page, in the page's order */
internal val FEATURE_GROUPS = listOf("声纹保护（防识别）" to FxSpec.G_PRIVACY, "音高变化" to FxSpec.G_PITCH, "音乐效果" to FxSpec.G_MUSIC, "发声方式" to FxSpec.G_SOURCE,
    "共鸣与音色" to FxSpec.G_RESONANCE, "单独调每个共振峰（F1–F4）" to FxSpec.G_FORMANTS, "音量与动态" to FxSpec.G_DYNAMICS,
    "语速与停顿（仅录音变声）" to FxSpec.G_TIMING, "环境与效果" to FxSpec.G_ENV)

/** How to make a voice and stay anonymous (assets/voice-guide.md, English like [HELP]), then every vocal feature explained from [HELP] */
@Composable
fun GuidePage() {
    val ctx = LocalContext.current
    val blocks = remember { Md.parse(ctx.assets.open("voice-guide.md").bufferedReader().use { it.readText() }) }
    val pad = Modifier.padding(horizontal = 16.dp)
    LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp)) {
        items(blocks) { b -> Column(pad) { MdBlock(b, { openUrl(ctx, it) }, 0) } }
        item { Features("音调与音量", listOf("音调", "音量增益").map { it to "" }) }
        FEATURE_GROUPS.forEach { (title, g) -> item { Features(title, FxSpec.ALL.filter { it.group == g }.map { it.label to "${specShow(it, it.min)} … ${specShow(it, it.max)}" }) } }
        listOf("情绪" to Expression.EMOTIONS, "说话风格" to Expression.STYLES, "身体状况（可多选）" to Expression.CONDITIONS).forEach { (title, l) ->
            item { Fold(title) { exprHelp(l).forEach { Feature(it.title, it.changes, it.about) } } }
        }
    }
}

@Composable
private fun Features(title: String, l: List<Pair<String, String>>) = Fold(title) {
    l.forEach { (k, range) -> HELP[k]?.let { Feature(tr(k), range, listOf(it.what, it.does, it.tip).filter { s -> s.isNotEmpty() }.joinToString(" ")) } }
}

@Composable
private fun Fold(title: String, body: @Composable () -> Unit) {
    var f by rememberFold("guide_$title", true)
    Column {
        FoldTitle("guide_$title", tr(title), "", f, title.takeIf { it in HELP }) { f = it }
        if (!f) Column(Modifier.padding(horizontal = 28.dp)) { body() }
    }
}

@Composable
private fun Feature(name: String, range: String, text: String) {
    Text(name, Modifier.padding(top = 10.dp), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    if (range.isNotEmpty()) Text(range, fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    Text(text, Modifier.padding(top = 2.dp), fontSize = 14.sp, lineHeight = 20.sp)
}
