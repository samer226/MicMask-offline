package com.taocrypt.micmask.ui2

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.More
import top.yukonga.miuix.kmp.icon.extended.Redo
import top.yukonga.miuix.kmp.icon.extended.Undo
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.taocrypt.micmask.L
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.skin.SkinDoc
import com.taocrypt.micmask.skin.SkinError
import com.taocrypt.micmask.skin.SkinLayout
import com.taocrypt.micmask.skin.SkinParam
import com.taocrypt.micmask.skin.SkinRes
import com.taocrypt.micmask.skin.SkinStore
import com.taocrypt.micmask.skin.SkinView
import com.taocrypt.micmask.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * In-app mixer "style editor" (full screen dialog, since test10): the layout is fixed to the default mixer, controls are not added / removed / dragged; styles are changed per control category
 * (styles.types.<category>: color / gradient / corner radius / stroke / shadow / font / multi-state images), plus the console background (color, gradient, image / GIF / animated WebP / APNG / MP4,
 * opacity, corner radius). The live preview uses the fixed layout and renders the packed result directly with [SkinView] (same rendering and validation as the floating mixer), saves as .mkxs and enables it.
 * [copyFrom]: null = new (copy of the built-in default skin); otherwise copy that skin then change it; [editInPlace] = overwrite the original skin (only user imported / made ones).
 * Old free-layout skins still import and display as before; editing one here only changes style classes and background, the original layout stays as is.
 */
