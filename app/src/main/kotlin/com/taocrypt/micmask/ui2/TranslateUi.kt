package com.taocrypt.micmask.ui2

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.SizeFmt
import com.taocrypt.micmask.UiState
import com.taocrypt.micmask.speech.Interpreter
import com.taocrypt.micmask.speech.MtModels
import com.taocrypt.micmask.speech.SpeechLine
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.theme.MiuixTheme

private fun name(lang: String) = when (lang) { "en" -> tr("英语"); "fr" -> tr("法语"); "ar" -> tr("阿拉伯语"); else -> lang }

/** Below a recognised sentence: what is spoken instead of it, or why nothing is */
@Composable
internal fun Translation(l: SpeechLine, into: String) {
    if (l.out.isNotEmpty()) Text("[$into] " + l.out, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    if (l.why.isNotEmpty()) Text(when (l.why) {
        "lang" -> tr("没念出来：没听出是英语、法语还是阿拉伯语。请在「说话语言」里选你说的语言。")
        "voice" -> tr("没念出来：没有这种语言的语音：{0}", name(into))
        "slow" -> tr("没念出来：翻译用时太长")
        else -> tr("没念出来：翻译文件缺失或出错")
    }, fontSize = 12.sp, color = MiuixTheme.colorScheme.error)
}

/** The translation models in the list of speech models */
@Composable
internal fun TranslationModels(vm: MainViewModel, st: UiState) {
    if (st.mt.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(tr("翻译"), fontSize = 14.sp)
            Text(st.mt.keys.joinToString(", ") { it.take(2) + " → " + it.drop(2) } + " · " + SizeFmt.of(st.mt.values.sum()), fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        Icon(MiuixIcons.Delete, tr("删除"), Modifier.clip(CircleShape).clickable { vm.mtDelete() }.padding(8.dp))
    }
}

/** "Translate into" and below it what is still missing, each with the button that gets it */
@Composable
internal fun TranslateChoice(vm: MainViewModel, st: UiState, open: (String) -> Unit) {
    val c = st.speechCfg; val langs = Interpreter.LANGS
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.mtImport(u) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u -> if (u != null) vm.speechImport(u) }
    WindowDropdownPreference(items = listOf(tr("关")) + langs.map { name(it) }, selectedIndex = langs.indexOf(c.into) + 1, title = tr("翻译成"), help = "翻译成",
        summary = tr("你说的话先翻译，再由合成语音念出来"), onSelectedIndexChange = { vm.setSpeechCfg(c.copy(into = if (it == 0) "" else langs[it - 1])) })
    val missing = MtModels.missing(st.speechModels, c, st.mt.keys)
    if (missing.isNotEmpty()) Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (m in missing) {
            Text(when (m) {
                "file" -> tr("还缺翻译文件：{0}", MtModels.ZIP)
                "voice" -> tr("还没有这种语言的语音：{0}。没有它就不会出声。", name(c.into))
                else -> tr("还缺听得懂法语和阿拉伯语的识别模型：Whisper（tiny 或 base）")
            }, fontSize = 13.sp, color = MiuixTheme.colorScheme.error)
            TextButton(if (st.speechBusy) tr("正在导入…") else when (m) { "file" -> tr("导入翻译文件"); "voice" -> tr("导入语音文件夹"); else -> tr("导入模型文件夹") }, enabled = !st.speechBusy,
                onClick = { if (m == "file") file.launch(arrayOf("*/*")) else folder.launch(null) }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColorsPrimary())
        }
        TextButton(tr("模型下载链接"), onClick = { open("links") }, modifier = Modifier.fillMaxWidth())
    }
}
