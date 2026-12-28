package com.taocrypt.micmask.ui2

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.Contact
import com.taocrypt.micmask.ContactVoices
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.UiState
import com.taocrypt.micmask.contact
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

private fun kinds() = listOf(tr("女声"), tr("男声"), tr("都行"))
private fun strengths() = listOf(tr("轻度"), tr("适中"), tr("强烈"))

/** Basic page: who you are talking to. Everybody in the list has a secret voice of their own that stays the same ([ContactVoices]) */
@Composable
internal fun ContactsSection(vm: MainViewModel, st: UiState) {
    var adding by remember { mutableStateOf(false) }; var edit by remember { mutableStateOf<Contact?>(null) }
    val now = st.contact
    Column {
        HelpTitle("联系人")
        TileGroup((if (st.contacts.isEmpty()) emptyList() else listOf(Tile(tr("不指定"), now == null) { vm.pickContact(null) })) +
            st.contacts.map { c -> Tile(c.name, c == now, sub = kinds()[c.base] + " · " + strengths()[c.level], onLong = { edit = c }) { vm.pickContact(c) } } +
            Tile(tr("＋ 添加联系人"), false, accent = true) { adding = true }, st.gridLayout)
        val left = st.contactSel   // the voice was his or hers before it was changed by hand
        Text(when {
            st.contacts.isEmpty() -> tr("给经常通话的人起个名字：每个人每次听到的都是同一个声音，每个人的声音都不一样。")
            now != null -> tr("「{0}」每次听到的都是这个声音。", now.name)
            left != null -> tr("你改了声音，现在没有选中联系人。点「{0}」就能换回原来的声音。", left.name)
            else -> tr("通话前先点名字。")
        } + if (st.contacts.isEmpty()) "" else " " + tr("长按名字可以改名或删除。"),
            Modifier.padding(horizontal = 24.dp, vertical = 4.dp), fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
    if (adding) {
        var name by remember { mutableStateOf("") }; var base by remember { mutableIntStateOf(0) }; var level by remember { mutableIntStateOf(1) }
        WindowDialog(show = true, title = tr("添加联系人"), summary = tr("名字你自己输入，只留在这个应用里，不会读取通讯录。"), onDismissRequest = { adding = false }) {
            Column {
                TextField(value = name, onValueChange = { name = it.take(ContactVoices.NAME_MAX) }, label = tr("名称"), singleLine = true)
                HelpTitle("contact:声音类型"); PresetRow(kinds(), kinds()[base]) { base = it }
                HelpTitle("contact:预设强度"); PresetRow(strengths(), strengths()[level]) { level = it }
                Buttons({ adding = false }, tr("添加"), name.isNotBlank()) { vm.addContact(name, base, level); adding = false }
            }
        }
    }
    edit?.let { c ->
        var name by remember(c) { mutableStateOf(c.name) }; var sure by remember(c) { mutableStateOf(false) }
        WindowDialog(show = true, title = c.name, onDismissRequest = { edit = null }) {
            Column {
                if (sure) {
                    Text(tr("删除「{0}」？这个声音再也找不回来，以后重新添加也会是另一个声音。", c.name), fontSize = 14.sp, color = MiuixTheme.colorScheme.error)
                    Buttons({ edit = null }, tr("删除"), true) { vm.deleteContact(c); edit = null }
                } else {
                    TextField(value = name, onValueChange = { name = it.take(ContactVoices.NAME_MAX) }, label = tr("名称"), singleLine = true)
                    TextButton(tr("删除"), onClick = { sure = true }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                    Buttons({ edit = null }, tr("保存"), name.isNotBlank()) { vm.renameContact(c, name); edit = null }
                }
            }
        }
    }
}

@Composable
private fun Buttons(cancel: () -> Unit, ok: String, enabled: Boolean, onOk: () -> Unit) = Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    TextButton(tr("取消"), onClick = cancel, modifier = Modifier.weight(1f))
    TextButton(ok, onClick = onOk, modifier = Modifier.weight(1f), enabled = enabled, colors = ButtonDefaults.textButtonColorsPrimary())
}