@Composable
fun SkinEditorDialog(vm: MainViewModel, copyFrom: String?, editInPlace: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var doc by remember { mutableStateOf<SkinDoc?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var rev by remember { mutableIntStateOf(0) }
    var lay by remember { mutableStateOf(SkinDoc.COMPACT) }
    var sel by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<Pair<SkinRes, SkinLayout>?>(null) }
    var busy by remember { mutableStateOf(false) }
    /** property panel rebuild counter: +1 only on undo / redo / drag end / adding or removing controls (typing in inputs only refreshes the preview, no panel rebuild, to avoid losing focus) */
    var panelGen by remember { mutableIntStateOf(0) }
    /** test13: there are unsaved changes (confirm first when going back) */
    var dirty by remember { mutableStateOf(false) }
    var askLeave by remember { mutableStateOf(false) }
    val bump: () -> Unit = { rev++; dirty = true }
    val leave: () -> Unit = { if (dirty) askLeave = true else onClose() }

    LaunchedEffect(Unit) {
        doc = withContext(Dispatchers.IO) {
            runCatching {
                val ids = vm.skinIds()
                if (copyFrom == null) {
                    // new = copy of the built-in default skin (fixed layout), only styles and background change
                    var n = 1; while ("my.skin$n" in ids) n++
                    SkinDoc.fromPackage(vm.skinBytes(SkinStore.DEFAULT_ID) ?: throw SkinError("找不到文件：{0}", SkinStore.DEFAULT_ID)).also { it.id = "my.skin$n"; it.name = tr("我的皮肤 {0}", n) }
                } else {
                    val d = SkinDoc.fromPackage(vm.skinBytes(copyFrom) ?: throw SkinError("找不到文件：{0}", copyFrom))
                    if (!editInPlace) {
                        val base = (if (copyFrom == SkinStore.DEFAULT_ID) "micmask" else d.id).take(50)
                        var n = 1; while ("$base.copy$n" in ids || "$base.copy$n" == SkinStore.DEFAULT_ID) n++
                        d.id = "$base.copy$n"; d.name = tr("{0}（副本）", d.name).take(64)
                    }
                    d
                }
            }.onFailure { L.e("Skin editor: open failed", it); err = (it as? SkinError)?.let { e -> tr(e.key, *e.args) } ?: it.message }.getOrNull()
        }
        rev++
    }
    // live preview: 150 ms after a change, pack + validate + decode, swap in on success; if validation fails show the reason and keep the previous preview
    LaunchedEffect(rev, lay) {
        val d = doc ?: return@LaunchedEffect
        delay(150)
        val r = withContext(Dispatchers.Default) {
            runCatching {
                val mem = HashMap<String, ByteArray>()
                val res = com.taocrypt.micmask.skin.SkinPackage.read(d.toZip()) { n, b -> mem[n] = b }
                val l = res.layouts[lay] ?: res.layouts.getValue(SkinDoc.COMPACT)
                SkinRes(SkinStore.Loaded(res, null, mem), SkinStore.builtin(ctx).r.styles.types, false) to l
            }
        }
        r.onSuccess { val old = preview; preview = it; err = null; old?.first?.release() }
            .onFailure { e -> err = (e as? SkinError)?.let { tr(it.key, *it.args) } ?: e.message }
    }

    // pick image / video: hand the result to pendingPick (the property panel field that wants an image)
    var pendingPick by remember { mutableStateOf<((String) -> Unit)?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u ->
        val cb = pendingPick; pendingPick = null
        val d = doc
        if (u != null && cb != null && d != null) scope.launch {
            val path = withContext(Dispatchers.IO) {
                runCatching {
                    val name = runCatching { ctx.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }.getOrNull() ?: "media"
                    val bytes = ctx.contentResolver.openInputStream(u)!!.use { s -> s.readBytes().also { require(it.size <= com.taocrypt.micmask.skin.SkinPackage.MAX_FILE) { tr("文件过大") } } }
                    val mime = ctx.contentResolver.getType(u).orEmpty()
                    val ext = name.substringAfterLast('.', "").lowercase().ifEmpty { mime.substringAfter('/').replace("jpeg", "jpg") }
                    val nm = name.substringBeforeLast('.') + "." + ext
                    runCatching { d.addMedia(nm, bytes) }.getOrElse { e -> shrinkImage(bytes, ext)?.let { d.addMedia(name.substringBeforeLast('.') + ".png", it) } ?: throw e }
                }.onFailure { e -> err = (e as? SkinError)?.let { tr(it.key, *it.args) } ?: e.message }.getOrNull()
            }
            if (path != null) { cb(path); bump() }
        }
    }
    fun pickMedia(mime: String, cb: (String) -> Unit) { pendingPick = cb; pick.launch(mime) }

    // test12: while the editor is open, temporarily hide the real floating windows (floating ball, kX mixer side square), so they do not cover the preview
    androidx.compose.runtime.DisposableEffect(Unit) { com.taocrypt.micmask.OverlayShy.push(); onDispose { com.taocrypt.micmask.OverlayShy.pop() } }
    var moreOpen by remember { mutableStateOf(false) }
    var paletteAsk by remember { mutableStateOf(false) }
    // test13: edit page immersive (edge-to-edge): the Dialog window fills the screen with no system margins, status / navigation bars transparent, content pads itself by insets;
    // status / navigation bar icons dark or light following the edit page background brightness (light background = dark icons)
    Dialog(onDismissRequest = leave, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false)) {
        val bgColor = MiuixTheme.colorScheme.background
        val topColor = MiuixTheme.colorScheme.surface
        val view = androidx.compose.ui.platform.LocalView.current
        androidx.compose.runtime.SideEffect {
            (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.let { w -> EdgeToEdge.apply(w, view, topColor.luminance() > 0.5f, bgColor.luminance() > 0.5f) }
        }
        Column(Modifier.fillMaxSize().background(bgColor)) {
            val d = doc
            // —— top bar (extends under the status bar, one background with it): back + single-line title (ellipsis) | undo / redo icons, primary save button, ⋯ (share) ——
            Row(Modifier.fillMaxWidth().background(topColor).statusBarsPadding().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = leave) { Icon(MiuixIcons.Back, tr("返回")) }
                Text(d?.name?.takeIf { it.isNotBlank() } ?: if (copyFrom == null) tr("新建皮肤") else tr("编辑皮肤"), Modifier.weight(1f).padding(horizontal = 4.dp),
                    fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = { if (d?.undo() == true) { if (sel != null && d.control(lay, sel!!) == null) sel = null; panelGen++; bump() } },
                    enabled = d?.canUndo == true && rev >= 0) { Icon(MiuixIcons.Undo, tr("撤销"), tint = if (d?.canUndo == true) MiuixTheme.colorScheme.onBackground else MiuixTheme.colorScheme.onBackground.copy(alpha = 0.3f)) }
                IconButton(onClick = { if (d?.redo() == true) { panelGen++; bump() } },
                    enabled = d?.canRedo == true && rev >= 0) { Icon(MiuixIcons.Redo, tr("重做"), tint = if (d?.canRedo == true) MiuixTheme.colorScheme.onBackground else MiuixTheme.colorScheme.onBackground.copy(alpha = 0.3f)) }
                Text(tr("保存"), Modifier.padding(horizontal = 4.dp).clip(RoundedCornerShape(16.dp)).background(if (d != null && !busy) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.primary.copy(alpha = 0.4f))
                    .clickable(enabled = d != null && !busy) {
                        val dd = d ?: return@clickable
                        busy = true
                        scope.launch {
                            val e = withContext(Dispatchers.IO) { runCatching { vm.saveEditedSkin(dd.build().first) }.getOrElse { x -> (x as? SkinError)?.let { tr(it.key, *it.args) } ?: x.message } }
                            busy = false
                            if (e == null) { dirty = false; android.widget.Toast.makeText(ctx, tr("皮肤已保存并启用"), android.widget.Toast.LENGTH_SHORT).show() } else err = e
                        }
                    }.padding(horizontal = 14.dp, vertical = 6.dp), fontSize = 14.sp, color = MiuixTheme.colorScheme.onPrimary, maxLines = 1)
                Box {
                    IconButton(onClick = { moreOpen = true }, enabled = d != null) { Icon(MiuixIcons.More, tr("更多")) }
                    if (moreOpen) androidx.compose.ui.window.Popup(alignment = Alignment.TopEnd, onDismissRequest = { moreOpen = false },
                        properties = androidx.compose.ui.window.PopupProperties(focusable = true)) {
                        Column(Modifier.padding(top = 40.dp, end = 4.dp).clip(RoundedCornerShape(12.dp)).background(MiuixTheme.colorScheme.surfaceContainer).padding(vertical = 4.dp)) {
                            @Composable fun item(t: String, on: () -> Unit) = Text(t, Modifier.clickable { moreOpen = false; on() }.padding(horizontal = 18.dp, vertical = 12.dp), fontSize = 15.sp)
                            item(tr("分享")) {
                                val dd = d ?: return@item
                                scope.launch {
                                    val e = withContext(Dispatchers.IO) { runCatching { vm.saveEditedSkin(dd.build().first) }.getOrElse { x -> (x as? SkinError)?.let { tr(it.key, *it.args) } ?: x.message } }
                                    if (e == null) vm.shareSkin(dd.id) else err = e
                                }
                            }
                            item(tr("预设配色…")) { paletteAsk = true }
                        }
                    }
                }
            }
            if (d == null) { Text(err ?: tr("正在打开…"), Modifier.padding(16.dp)); return@Column }
            // —— layout: compact state / expanded rack page (segmented control) ——
            Seg(listOf(tr("紧凑态"), tr("展开机架页")), if (lay == SkinDoc.RACK) 1 else 0) { i -> val k = if (i == 1) SkinDoc.RACK else SkinDoc.COMPACT; d.ensureLayout(k); lay = k; sel = null; bump() }
            err?.let { Text("⚠ $it", Modifier.padding(horizontal = 16.dp, vertical = 2.dp), fontSize = 12.sp, color = MiuixTheme.colorScheme.error) }
            // —— live preview (fixed layout, not selectable or draggable): left and right margins proportional to screen width (about 6%), height at most 0.8 of screen width ——
            val (lw, lh) = d.size(lay)
            BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.TopCenter) {
                val side = maxWidth.value * 0.06f
                val maxW = maxWidth.value - side * 2; val maxH = minOf(maxWidth.value * 0.8f, 320f)
                val sc = minOf(maxW / lw.toFloat(), maxH / lh.toFloat())
                val boxW = (lw * sc).toFloat().dp; val boxH = (lh * sc).toFloat().dp
                Box(Modifier.size(boxW, boxH).clip(RoundedCornerShape(8.dp)).background(Color(0xFF3A3A3C))) {
                    preview?.let { (res, l) ->
                        AndroidView(factory = { c -> android.widget.FrameLayout(c) }, modifier = Modifier.size(boxW, boxH), update = { fl ->
                            if (fl.tag !== l) {
                                fl.removeAllViews()
                                fl.addView(SkinView(fl.context, res, l, SkinPreviewHost, sc), android.widget.FrameLayout.LayoutParams(-2, -2))
                                fl.tag = l
                            }
                        })
                    }
                }
            }
            // —— control categories: horizontally scrollable segmented tabs (selected underlined; fading ends hint that more can scroll) ——
            CatTabs(sel ?: "background") { k -> sel = k; panelGen++ }
            // —— property panel ——
            Column(Modifier.fillMaxWidth().weight(1f).navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.runtime.key(panelGen, sel, lay) {
                    val cat = sel ?: "background"
                    if (cat == "background") {
                        PaletteRow { p -> d.applyPalette(p); panelGen++; bump(); android.widget.Toast.makeText(ctx, tr("已套用「{0}」，可撤销", tr(p.name)), android.widget.Toast.LENGTH_SHORT).show() }
                        BgPanel(d, lay, bump, ::pickMedia, rev)
                    } else {
                        Text(catHint(cat), fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        StylePanel({ k -> d.getType(cat, k) }, { k, v -> d.setType(cat, k, v); bump() }, cat, ::pickMedia)
                    }
                }
            }
        }
        if (askLeave) top.yukonga.miuix.kmp.window.WindowDialog(show = true, title = tr("放弃未保存的修改？"), summary = tr("还没点「保存」，返回后这次的修改会丢失。"), onDismissRequest = { askLeave = false }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(tr("继续编辑"), onClick = { askLeave = false }, modifier = Modifier.weight(1f))
                TextButton(tr("放弃并返回"), onClick = { askLeave = false; onClose() }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
        if (paletteAsk) top.yukonga.miuix.kmp.window.WindowDialog(show = true, title = tr("预设配色"), summary = tr("一键应用到全部控件类别与背景颜色；图片、尺寸、字体不变，可撤销。"), onDismissRequest = { paletteAsk = false }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PaletteRow { p -> doc?.let { dd -> dd.applyPalette(p); panelGen++; bump() }; paletteAsk = false }
                TextButton(tr("取消"), onClick = { paletteAsk = false }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/** segmented control (two or three items, equal width) */
@Composable
private fun Seg(labels: List<String>, sel: Int, onSel: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp).clip(RoundedCornerShape(12.dp)).background(MiuixTheme.colorScheme.secondaryContainer).padding(3.dp)) {
        labels.forEachIndexed { i, l ->
            val s = i == sel
            Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (s) MiuixTheme.colorScheme.primary else Color.Transparent).clickable { onSel(i) }.padding(vertical = 7.dp),
                contentAlignment = Alignment.Center) {
                Text(l, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (s) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

/** category tab strip: scrolls horizontally, selected item underlined; ends fade while more can scroll either way, the selected item auto-scrolls into view */
@Composable
private fun CatTabs(cur: String, onPick: (String) -> Unit) {
    val ss = rememberScrollState()
    val bg = MiuixTheme.colorScheme.background
    val primary = MiuixTheme.colorScheme.primary
    val pos = remember { HashMap<String, Pair<Int, Int>>() }
    LaunchedEffect(cur) { pos[cur]?.let { (x, w) -> val vis = ss.viewportSize; if (vis > 0 && (x < ss.value || x + w > ss.value + vis)) ss.animateScrollTo((x - vis / 3).coerceAtLeast(0)) } }
    Box(Modifier.fillMaxWidth().padding(top = 2.dp)) {
        Row(Modifier.horizontalScroll(ss).padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for ((k, t) in STYLE_CATS) {
                val s = k == cur
                Column(Modifier.clip(RoundedCornerShape(8.dp)).clickable { onPick(k) }
                    .onGloballyPositioned { c -> pos[k] = c.positionInParent().x.toInt() to c.size.width }
                    .padding(horizontal = 10.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(t(), fontSize = 14.sp, maxLines = 1, color = if (s) primary else MiuixTheme.colorScheme.onSurfaceVariantSummary, fontWeight = if (s) FontWeight.SemiBold else FontWeight.Normal)
                    Box(Modifier.padding(top = 3.dp).size(width = 18.dp, height = 3.dp).clip(RoundedCornerShape(2.dp)).background(if (s) primary else Color.Transparent))
                }
            }
        }
        if (ss.canScrollBackward) Box(Modifier.align(Alignment.CenterStart).size(width = 24.dp, height = 40.dp).background(Brush.horizontalGradient(listOf(bg, bg.copy(alpha = 0f)))))
        if (ss.canScrollForward) Box(Modifier.align(Alignment.CenterEnd).size(width = 24.dp, height = 40.dp).background(Brush.horizontalGradient(listOf(bg.copy(alpha = 0f), bg))))
    }
}

/** 6 preset color schemes: one wrapping row of color cards (each shows the three colors background / surface / accent) */
@Composable
private fun PaletteRow(onPick: (com.taocrypt.micmask.skin.SkinPalette) -> Unit) {
    Text(tr("预设配色"), fontSize = 15.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (p in com.taocrypt.micmask.skin.SkinPalette.ALL) {
            Column(Modifier.clip(RoundedCornerShape(10.dp)).background(MiuixTheme.colorScheme.secondaryContainer).clickable { onPick(p) }.padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (c in listOf(p.bg, p.surface, p.accent)) Box(Modifier.size(16.dp).clip(RoundedCornerShape(8.dp)).background(Color(parseHex(c) ?: 0)).border(1.dp, Color(0x33808080), RoundedCornerShape(8.dp)))
                }
                Text(tr(p.name), Modifier.padding(top = 4.dp), fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}

/** control categories whose style can be changed (keys of styles.types) and display names; background = console background (per layout) */
private val STYLE_CATS: List<Pair<String, () -> String>> = listOf(
    "background" to { tr("背景") }, "knob" to { tr("旋钮") }, "slider" to { tr("滑块") }, "button" to { tr("按钮") }, "toggle" to { tr("开关") },
    "meter" to { tr("电平表") }, "label" to { tr("文字") }, "ball" to { tr("侧边收起方块") }, "list" to { tr("插件行") }, "search" to { tr("搜索框") })
private fun catHint(c: String) = when (c) {
    "button" -> tr("锁头、菜单、最小化、上一套 / 下一套等图标按钮")
    "toggle" -> tr("电源（总开关）等开关")
    "label" -> tr("机架名、状态行、参数名等文字")
    "ball" -> tr("收起后贴屏幕边的小方块（预览里不显示，保存后在悬浮窗里生效）；尺寸 size = [宽, 高] dp")
    "list" -> tr("展开页的插件标题行、参数行与其中的滑块 / 开关")
    "search" -> tr("展开页面板内的搜索框（预览里不显示，保存后在悬浮窗里生效）")
    else -> tr("应用到默认调音台里所有这一类控件；控件自己写了的样式优先")
}

/** when an image exceeds a side of 2048 / is not a still image: still images are shrunk to within 2048 and converted to PNG, animations cannot be shrunk (returns null, left to the original error message) */
private fun shrinkImage(b: ByteArray, ext: String): ByteArray? {
    if (ext == "gif" || ext == "apng") return null
    val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, o)
    if (o.outWidth <= 0) return null
    var ss = 1; while (o.outWidth / ss > 2048 || o.outHeight / ss > 2048) ss *= 2
    val bmp = android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = ss }) ?: return null
    return java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it); bmp.recycle() }.toByteArray()
}

/** fake data source for the preview: parameters at middle, level 60%, text shows samples */
internal object SkinPreviewHost : SkinView.Host {
    override fun param(p: SkinParam) = SkinView.PV(tr("参数"), 0.5f, "0.0 dB", false, true) { }
    override fun actionOn(a: String): Boolean? = when (a) { "kx.on" -> true; "mixer.lock" -> false; else -> null }
    override fun act(a: String) {}
    override fun meter(m: String) = 0.6f
    override fun text(v: String, p: SkinParam?) = when (v) {
        "rack.name" -> tr("示例机架（名字很长时会滚动显示）"); "param.name" -> tr("参数"); "param.value" -> "0.0 dB"; "kx.gain" -> tr("估计增益 {0} dB", "+0.0")
        "kx.latency" -> tr("延迟 {0}{1} ms", tr("约 "), 42); "kx.load" -> tr("负载 {0}%（峰 {1}%）", 18, 31)
        else -> tr("运行中") + " · " + tr("负载 {0}%（峰 {1}%）", 18, 31)
    }
    override fun builtinText(t: String) = when (t) { "@app" -> tr("打开 App"); else -> t }
    override fun rows(): List<SkinView.Row> = listOf(
        SkinView.Row.Actions(listOf(SkinView.Act(tr("全部折叠"), true) {}, SkinView.Act(tr("全部展开"), false) {}, SkinView.Act(tr("整套恢复导入值"), true) {})),
        SkinView.Row.Title("Reverb R", tr("混响"), true, {}, folded = false, fold = {}, restore = {}, key = "1"),
        SkinView.Row.Param(SkinView.PV(tr("湿声"), 0.4f, "-6.0 dB", false, true) {}),
        SkinView.Row.Param(SkinView.PV(tr("干声"), 0.8f, "0.0 dB", false, true) {}),
        SkinView.Row.Title("Delay B · 一个名字非常长的回声插件实例", tr("回声"), false, {}, folded = true, fold = {}, restore = {}, key = "2"),
    )
    override fun drag(phase: Int, rawX: Float, rawY: Float) {}
}

// ———— property panel ————
private val COLOR = Regex("#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})")

@Composable
private fun Field(label: String, value: String, onSet: (String?) -> Unit, valid: (String) -> Boolean = { true }) {
    var t by remember(value) { mutableStateOf(value) }
    val ok = t.isEmpty() || valid(t)
    Column {
        TextField(value = t, onValueChange = { v -> t = v; if (v.isEmpty()) onSet(null) else if (valid(v)) onSet(v) }, label = label, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (!ok) Text(tr("格式不对"), fontSize = 11.sp, color = MiuixTheme.colorScheme.error)
    }
}
/** test12: color = settings row (name + current HEX) + swatch on the right, tap to open the color picker dialog */
@Composable
private fun ColorField(label: String, v: Any?, onSet: (String?) -> Unit) {
    val cur = v as? String
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { open = true }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(cur?.uppercase() ?: tr("未设置（用默认）"), fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1)
        }
        Swatch(cur?.let { parseHex(it) }, 30.dp)
    }
    if (open) ColorPickerDialog(label, cur, { open = false }) { c -> onSet(c); open = false }
}

/** swatch: checkerboard under transparent parts; null = diagonal line meaning not set */
@Composable
internal fun Swatch(argb: Int?, size: androidx.compose.ui.unit.Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(8.dp)).border(1.dp, Color(0x55808080), RoundedCornerShape(8.dp))
        .drawBehind {
            val cs = 6.dp.toPx(); var y = 0f; var r = 0
            while (y < this.size.height) { var x = 0f; var c = r
                while (x < this.size.width) { drawRect(if (c % 2 == 0) Color(0xFFCCCCCC) else Color.White, androidx.compose.ui.geometry.Offset(x, y), androidx.compose.ui.geometry.Size(cs, cs)); x += cs; c++ }
                y += cs; r++ }
            if (argb != null) drawRect(Color(argb))
            else drawLine(Color(0xFFE5484D), androidx.compose.ui.geometry.Offset(0f, this.size.height), androidx.compose.ui.geometry.Offset(this.size.width, 0f), 2.dp.toPx())
        })
}

/** #RRGGBB / #RRGGBBAA → ARGB (skin format has alpha in the last two digits) */
internal fun parseHex(s: String): Int? {
    if (!COLOR.matches(s)) return null
    val h = s.substring(1)
    val rgb = h.substring(0, 6).toLong(16).toInt()
    val a = if (h.length == 8) h.substring(6, 8).toInt(16) else 255
    return (a shl 24) or (rgb and 0xFFFFFF)
}
internal fun toHex(argb: Int): String {
    val a = (argb ushr 24) and 0xFF
    val rgb = "%06X".format(argb and 0xFFFFFF)
    return if (a == 255) "#$rgb" else "#$rgb" + "%02X".format(a)
}

/** recently used colors (Prefs skin_recent_colors, at most 10, newest first) */
private object RecentColors {
    fun get(ctx: android.content.Context): List<String> = com.taocrypt.micmask.Prefs.main(ctx).getString("skin_recent_colors", "").orEmpty().split(',').filter { COLOR.matches(it) }
    fun push(ctx: android.content.Context, c: String) {
        val l = (listOf(c.uppercase()) + get(ctx).filter { !it.equals(c, true) }).take(10)
        com.taocrypt.micmask.Prefs.main(ctx).edit().putString("skin_recent_colors", l.joinToString(",")).apply()
    }
}

/** color picker: saturation / value panel + hue bar + alpha bar + HEX input + recently used; "Erase" = remove this item (back to default) */
@Composable
internal fun ColorPickerDialog(title: String, cur: String?, onDismiss: () -> Unit, onPick: (String?) -> Unit) {
    val ctx = LocalContext.current
    val init = cur?.let { parseHex(it) } ?: 0xFF3482FF.toInt()
    val hsv0 = FloatArray(3).also { android.graphics.Color.colorToHSV(init, it) }
    var hue by remember { mutableStateOf(hsv0[0]) }
    var sat by remember { mutableStateOf(hsv0[1]) }
    var vv by remember { mutableStateOf(hsv0[2]) }
    var alpha by remember { mutableStateOf(((init ushr 24) and 0xFF) / 255f) }
    fun argb() = (Math.round(alpha * 255) shl 24) or (android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, vv)) and 0xFFFFFF)
    var hex by remember { mutableStateOf(toHex(argb())) }
    fun sync() { hex = toHex(argb()) }
    fun fromHex(t: String) { parseHex(t)?.let { c -> val h = FloatArray(3); android.graphics.Color.colorToHSV(c, h); hue = h[0]; sat = h[1]; vv = h[2]; alpha = ((c ushr 24) and 0xFF) / 255f } }
    val recent = remember { RecentColors.get(ctx) }
    top.yukonga.miuix.kmp.window.WindowDialog(show = true, title = title, onDismissRequest = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // SV panel
            Box(Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(10.dp))
                .drawBehind {
                    drawRect(Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f))))
                    drawRect(Brush.horizontalGradient(listOf(Color.White, Color.White.copy(alpha = 0f))))
                    drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0f), Color.Black)))
                    val p = androidx.compose.ui.geometry.Offset(sat * size.width, (1f - vv) * size.height)
                    drawCircle(Color.White, 8.dp.toPx(), p, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                    drawCircle(Color.Black, 9.5.dp.toPx(), p, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                }
                .pointerInput(Unit) {
                    fun at(o: androidx.compose.ui.geometry.Offset) { sat = (o.x / size.width).coerceIn(0f, 1f); vv = 1f - (o.y / size.height).coerceIn(0f, 1f); sync() }
                    awaitEachGesture { val dn = awaitFirstDown(); at(dn.position); dn.consume()
                        while (true) { val e = awaitPointerEvent(); val c = e.changes.firstOrNull() ?: break; if (!c.pressed) break; at(c.position); c.consume() } }
                })
            // hue bar
            GradBar(listOf(0f, 60f, 120f, 180f, 240f, 300f, 360f).map { Color(android.graphics.Color.HSVToColor(floatArrayOf(it % 360f, 1f, 1f))) }, hue / 360f) { hue = (it * 360f).coerceIn(0f, 359.9f); sync() }
            // alpha bar
            val solid = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, vv)))
            GradBar(listOf(solid.copy(alpha = 0f), solid), alpha, checker = true) { alpha = it; sync() }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Swatch(argb(), 36.dp)
                TextField(value = hex, onValueChange = { t -> hex = t.take(9); if (COLOR.matches(hex)) fromHex(hex) }, label = "HEX (#RRGGBB / #RRGGBBAA)", singleLine = true,
                    modifier = Modifier.weight(1f).padding(start = 10.dp))
            }
            if (recent.isNotEmpty()) {
                Text(tr("最近使用"), fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    recent.forEach { c -> Box(Modifier.clickable { fromHex(c); hex = c }) { Swatch(parseHex(c), 28.dp) } }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(tr("清除"), onClick = { onPick(null) }, modifier = Modifier.weight(1f))
                TextButton(tr("取消"), onClick = onDismiss, modifier = Modifier.weight(1f))
                TextButton(tr("确定"), onClick = { val h = toHex(argb()); RecentColors.push(ctx, h); onPick(h) }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
}

@Composable
private fun GradBar(colors: List<Color>, pos: Float, checker: Boolean = false, onPos: (Float) -> Unit) {
    Box(Modifier.fillMaxWidth().height(24.dp).clip(RoundedCornerShape(12.dp))
        .drawBehind {
            if (checker) { val cs = 6.dp.toPx(); var x = 0f; var i = 0
                while (x < size.width) { drawRect(Color(0xFFCCCCCC), androidx.compose.ui.geometry.Offset(x, if (i % 2 == 0) 0f else cs), androidx.compose.ui.geometry.Size(cs, cs))
                    drawRect(Color(0xFFCCCCCC), androidx.compose.ui.geometry.Offset(x, if (i % 2 == 0) cs * 2 else cs * 3), androidx.compose.ui.geometry.Size(cs, cs)); x += cs; i++ } }
            drawRect(Brush.horizontalGradient(colors))
            val x = pos.coerceIn(0f, 1f) * size.width
            drawCircle(Color.White, size.height / 2 - 2.dp.toPx(), androidx.compose.ui.geometry.Offset(x.coerceIn(size.height / 2, size.width - size.height / 2), size.height / 2), style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
        }
        .pointerInput(Unit) {
            awaitEachGesture { val dn = awaitFirstDown(); onPos((dn.position.x / size.width).coerceIn(0f, 1f)); dn.consume()
                while (true) { val e = awaitPointerEvent(); val c = e.changes.firstOrNull() ?: break; if (!c.pressed) break; onPos((c.position.x / size.width).coerceIn(0f, 1f)); c.consume() } }
        })
}

@Composable
private fun NumField(label: String, v: Any?, lo: Double, hi: Double, onSet: (Double?) -> Unit) =
    Field("$label（$lo–$hi）", (v as? Number)?.let { n -> if (n.toDouble() == Math.rint(n.toDouble())) n.toLong().toString() else n.toString() } ?: "", { s -> onSet(s?.toDoubleOrNull()) }) { it.toDoubleOrNull()?.let { d -> d in lo..hi } == true }

@Composable
private fun Chips(label: String, options: List<Pair<String, String>>, cur: String?, onPick: (String?) -> Unit, allowNone: Boolean = false) {
    Text(label, fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    // test12: wrap when there are many options / long labels, no more horizontal overflow
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (allowNone) TextButton(tr("无"), onClick = { onPick(null) }, colors = if (cur == null) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors())
        for ((v, t) in options) TextButton(t, onClick = { onPick(v) }, colors = if (cur == v) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors())
    }
}

@Composable
private fun ImgField(label: String, v: Any?, pick: (String, (String) -> Unit) -> Unit, onSet: (String?) -> Unit) {
    SetRow(label, v as? String) {
        SmallBtn(if (v == null) tr("选图") else tr("更换"), primary = v == null) { pick("image/*") { onSet(it) } }
        if (v != null) SmallBtn(tr("清除")) { onSet(null) }
    }
}

@Composable
private fun StylePanel(get: (String) -> Any?, set: (String, Any?) -> Unit, type: String, pick: (String, (String) -> Unit) -> Unit) {
    Text(tr("样式"), fontSize = 15.sp)
    ColorField(tr("底色"), get("color")) { set("color", it) }
    if (type in setOf("knob", "slider", "meter", "toggle", "xy", "list")) {
        ColorField(tr("轨道色"), get("trackColor")) { set("trackColor", it) }
        ColorField(tr("填充色"), get("fillColor")) { set("fillColor", it) }
        ColorField(tr("滑块 / 帽颜色"), get("thumbColor")) { set("thumbColor", it) }
        NumField(tr("轨道粗细 dp"), get("trackWidth"), 0.0, 256.0) { set("trackWidth", it) }
        NumField(tr("滑块帽直径 dp"), get("thumbSize"), 0.0, 512.0) { set("thumbSize", it) }
        NumField(tr("刻度数"), get("tickCount"), 0.0, 64.0) { set("tickCount", it) }
    }
    if (type in setOf("button", "toggle", "ball", "search")) ColorField(tr("图标颜色"), get("iconColor")) { set("iconColor", it) }
    if (type == "ball") {
        @Suppress("UNCHECKED_CAST") val sz = (get("size") as? List<*>)?.map { (it as? Number)?.toDouble() }
        NumField(tr("宽 dp"), sz?.getOrNull(0), 16.0, 64.0) { v -> set("size", if (v == null) null else listOf(v, sz?.getOrNull(1) ?: 56.0)) }
        NumField(tr("高 dp"), sz?.getOrNull(1), 24.0, 120.0) { v -> set("size", if (v == null) null else listOf(sz?.getOrNull(0) ?: 26.0, v)) }
    }
    ColorField(tr("文字颜色"), get("textColor")) { set("textColor", it) }
    NumField(tr("字体大小"), get("fontSize"), 4.0, 96.0) { set("fontSize", it) }
    Chips(tr("对齐"), listOf("left" to tr("左"), "center" to tr("居中"), "right" to tr("右")), get("align") as? String, { set("align", it) }, allowNone = true)
    NumField(tr("圆角 dp"), get("radius"), 0.0, 1024.0) { set("radius", it) }
    NumField(tr("描边宽 dp"), get("stroke.width"), 0.0, 32.0) { set("stroke.width", it) }
    ColorField(tr("描边色"), get("stroke.color")) { set("stroke.color", it) }
    NumField(tr("阴影 Y 偏移"), get("shadow.dy"), -64.0, 64.0) { set("shadow.dy", it) }
    NumField(tr("阴影模糊"), get("shadow.blur"), 0.0, 64.0) { set("shadow.blur", it) }
    ColorField(tr("阴影色"), get("shadow.color")) { set("shadow.color", it) }
    // gradient: two colors + angle + type
    @Suppress("UNCHECKED_CAST") val g = get("gradient") as? Map<String, Any?>
    val gc = (g?.get("colors") as? List<*>)?.map { it as? String }
    Chips(tr("渐变"), listOf("linear" to tr("线性"), "radial" to tr("径向"), "sweep" to tr("扫描")), g?.get("type") as? String, { t ->
        set("gradient", t?.let { mapOf("type" to it, "colors" to listOf(gc?.getOrNull(0) ?: "#3482FF", gc?.getOrNull(1) ?: "#AF52DE"), "angle" to ((g?.get("angle") as? Number)?.toDouble() ?: 90.0)) })
    }, allowNone = true)
    if (g != null) {
        ColorField(tr("渐变起色"), gc?.getOrNull(0)) { c -> if (c != null) set("gradient.colors", listOf(c, gc?.getOrNull(1) ?: c)) }
        ColorField(tr("渐变止色"), gc?.getOrNull(1)) { c -> if (c != null) set("gradient.colors", listOf(gc?.getOrNull(0) ?: c, c)) }
        NumField(tr("渐变角度"), g["angle"], -360.0, 360.0) { set("gradient.angle", it) }
    }
    NumField(tr("不透明度"), get("opacity"), 0.0, 1.0) { set("opacity", it) }
    if (type == "label") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("跑马灯（放不下时滚动）"), Modifier.weight(1f), fontSize = 14.sp)
            Switch(checked = get("marquee") == true, onCheckedChange = { set("marquee", if (it) true else null) })
        }
        NumField(tr("滚动速度 dp/s"), get("marqueeSpeed"), 5.0, 200.0) { set("marqueeSpeed", it) }
    }
    Text(tr("换图"), fontSize = 15.sp)
    when (type) {
        "knob", "slider", "meter" -> {
            ImgField(tr("轨道"), get("track"), pick) { set("track", it) }
            ImgField(if (type == "knob") tr("旋钮帽（随值旋转）") else tr("滑块帽"), get("thumb"), pick) { set("thumb", it) }
            ImgField(tr("填充"), get("fill"), pick) { set("fill", it) }
            ImgField(tr("刻度"), get("ticks"), pick) { set("ticks", it) }
        }
        "xy" -> ImgField(tr("滑块帽"), get("thumb"), pick) { set("thumb", it) }
        "button", "ball" -> { ImgField(tr("常态图"), get("states.normal"), pick) { set("states.normal", it) }; ImgField(tr("按下图"), get("states.pressed"), pick) { set("states.pressed", it) } }
        "search", "list" -> Text(tr("此类不支持换图"), fontSize = 12.sp)
        "toggle" -> { ImgField(tr("开状态图"), get("states.on"), pick) { set("states.on", it) }; ImgField(tr("关状态图"), get("states.off"), pick) { set("states.off", it) } }
        else -> ImgField(tr("图片"), get("image"), pick) { set("image", it) }
    }
}

