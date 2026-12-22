package com.taocrypt.micmask.ui2

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.taocrypt.micmask.ProcWatch
import com.taocrypt.micmask.inject.MicInjector
import com.taocrypt.micmask.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val PKG = "com.taocrypt.micmask"
/** [title] = the app's name, [kind] 1 app, 2 system, 3 MicMask */
private class Shown(val r: ProcWatch.Row, val title: String, val kind: Int)

private fun shown(r: ProcWatch.Row, mine: Set<Int>): Shown {
    val kind = if (r.pid in mine || r.parent in mine) 3 else if (r.uid % 100_000 >= 10_000) 1 else 2
    return Shown(r, if (r.parent != 0) job(r.name) else if (kind == 1) MicInjector.appLabel(r.name.substringBefore(':')) else if (kind == 3) if (r.uid % 100_000 >= 10_000) tr("MicMask 界面") else tr("MicMask 变声进程") else r.name, kind)
}
/** What MicMask's threads do; unknown ones keep their name */
private fun job(thread: String) = when {
    thread == "live-pitch" -> tr("测音高"); thread == "gpu-voc" -> tr("显卡（GPU）")
    thread == "live-feat" || thread.endsWith("-feat") -> tr("听懂你说的话"); thread == "live-syn" || thread.endsWith("-syn") -> tr("生成新的声音")
    else -> thread
}

/** All processes of the phone, refreshed while the page is open */
@Composable
internal fun ProcsPage() {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val life = LocalLifecycleOwner.current
    var list by remember { mutableStateOf<List<Shown>>(emptyList()) }
    var all by remember { mutableStateOf(true) }   // false = only MicMask's own could be read
    var msg by remember { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }
    var kind by rememberSaveable { mutableIntStateOf(0) }; var byMemory by rememberSaveable { mutableStateOf(false) }
    val local = remember { ProcWatch.onPhone() }
    LaunchedEffect(life) {
        life.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val (rows, every) = withContext(Dispatchers.IO) {
                    val far = MicInjector.procs(); val rows = far ?: local.sample()
                    val mine = rows.filter { it.parent == 0 && it.name.startsWith(PKG) }.map { it.pid }.toSet() + rows.map { it.parent }.filter { it != 0 }
                    rows.map { shown(it, mine) } to rows.any { it.pid == 1 }   // process 1 is only visible to those who may see all
                }
                val first = rows.none { it.r.cpu >= 0 }
                list = rows; all = every
                delay(if (first) 800L else 3000L)   // the first look has nothing to compare with
            }
        }
    }
    val dim = MiuixTheme.colorScheme.onSurfaceVariantSummary
    // A thread belongs under MicMask only: elsewhere it would count its process twice
    val rows = list.filter { if (kind == 3) it.kind == 3 && (it.r.parent == 0 || it.r.cpu >= 0.05f) else it.r.parent == 0 && (kind == 0 || it.kind == kind) }
        .sortedWith(if (byMemory) compareByDescending { it.r.mb } else compareByDescending<Shown> { it.r.cpu }.thenByDescending { it.r.mb })
    LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp)) {
        item { com.taocrypt.micmask.ui2.chrome.ChromeTopSpacer() }
        item {
            ControlHead("全部进程", tr("{0} 个 · 处理器共 {1}%", rows.count { it.r.parent == 0 }, "%.0f".format(rows.filter { it.r.parent == 0 }.sumOf { it.r.cpu.coerceAtLeast(0f).toDouble() })))
            if (!all) {
                Text(msg.ifEmpty { tr("Android 只让应用看到自己的进程。启动 MicMask 的变声进程（Shizuku 或 ROOT）后，就能看到手机上的全部进程") }, fontSize = 13.sp)
                TextButton(if (busy) tr("正在启动…") else tr("显示全部进程"), enabled = !busy, colors = ButtonDefaults.textButtonColorsPrimary(), modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), onClick = {
                    busy = true; scope.launch { msg = withContext(Dispatchers.IO) { MicInjector.connect(ctx) }.orEmpty(); busy = false }
                })
            }
            SchedChips(listOf(0 to tr("全部"), 1 to tr("应用"), 2 to tr("系统"), 3 to "MicMask"), kind) { kind = it }
            SchedChips(listOf(0 to tr("按处理器"), 1 to tr("按内存")), if (byMemory) 1 else 0) { byMemory = it == 1 }
        }
        items(rows) { s ->
            Row(Modifier.fillMaxWidth().padding(start = if (s.r.parent != 0) 16.dp else 0.dp, top = 10.dp)) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(s.title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${s.r.name} · ${s.r.pid}", fontSize = 11.sp, color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text((if (s.r.cpu < 0) "…" else "%.1f%%".format(s.r.cpu)) + if (s.r.parent == 0) "  " + tr("{0} MB", s.r.mb) else "", fontSize = 14.sp)
            }
        }
    }
}
