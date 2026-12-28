package com.taocrypt.micmask.ui2

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.UiState
import com.taocrypt.micmask.speech.SoundAlarm
import com.taocrypt.micmask.speech.Telltale
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Settings → Privacy: background sounds that tell where the user is */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AlarmRows(vm: MainViewModel, st: UiState) {
    WindowDropdownPreference(items = listOf(tr("关"), tr("提醒我"), tr("静音，直到声音结束")), selectedIndex = st.alarmMode, title = tr("背景声警报"), help = "背景声警报",
        summary = if (st.alarmMode == 2) tr("有这种声音时对方听到静音。你的声音会晚 {0} 秒", "%.1f".format(SoundAlarm.DELAY_S)) else tr("警笛、火车、狗叫等声音会暴露你在哪里：听到就震动提醒你"),
        onSelectedIndexChange = { vm.setAlarm(mode = it) })
    if (st.alarmMode != 0) Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
        ControlHead("alarm:要留意的声音")
        FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Telltale.entries.forEach { t -> val on = t.name in st.alarmKinds
                TextButton(tr(t.label), onClick = { vm.setAlarm(kinds = if (on) st.alarmKinds - t.name else st.alarmKinds + t.name) }, modifier = Modifier.semantics { selected = on },
                    colors = if (on) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors()) }
        }
        if (st.alarmKinds.isEmpty()) Text(tr("没有选任何声音，警报不起作用"), Modifier.padding(top = 6.dp), fontSize = 12.sp, color = MiuixTheme.colorScheme.error)
    }
}