@Composable
private fun BgPanel(d: SkinDoc, lay: String, bump: () -> Unit, pick: (String, (String) -> Unit) -> Unit, rev: Int) {
    if (rev < 0) return
    Field(tr("皮肤名称"), d.name, { v -> if (v != null && v.isNotBlank()) { d.snapshot(); d.name = v.take(64); bump() } })
    Field(tr("作者"), d.manifest["author"] as? String ?: "", { v -> d.snapshot(); d.manifest["author"] = v.orEmpty().take(64); bump() })
    Text(tr("背景"), fontSize = 15.sp)
    val bg = d.bg(lay)
    ImgField(tr("背景图（可 GIF / 动态 WebP / APNG）"), bg["image"], pick) { d.setBg(lay, "image", it); bump() }
    SetRow(tr("背景视频（MP4，无声循环）"), bg["video"] as? String) {
        SmallBtn(if (bg["video"] == null) tr("选视频") else tr("更换"), primary = bg["video"] == null) { pick("video/mp4") { d.setBg(lay, "video", it); bump() } }
        if (bg["video"] != null) SmallBtn(tr("清除")) { d.setBg(lay, "video", null); bump() }
    }
    Chips(tr("铺放"), listOf("cover" to tr("铺满裁切"), "contain" to tr("完整显示"), "stretch" to tr("拉伸")), bg["fit"] as? String, { d.setBg(lay, "fit", it); bump() }, allowNone = true)
    @Suppress("UNCHECKED_CAST") val st = bg["style"] as? Map<String, Any?>
    StylePanel({ k -> k.split('.').fold(st as Any?) { o, kk -> (o as? Map<*, *>)?.get(kk) } }, { k, v -> d.setBg(lay, "style.$k", v); bump() }, "background", pick)
}


/** test13: immersive Dialog window: fills the screen (including the cutout area), transparent system bars, icon darkness by background brightness; content pads itself by Compose WindowInsets */
internal object EdgeToEdge {
    @Suppress("DEPRECATION")
    fun apply(w: android.view.Window, view: android.view.View, lightTop: Boolean, lightBottom: Boolean) {
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(w, false)
        w.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
        w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS or android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        w.statusBarColor = android.graphics.Color.TRANSPARENT
        w.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= 29) { w.isStatusBarContrastEnforced = false; w.isNavigationBarContrastEnforced = false }
        if (android.os.Build.VERSION.SDK_INT >= 28) w.attributes = w.attributes.also { it.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        androidx.core.view.WindowCompat.getInsetsController(w, view).apply { isAppearanceLightStatusBars = lightTop; isAppearanceLightNavigationBars = lightBottom }
    }
}
