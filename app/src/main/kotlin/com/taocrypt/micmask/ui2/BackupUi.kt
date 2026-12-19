package com.taocrypt.micmask.ui2

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.L
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.UiState
import com.taocrypt.micmask.backup.BackupCodec
import com.taocrypt.micmask.backup.BackupFolder
import com.taocrypt.micmask.backup.BackupManager
import com.taocrypt.micmask.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

private fun sizeText(b: Long) = if (b >= 1048576) "%.1f MB".format(b / 1048576.0) else "${(b + 1023) / 1024} KB"

/** Settings → Other → "Backup & Restore" (below the battery allowlist): purely local, location chosen via SAF, a single zip, no models */
@Composable
fun BackupRestorePreference(vm: MainViewModel, st: UiState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<BackupCodec.Unpacked?>(null) }
    var restarted by remember { mutableStateOf(false) }
    var what by remember { mutableStateOf(BackupManager.What()) }

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = tr("正在备份…")
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { BackupManager.backup(ctx, uri, what) } }
            busy = null
            r.onSuccess { d ->
                vm.toast(tr("备份完成：{0} 项设置、{1} 个文件，共 {2}", d.manifest.prefs.values.sum(), d.manifest.roots.values.sumOf { it.files }, sizeText(d.bytes)))
            }.onFailure {
                L.w("Backup & restore: backup failed ${it.javaClass.simpleName}")
                vm.toast(tr("备份失败：{0}", it.message ?: it.javaClass.simpleName))
            }
        }
    }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = tr("正在读取备份…")
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { BackupManager.inspect(ctx, uri) } }
            busy = null
            r.onSuccess { pending = it }.onFailure {
                L.w("Backup & restore: reading the backup failed ${it.javaClass.simpleName}")
                vm.toast(if (it is BackupCodec.BadBackup) tr("不是有效的 MicMask 备份文件") else tr("读取备份失败：{0}", it.message ?: it.javaClass.simpleName))
            }
        }
    }

    ArrowPreference(title = tr("备份与恢复"), help = "备份与恢复", summary = tr("把设置、预设、录音和音效存成一个文件，或从文件恢复"), onClick = { menu = true })

    if (menu) WindowDialog(show = true, title = tr("备份与恢复"),
        summary = tr("备份全部自定义内容：设置、用户预设、模型仓库地址、音色别名与排序、音效、声纹录入、常用语音。不含模型和音色文件，也不含日志、录音和输出。文件只保存在你选的位置，不会上传。"),
        onDismissRequest = { if (busy == null) menu = false }) {
        Column {
            busy?.let { Text(it, fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(bottom = 8.dp)) }
            WhatRows(what) { what = it }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(tr("备份到文件"), enabled = busy == null && !what.nothing, onClick = { saver.launch(BackupManager.defaultName()) }, modifier = Modifier.weight(1f))
                TextButton(tr("从文件恢复"), enabled = busy == null, onClick = { opener.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*")) }, modifier = Modifier.weight(1f))
            }
            TextButton(tr("关闭"), enabled = busy == null, onClick = { menu = false }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }

    BackupFolderPreference(vm) { pending = it }
    ResetPreference(vm, st) { restarted = true }

    pending?.let { u ->
        val m = u.manifest
        val running = st.liveOn || com.taocrypt.micmask.inject.MicInjector.liveOn
        val c = m.counts
        WindowDialog(show = true, title = tr("从备份恢复"), onDismissRequest = { if (busy == null) { pending = null; BackupManager.discard(ctx) } }) {
            Column {
                val lines = buildList {
                    add(tr("备份时间：{0}", m.createdAt.ifBlank { "?" }))
                    add(tr("来自版本：{0}", m.appVersionName))
                    add(tr("设置项：{0} 个（其中用户预设 {1} 个、模型仓库 {2} 个、音色别名 {3} 个）",
                        u.prefs.values.sumOf { it.size }, c["userPresets"] ?: 0, c["repos"] ?: 0, c["voiceAliases"] ?: 0))
                    add(tr("音效 {0} 个文件 · 声纹 {1} 个文件 · 常用语音 {2} 个文件",
                        u.files["sounds"].orEmpty().size, u.files["voiceprint"].orEmpty().size, u.files["tts_library"].orEmpty().size))
                }
                Text(lines.joinToString("\n"), fontSize = 14.sp)
                if (BackupManager.fromNewer(m)) Text(tr("这个备份来自更新的版本，本机版本不认识的设置会被忽略，其余照常恢复。"),
                    fontSize = 13.sp, color = MiuixTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                if (running) Text(tr("变声正在运行，恢复前会先停止变声。"), fontSize = 13.sp, color = MiuixTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                Text(tr("恢复会覆盖本机当前的设置、预设、音效、声纹和常用语音（已下载的模型不受影响），完成后需要重启 App。"),
                    fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(top = 8.dp))
                busy?.let { Text(it, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)) }
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(tr("取消"), enabled = busy == null, onClick = { pending = null; BackupManager.discard(ctx) }, modifier = Modifier.weight(1f))
                    TextButton(tr("恢复"), enabled = busy == null, onClick = {
                        if (running) { L.i("Backup & restore: stopping voice changing before restore"); vm.stopAll() }
                        busy = tr("正在恢复…")
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { runCatching { BackupManager.apply(ctx, u) } }
                            busy = null; pending = null
                            r.onSuccess { menu = false; restarted = true }.onFailure {
                                L.w("Backup & restore: restore failed ${it.javaClass.simpleName}")
                                BackupManager.discard(ctx)
                                vm.toast(tr("恢复失败：{0}。部分内容可能已写入，建议重新恢复一次", it.message ?: it.javaClass.simpleName))
                            }
                        }
                    }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }

    // Restore finished: a restart is required (the settings in memory are still old and could write the old values back if used), cannot be dismissed
    if (restarted) WindowDialog(show = true, title = tr("完成"), summary = tr("需要重启 App 才能生效。"), onDismissRequest = {}) {
        TextButton(tr("立即重启"), onClick = { BackupManager.restart(ctx) }, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.textButtonColorsPrimary())
    }
}

@Composable
private fun WhatRows(w: BackupManager.What, voiceprint: Boolean = true, set: (BackupManager.What) -> Unit) {
    SwitchPreference(checked = w.settings, onCheckedChange = { set(w.copy(settings = it)) }, title = tr("设置"), help = "备份与恢复")
    SwitchPreference(checked = w.presets, onCheckedChange = { set(w.copy(presets = it)) }, title = tr("预设"), help = "备份与恢复")
    SwitchPreference(checked = w.sounds, onCheckedChange = { set(w.copy(sounds = it)) }, title = tr("录音和音效"), help = "备份与恢复")
    if (voiceprint) SwitchPreference(checked = w.voiceprint, onCheckedChange = { set(w.copy(voiceprint = it)) }, title = tr("声纹"), help = "备份声纹", summary = tr("能认出你的数据，拿到文件的人都能读"))
}

/** A folder that always holds the newest settings, presets and recordings */
@Composable
private fun BackupFolderPreference(vm: MainViewModel, restore: (BackupCodec.Unpacked) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }; var gen by remember { mutableStateOf(0) }
    val folder = remember(gen, open) { BackupFolder.name(ctx) }
    val sp = com.taocrypt.micmask.Prefs.main(ctx)
    /** [work] off the main thread; its result is the message to show */
    fun run(work: () -> String?) { busy = true
        scope.launch { val r = withContext(Dispatchers.IO) { runCatching(work) }; busy = false; gen++
            r.onSuccess { if (it != null) vm.toast(it) }.onFailure { L.w("Backup folder: ${it.javaClass.simpleName}"); vm.toast(tr("备份文件夹出错：{0}", it.message ?: it.javaClass.simpleName)) } } }
    fun save() = run { BackupFolder.backup(ctx).let { tr("已备份：设置、预设和 {0} 个新录音", it.recordings) } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u -> if (u != null) { runCatching { BackupFolder.pick(ctx, u) }.onSuccess { save() }.onFailure { vm.toast(tr("备份文件夹出错：{0}", it.message ?: "")) } } }
    ArrowPreference(title = tr("备份文件夹"), help = "备份文件夹", summary = if (folder.isEmpty()) tr("选一个文件夹，存放设置、预设和录音") else folder, onClick = { open = true })
    if (open) WindowDialog(show = true, title = tr("备份文件夹"), summary = folder.ifEmpty { tr("还没有选择文件夹") }, onDismissRequest = { if (!busy) open = false }) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (busy) Text(tr("正在处理…"), fontSize = 13.sp)
            if (folder.isNotEmpty()) {
                val last = remember(gen) { BackupFolder.last(ctx) }
                if (last > 0) Text(tr("上次备份：{0}", java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(last))), fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                var auto by remember { mutableStateOf(sp.getBoolean(BackupFolder.AUTO, false)) }; var vp by remember { mutableStateOf(sp.getBoolean(BackupFolder.VOICEPRINT, false)) }
                SwitchPreference(checked = auto, onCheckedChange = { auto = it; sp.edit().putBoolean(BackupFolder.AUTO, it).apply() }, title = tr("每天自动备份"), help = "每天自动备份", summary = tr("每天第一次打开 MicMask 时，保留最近 5 份"))
                SwitchPreference(checked = vp, onCheckedChange = { vp = it; sp.edit().putBoolean(BackupFolder.VOICEPRINT, it).apply() }, title = tr("声纹"), help = "备份声纹", summary = tr("能认出你的数据，拿到文件的人都能读"))
                TextButton(tr("立即备份"), enabled = !busy, onClick = { save() }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColorsPrimary())
                fun back(part: String) { busy = true
                    scope.launch { val r = withContext(Dispatchers.IO) { runCatching { BackupFolder.newest(ctx, part)?.let { BackupManager.inspect(ctx, it) } } }; busy = false
                        r.onSuccess { if (it == null) vm.toast(tr("文件夹里没有备份")) else { open = false; restore(it) } }.onFailure { vm.toast(tr("读取备份失败：{0}", it.message ?: it.javaClass.simpleName)) } } }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("恢复设置"), enabled = !busy, onClick = { back(BackupCodec.SETTINGS) }, modifier = Modifier.weight(1f))
                    TextButton(tr("恢复预设"), enabled = !busy, onClick = { back(BackupCodec.PRESETS) }, modifier = Modifier.weight(1f))
                }
                TextButton(tr("恢复录音"), enabled = !busy, onClick = { run { BackupFolder.restoreRecordings(ctx).let { vm.refreshSounds(); tr("已恢复 {0} 个录音", it) } } }, modifier = Modifier.fillMaxWidth())
            }
            TextButton(if (folder.isEmpty()) tr("选择文件夹") else tr("换一个文件夹"), enabled = !busy, onClick = { picker.launch(null) }, modifier = Modifier.fillMaxWidth())
            TextButton(tr("关闭"), enabled = !busy, onClick = { open = false }, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** Back to the defaults: one part of the app or everything */
@Composable
private fun ResetPreference(vm: MainViewModel, st: UiState, done: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }
    ArrowPreference(title = tr("恢复默认设置"), help = "恢复默认设置", summary = tr("只重置一部分或全部；可以撤销"), onClick = { open = true })
    if (open) WindowDialog(show = true, title = tr("恢复默认设置"), summary = tr("重置前会自动备份，之后可以撤销。"), onDismissRequest = { if (!busy) open = false }) {
        var r by remember { mutableStateOf(BackupManager.Reset()) }
        fun go(work: () -> Unit) { if (st.liveOn || com.taocrypt.micmask.inject.MicInjector.liveOn) vm.stopAll(); busy = true
            scope.launch { val x = withContext(Dispatchers.IO) { runCatching(work) }; busy = false
                x.onSuccess { open = false; done() }.onFailure { L.w("Reset failed: ${it.javaClass.simpleName}"); vm.toast(tr("重置失败：{0}", it.message ?: it.javaClass.simpleName)) } } }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val parts = listOf(null) + BackupCodec.Section.entries
            val names = listOf(tr("全部设置"), tr("变声和匿名"), tr("麦克风和输出"), tr("AI 变声"), tr("语音合成和转写"), tr("外观和悬浮窗"))
            WindowDropdownPreference(items = names, selectedIndex = parts.indexOf(r.sections?.single()), title = tr("要重置的部分"), help = "恢复默认设置", onSelectedIndexChange = { i -> r = r.copy(sections = parts[i]?.let { setOf(it) }) })
            SwitchPreference(checked = r.presets, onCheckedChange = { r = r.copy(presets = it) }, title = tr("删除我的预设"), help = "重置时删除")
            SwitchPreference(checked = r.sounds, onCheckedChange = { r = r.copy(sounds = it) }, title = tr("删除录音和音效"), help = "重置时删除")
            SwitchPreference(checked = r.voiceprint, onCheckedChange = { r = r.copy(voiceprint = it) }, title = tr("删除声纹"), help = "重置时删除")
            SwitchPreference(checked = r.models, onCheckedChange = { r = r.copy(models = it) }, title = tr("删除音色和模型"), help = "重置时删除", summary = tr("无法撤销，需要重新导入"))
            TextButton(if (busy) tr("正在处理…") else tr("重置"), enabled = !busy, onClick = { go { BackupManager.reset(ctx, r) } }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColorsPrimary())
            if (remember { BackupManager.undoFile(ctx).exists() }) TextButton(tr("撤销上次重置"), enabled = !busy, onClick = { go { BackupManager.undoReset(ctx) } }, modifier = Modifier.fillMaxWidth())
            TextButton(tr("取消"), enabled = !busy, onClick = { open = false }, modifier = Modifier.fillMaxWidth())
        }
    }
}
