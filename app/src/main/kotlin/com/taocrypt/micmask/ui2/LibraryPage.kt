package com.taocrypt.micmask.ui2

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.RecFilter
import com.taocrypt.micmask.RecInfo
import com.taocrypt.micmask.SoundBoard
import com.taocrypt.micmask.UiState
import com.taocrypt.micmask.speech.SpeechKind
import com.taocrypt.micmask.tr
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

private fun sourceName(s: String) = when (s) { RecInfo.BASIC -> tr("普通变声"); RecInfo.AI -> tr("AI 变声"); RecInfo.TTS -> tr("语音合成"); else -> tr("导入的") }
private fun length(s: SoundBoard.Sound) = (s.durMs / 1000).let { "%d:%02d".format(it / 60, it % 60) }
private fun groupName(pack: String) = pack.removePrefix(SoundBoard.REC)
private fun recordings(st: UiState) = st.sounds.filter { SoundBoard.isRec(it.pack) }

@Composable
private fun Chips(title: String, values: List<String>, sel: String?, name: (String) -> String = { it }, set: (String?) -> Unit) {
    if (values.isEmpty()) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        values.forEach { v -> TextButton(name(v), onClick = { set(if (sel == v) null else v) }, colors = if (sel == v) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors()) }
    }
}

/** Sounds page → "Recordings": make new ones, filter, play, edit */
internal fun LazyListScope.libraryItems(vm: MainViewModel, st: UiState) {
    item(key = "lib_new") {
        var ai by rememberSaveable { mutableStateOf(st.liveMode == 0) }
        Column {
            HelpTitle("新录音")
            Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("用现在的变声设置录一段："), fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(false to tr("普通变声"), true to tr("AI 变声")).forEach { (v, n) -> TextButton(n, onClick = { ai = v }, modifier = Modifier.weight(1f), colors = if (ai == v) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors()) }
                    }
                }
                if (st.liveOn) Text(tr("先停止实时变声，再在这里录音。"), Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), fontSize = 13.sp) else ClipRecorder(vm, st, if (ai) 0 else 1, auto = false)
                if (st.clipFile != null && !st.clipBusy && !st.recording) Row(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("试听"), onClick = { vm.clipPlay(if (ai) 0 else 1) }, modifier = Modifier.weight(1f))
                    TextButton(tr("存到录音库"), onClick = { vm.saveClip() }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
            HelpTitle("朗读")
            Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp)) { SpeakPanel(vm, st, Modifier.padding(16.dp)) }
        }
    }
    val all = recordings(st); val f = st.recFilter; val shown = all.filter { f.fits(it) }
    item(key = "lib_filter") {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            HelpTitle("录音库", tr("录音库  {0}/{1}", shown.size, all.size))
            if (all.isEmpty()) Card(Modifier.fillMaxWidth().padding(PagePad)) { Text(tr("还没有录音。在上面录一段，或者让它朗读一段文字。"), Modifier.padding(16.dp), fontSize = 13.sp) }
            Chips(tr("分组"), all.map { it.pack }.distinct(), f.group, ::groupName) { vm.setRecFilter(f.copy(group = it)) }
            Chips(tr("标签"), all.flatMap { it.info?.tags.orEmpty() }.distinctBy { it.lowercase() }.sorted(), f.tag) { vm.setRecFilter(f.copy(tag = it)) }
            Chips(tr("来源"), all.mapNotNull { it.info?.source }.distinct(), f.source, ::sourceName) { vm.setRecFilter(f.copy(source = it)) }
            Chips(tr("声音"), all.mapNotNull { it.info?.voice?.ifEmpty { null } }.distinct(), f.voice) { vm.setRecFilter(f.copy(voice = it)) }
            Chips(tr("语言"), all.mapNotNull { it.info?.lang?.ifEmpty { null } }.distinct(), f.lang) { vm.setRecFilter(f.copy(lang = it)) }
            if (!f.off) TextButton(tr("清除筛选"), onClick = { vm.setRecFilter(RecFilter()) }, modifier = Modifier.fillMaxWidth().padding(PagePad))
        }
    }
    shown.groupBy { it.pack }.forEach { (pack, list) ->
        item(key = "lib_$pack") {
            Text(groupName(pack), Modifier.padding(start = 28.dp, top = 8.dp, bottom = 4.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Card(Modifier.fillMaxWidth().padding(PagePad)) { Column(Modifier.padding(vertical = 8.dp)) { list.forEach { SoundRow(vm, st, it) } } }
        }
    }
}

/** Name and facts (tap: details), favourite, listen, send */
@Composable
private fun SoundRow(vm: MainViewModel, st: UiState, s: SoundBoard.Sound, quick: Boolean = false) {
    var open by remember(s.id) { mutableStateOf(false) }; val i = s.info ?: RecInfo(); val on = st.sfxPlaying == s.id
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.weight(1f)) {
            Text((if (i.fav) "★ " else "") + SoundBoard.label(s), fontSize = 14.sp, maxLines = 1)
            Text((listOf(length(s), i.source.ifEmpty { null }?.let(::sourceName), i.voice.ifEmpty { null }) + i.tags.map { "#$it" } + if (i.cover) tr("掩护") else null).filterNotNull().joinToString(" · "), fontSize = 12.sp, maxLines = 2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        if (!quick) { TextButton(tr("详情"), onClick = { open = true }); TextButton(if (st.sfxPreview == s.id) "■" else "▶", onClick = { vm.previewSound(s.id) }) }
        TextButton(if (on) tr("■ 停止") else tr("送麦"), onClick = { vm.playSound(s.id) }, colors = ButtonDefaults.textButtonColorsPrimary())
    }
    if (open) RecDetails(vm, s, i) { open = false }
}

@Composable
private fun RecDetails(vm: MainViewModel, s: SoundBoard.Sound, i: RecInfo, close: () -> Unit) {
    var name by remember { mutableStateOf(s.name) }; var group by remember { mutableStateOf(groupName(s.pack)) }; var tags by remember { mutableStateOf(i.tags.joinToString(", ")) }
    var fav by remember { mutableStateOf(i.fav) }; var cover by remember { mutableStateOf(i.cover) }; var talk by remember { mutableStateOf(i.talk) }; var cue by remember { mutableStateOf(i.cue) }; var sure by remember { mutableStateOf(false) }
    WindowDialog(show = true, title = tr("录音详情"), onDismissRequest = close) {
        Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val facts = listOf(tr("来源") to sourceName(i.source), tr("声音") to i.voice, tr("语言") to i.lang, tr("时长") to length(s), tr("响度") to if (i.loud != 0f) "%.0f dB".format(i.loud) else "",
                tr("日期") to if (i.created > 0) java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(i.created)) else "", tr("设置") to i.settings, tr("文字") to if (i.text.length > 200) i.text.take(200) + "…" else i.text)
            facts.filter { it.second.isNotBlank() }.forEach { (k, v) -> Text("$k: $v", fontSize = 13.sp) }
            Row(verticalAlignment = Alignment.CenterVertically) { HelpIcon("录音的文字"); TextButton(tr("显示文字"), onClick = { close(); vm.showText(s) }, modifier = Modifier.weight(1f)); CheckButton(Modifier.weight(1f)) { close(); vm.checkSound(s) } }
            TextField(value = name, onValueChange = { name = it.take(40) }, label = tr("名称"), singleLine = true)
            TextField(value = group, onValueChange = { group = it.take(36) }, label = tr("分组"), singleLine = true)
            TextField(value = tags, onValueChange = { tags = it.take(300) }, label = tr("标签，用逗号分开"), singleLine = true)
            Row(verticalAlignment = Alignment.CenterVertically) { HelpIcon("打这些字就放它"); TextField(value = cue, onValueChange = { cue = it.take(200) }, label = tr("打这些字就放它"), singleLine = true, modifier = Modifier.weight(1f)) }
            Row(verticalAlignment = Alignment.CenterVertically) { HelpIcon("朗读用这段声音"); TextButton(tr("朗读用这段声音"), onClick = { close(); vm.soundFrom(s) }, modifier = Modifier.weight(1f)) }
            SwitchPreference(checked = fav, onCheckedChange = { fav = it }, title = tr("收藏"), help = "收藏录音", summary = tr("显示在快捷录音库和悬浮窗最前面"))
            SwitchPreference(checked = cover, onCheckedChange = { cover = it }, title = tr("可用来掩护"), help = "可用来掩护")
            SwitchPreference(checked = talk, onCheckedChange = { talk = it }, title = tr("可用来填补停顿"), help = "可用来填补停顿")
            TextButton(tr("保存"), enabled = name.isNotBlank() && group.isNotBlank(), onClick = { vm.editRecording(s, name, group, i.copy(tags = RecInfo.tags(tags), fav = fav, cover = cover, talk = talk, cue = cue.trim())); close() }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColorsPrimary())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(if (sure) tr("确定删除？") else tr("删除"), onClick = { if (sure) { vm.deleteSound(s); close() } else sure = true }, modifier = Modifier.weight(1f))
                TextButton(tr("取消"), onClick = close, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** Shown wherever a recording was just made */
@Composable
internal fun SaveRecordingDialog(vm: MainViewModel, st: UiState) {
    val d = st.recDraft ?: return
    val groups = recordings(st).map { groupName(it.pack) }.distinct()
    var name by remember(d) { mutableStateOf(d.name) }; var group by remember(d) { mutableStateOf(groups.firstOrNull() ?: tr("我的录音")) }; var tags by remember(d) { mutableStateOf("") }; var lang by remember(d) { mutableStateOf(d.info.lang) }; var cover by remember(d) { mutableStateOf(false) }; var talk by remember(d) { mutableStateOf(false) }
    WindowDialog(show = true, title = tr("存到录音库"), summary = "%.1f s · ".format(d.pcm.size / SoundBoard.SR.toFloat()) + d.info.voice, onDismissRequest = { vm.dropDraft() }) {
        Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextField(value = name, onValueChange = { name = it.take(40) }, label = tr("名称"), singleLine = true)
            TextField(value = group, onValueChange = { group = it.take(36) }, label = tr("分组"), singleLine = true)
            Chips("", groups, group) { if (it != null) group = it }
            TextField(value = tags, onValueChange = { tags = it.take(300) }, label = tr("标签，用逗号分开"), singleLine = true)
            TextField(value = lang, onValueChange = { lang = it.filter(Char::isLetter).lowercase().take(3) }, label = tr("语言，例如 en、ar、fr"), singleLine = true)
            SwitchPreference(checked = cover, onCheckedChange = { cover = it }, title = tr("可用来掩护"), help = "可用来掩护")
            SwitchPreference(checked = talk, onCheckedChange = { talk = it }, title = tr("可用来填补停顿"), help = "可用来填补停顿")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(tr("取消"), onClick = { vm.dropDraft() }, modifier = Modifier.weight(1f))
                TextButton(tr("保存"), enabled = name.isNotBlank() && group.isNotBlank(), onClick = { vm.keepDraft(name, group, tags, lang, cover, talk) }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
}

/** Every mode page: the library and "Speak", one tap away */
@Composable
internal fun QuickButtons(vm: MainViewModel, st: UiState) {
    var lib by remember { mutableStateOf(false) }; var speak by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        HelpIcon("快捷录音库")
        if (st.liveOn) TextButton(if (st.coverOn) tr("■ 结束掩护") else tr("现在掩护"), onClick = { vm.coverNow() }, modifier = Modifier.weight(1f), colors = if (st.coverOn) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors())
        TextButton(tr("录音库"), onClick = { vm.refreshSounds(); lib = true }, modifier = Modifier.weight(1f))
        TextButton(tr("朗读"), onClick = { speak = true }, modifier = Modifier.weight(1f))
    }
    if (lib) WindowDialog(show = true, title = tr("录音库"), onDismissRequest = { lib = false }) {
        Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
            val fav = st.sounds.filter { it.info?.fav == true }; val rest = recordings(st).filter { it.info?.fav != true }
            if (fav.isEmpty() && rest.isEmpty()) Text(tr("还没有录音。在「音效」页的「录音」里添加。"), fontSize = 13.sp)
            fav.forEach { SoundRow(vm, st, it, quick = true) }
            rest.groupBy { it.pack }.forEach { (p, l) -> Text(groupName(p), Modifier.padding(start = 12.dp, top = 8.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold); l.forEach { SoundRow(vm, st, it, quick = true) } }
        }
    }
    if (speak) WindowDialog(show = true, title = tr("朗读"), onDismissRequest = { speak = false }) { Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) { SpeakPanel(vm, st, Modifier) } }
}

/** Typed or dictated text in a synthetic voice: into the call or into the library */
@Composable
internal fun SpeakPanel(vm: MainViewModel, st: UiState, modifier: Modifier) {
    LaunchedEffect(Unit) { vm.speechRefresh() }
    var text by rememberSaveable { mutableStateOf("") }; val q = st.quick
    val voices = st.speechModels.filter { it.kind != SpeechKind.ASR }; val chosen = voices.firstOrNull { it.rel == st.speakVoice }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u -> if (u != null) vm.speechImport(u) }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) vm.dictate() }
    fun say() { if (text.isNotBlank()) { vm.speak(text, live = true); text = "" } }
    LaunchedEffect(text, q.lang, q.sound, st.speakVoice, st.speakSpeed) { delay(600); vm.speakTyped(text) }
    LaunchedEffect(q.heard) { if (q.heard.isNotEmpty()) { text = (text.trimEnd() + " " + q.heard).trim(); vm.heardTaken() } }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (voices.isEmpty()) Text(tr("还没有语音。「模型下载链接」页有阿拉伯语、英语和法语的语音，每个约 20 MB：下载、解压，再导入文件夹。"), fontSize = 13.sp)
        else {
            TextField(value = text, onValueChange = { text = it.take(5000) }, label = tr("要朗读的文字"), maxLines = 6, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { say() }))
            if (q.read.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) { HelpIcon("读作"); Text(tr("读作：{0}", q.read), fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                HelpIcon("说话转文字")
                TextButton(when (q.hear) { 1 -> tr("■ 说完了"); 2 -> tr("正在写…"); else -> tr("说话转文字") }, enabled = q.hear != 2, onClick = { if (st.liveOn || vm.hasMicPermission()) vm.dictate() else mic.launch(android.Manifest.permission.RECORD_AUDIO) },
                    modifier = Modifier.weight(1f), colors = if (q.hear == 1) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors())
                TextButton(if (st.speakBusy) tr("正在生成…") else tr("现在说"), enabled = text.isNotBlank(), onClick = { say() }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
            if (st.speakBusy || st.sfxPlaying?.startsWith(SoundBoard.REC + "/") == true) TextButton(tr("■ 停止"), onClick = { vm.stopSpeaking() }, modifier = Modifier.fillMaxWidth())
            // recordings beside the text: one tap plays them
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                HelpIcon("朗读旁边的录音")
                val recs = remember(st.sounds) { recordings(st).sortedWith(compareByDescending<SoundBoard.Sound> { it.info?.fav == true }.thenByDescending { it.info?.cue.orEmpty().isNotEmpty() }).take(20) }
                if (recs.isEmpty()) Text(tr("还没有录音。在「音效」页的「录音」里添加。"), fontSize = 13.sp)
                recs.forEach { r -> val on = st.sfxPlaying == r.id; TextButton((if (on) "■ " else "▶ ") + SoundBoard.label(r), onClick = { vm.playSound(r.id) }, colors = if (on) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors()) }
            }
            if (st.liveOn) SwitchPreference(checked = st.micOff, onCheckedChange = { vm.setMicOff(it) }, title = tr("朗读时关掉我的声音"), help = "朗读时关掉我的声音")
            SwitchPreference(checked = q.now, onCheckedChange = { vm.setQuick(q.copy(now = it)) }, title = tr("说完马上朗读"), help = "说完马上朗读")
            Row(verticalAlignment = Alignment.CenterVertically) { HelpIcon("朗读的语言")
                Chips(tr("语言"), listOf("", "ar", "en", "fr"), q.lang, { when (it) { "ar" -> tr("阿拉伯语"); "en" -> tr("英语"); "fr" -> tr("法语"); else -> tr("自动") } }) { vm.setQuick(q.copy(lang = it.orEmpty())) } }
            WindowDropdownPreference(items = listOf(tr("自动：每种语言用自己的语音")) + voices.map { (if (it.lang.isNotEmpty()) "[${it.lang}] " else "") + it.name.removePrefix("vits-piper-") }, selectedIndex = voices.indexOf(chosen) + 1,
                title = tr("朗读用的语音"), help = "朗读用的语音", onSelectedIndexChange = { vm.setSpeak(voice = voices.getOrNull(it - 1)?.rel.orEmpty()) })
            val own = remember(st.liveVoices, q.sound) { vm.cloned() }
            if (own.isNotEmpty()) WindowDropdownPreference(items = listOf(tr("语音自己的声音")) + own.map { it.second }, selectedIndex = own.indexOfFirst { it.first == q.sound } + 1,
                title = tr("听起来像"), help = "听起来像", onSelectedIndexChange = { vm.setQuick(q.copy(sound = own.getOrNull(it - 1)?.first.orEmpty())) })
            LabeledSlider("朗读语速", "%.2f×".format(st.speakSpeed), null, st.speakSpeed, 0.5f..2f) { vm.setSpeak(speed = snapTo(it, 0.05f)) }
            if (chosen?.kind == SpeechKind.KOKORO)
                TextField(value = st.speakSid.toString(), onValueChange = { v -> vm.setSpeak(sid = v.filter(Char::isDigit).take(4).toIntOrNull() ?: 0) }, label = tr("说话人编号（多说话人语音）"), singleLine = true)
            TextButton(tr("存到录音库"), enabled = text.isNotBlank() && !st.speakBusy, onClick = { vm.speak(text, live = false) }, modifier = Modifier.fillMaxWidth())
        }
        TextButton(if (st.speechBusy) tr("正在导入…") else tr("导入语音文件夹"), enabled = !st.speechBusy, onClick = { pick.launch(null) }, modifier = Modifier.fillMaxWidth())
    }
}
