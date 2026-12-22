package com.taocrypt.micmask.ui2

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.inject.Expr
import com.taocrypt.micmask.inject.FxSpec
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/** One entry of a help list: a preset, an emotion, … with what it sounds like and the settings it changes */
internal class HelpItem(val title: String, val about: String, val changes: String)

private fun titleOf(help: String) = tr(help.substringAfter(':'))

/** The "?" next to a control: opens what it is, what it does and a tip from [HELP]; [items] adds a list (built only when opened) */
@Composable
internal fun HelpIcon(help: String, modifier: Modifier = Modifier, title: String = titleOf(help),
                      tint: Color = MiuixTheme.colorScheme.onSurfaceVariantSummary, items: () -> List<HelpItem> = { emptyList() }) {
    var open by remember { mutableStateOf(false) }
    Box(modifier.size(width = 34.dp, height = 30.dp).clip(CircleShape).clickable(role = Role.Button) { open = true }
        .semantics { contentDescription = tr("{0}：说明", title) }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(18.dp).border(1.dp, tint, CircleShape), contentAlignment = Alignment.Center) {
            Text("?", Modifier.clearAndSetSemantics { }, fontSize = 11.sp, lineHeight = 11.sp, fontWeight = FontWeight.SemiBold, color = tint)
        }
    }
    if (open) HelpDialog(title, HELP[help], items) { open = false }
}

@Composable
private fun HelpDialog(title: String, h: Help?, items: () -> List<HelpItem>, onDismiss: () -> Unit) {
    val dim = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val list = remember { items() }
    @Composable fun Part(head: String, body: String) {
        Text(head, Modifier.padding(top = 10.dp), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MiuixTheme.colorScheme.primary)
        Text(body, Modifier.padding(top = 2.dp), fontSize = 14.sp)
    }
    WindowDialog(show = true, title = title, onDismissRequest = onDismiss) {
        Column {
            Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                if (h != null) {
                    Part(tr("这是什么"), h.what)
                    Part(tr("有什么作用"), h.does)
                    if (h.tip.isNotEmpty()) Part(tr("小提示"), h.tip)
                }
                list.forEach {
                    Text(it.title, Modifier.padding(top = 14.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    if (it.about.isNotEmpty()) Text(it.about, fontSize = 13.sp)
                    if (it.changes.isNotEmpty()) Text(it.changes, fontSize = 12.sp, color = dim)
                }
            }
            TextButton(tr("知道了"), onClick = onDismiss, modifier = Modifier.fillMaxWidth().padding(top = 14.dp), colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }
}

/** Section title with a help button at the right edge */
@Composable
internal fun HelpTitle(help: String, title: String = titleOf(help), items: () -> List<HelpItem> = { emptyList() }) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SmallTitle(title, Modifier.weight(1f))
        HelpIcon(help, Modifier.padding(end = 20.dp), title, items = items)
    }
}

/**
 * Head row of a slider or choice: help button, name, value. [onValue] = tapping the value types a number;
 * [onReset] is passed only while the value differs from its default: it shows "Reset" and highlights the value.
 */
@Composable
internal fun ControlHead(help: String, value: String = "", modifier: Modifier = Modifier, title: String = titleOf(help), bold: Boolean = false,
                         onReset: (() -> Unit)? = null, onValue: (() -> Unit)? = null) {
    val primary = MiuixTheme.colorScheme.primary
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        // The circle sits centred in its wider touch area: shift it so it lines up with the slider below
        HelpIcon(help, Modifier.offset(x = (-8).dp), title)
        Text(title, Modifier.weight(1f).offset(x = (-8).dp), fontSize = if (bold) 16.sp else 14.sp, fontWeight = if (bold) FontWeight.SemiBold else null)
        if (onReset != null) Text(tr("重置"), Modifier.clip(CircleShape).clickable(onClick = onReset).padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, color = primary)
        if (value.isNotEmpty()) Text(value, if (onValue != null) Modifier.clip(CircleShape).clickable(onClick = onValue).padding(horizontal = 6.dp, vertical = 4.dp) else Modifier,
            fontSize = 14.sp, color = if (onReset != null) primary else MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

// ---- miuix preference rows with a mandatory help key: leaving it out does not compile

@Composable
internal fun SwitchPreference(checked: Boolean, onCheckedChange: (Boolean) -> Unit, title: String, help: String, summary: String? = null, enabled: Boolean = true) =
    top.yukonga.miuix.kmp.preference.SwitchPreference(checked = checked, onCheckedChange = onCheckedChange, title = title, summary = summary, enabled = enabled,
        startAction = { HelpIcon(help, title = title) })

@Composable
internal fun ArrowPreference(title: String, help: String, summary: String? = null, enabled: Boolean = true, onClick: () -> Unit) =
    top.yukonga.miuix.kmp.preference.ArrowPreference(title = title, summary = summary, enabled = enabled, onClick = onClick,
        startAction = { HelpIcon(help, title = title) })

@Composable
internal fun WindowDropdownPreference(items: List<String>, selectedIndex: Int, title: String, help: String, summary: String? = null, enabled: Boolean = true,
                                      itemEnabled: ((Int) -> Boolean)? = null, onSelectedIndexChange: (Int) -> Unit) =
    com.taocrypt.micmask.ui2.chrome.GlassDropdownPreference(items = items, selectedIndex = selectedIndex, title = title, summary = summary, enabled = enabled, itemEnabled = itemEnabled,
        startAction = { HelpIcon(help, title = title) }, onSelectedIndexChange = onSelectedIndexChange)

// ---- help lists: every choice with its description and the settings it changes

internal fun presetHelp(name: String, about: String, fx: FloatArray, semis: Float = 0f) = HelpItem(tr(name), about, buildList {
    if (semis != 0f) add(tr("音调") + " " + tr("{0} 半音", fmtSigned(semis)))
    FxSpec.ALL.forEach { if (fx[it.idx] != it.def) add("${tr(it.label)} ${specShow(it, fx[it.idx])}") }
}.joinToString(" · "))

internal fun exprHelp(list: List<Expr>) = list.map { e ->
    HelpItem("${e.emoji} ${tr(e.key)}", EXPR_ABOUT[e.key].orEmpty(),
        e.delta.entries.joinToString(" · ") { (i, d) -> FxSpec.ALL[i].let { "${tr(it.label)} ${fmtSigned(specToDisplay(it, d))} ${unitName(it)}" } })
}
