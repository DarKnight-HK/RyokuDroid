package dev.hex.strata.ui

import androidx.compose.ui.draw.clipToBounds
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hex.strata.App
import dev.hex.strata.Cfg
import dev.hex.strata.ClockStyle
import dev.hex.strata.ClockTint
import dev.hex.strata.DateFmt
import dev.hex.strata.Frac
import dev.hex.strata.Pal
import dev.hex.strata.Store
import dev.hex.strata.homeWidgetIds
import dev.hex.strata.lockWidgetIds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Hosts one sheet at a time over a screen, which stays visible and live behind it. */
class SheetHost {
    var content by mutableStateOf<(@Composable () -> Unit)?>(null)
    fun show(c: @Composable () -> Unit) { content = c }
    fun close() { content = null }
}

@Composable
fun SheetLayer(host: SheetHost) {
    val c = host.content ?: return
    // back closes the sheet first, not the screen under it (and its unsaved edits)
    androidx.activity.compose.BackHandler { host.close() }
    val cfg by Store.cfg.collectAsState()
    val p = cfg.pal
    val maxH = (LocalConfiguration.current.screenHeightDp * 0.6f).dp
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.08f)).pointerInput(Unit) { detectTapGestures { host.close() } },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.navigationBarsPadding().imePadding().padding(10.dp).heightIn(max = maxH)
                .background(p.fg.c().copy(alpha = 0.05f).compositeOverOnto(p.bg.c()), RoundedCornerShape(28.dp))
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp).size(36.dp, 4.dp).background(p.muted.c().copy(alpha = 0.5f), RoundedCornerShape(2.dp)))
            c()
        }
    }
}

private fun Color.compositeOverOnto(bg: Color) = androidx.compose.ui.graphics.Color(
    red = red * alpha + bg.red * (1 - alpha), green = green * alpha + bg.green * (1 - alpha), blue = blue * alpha + bg.blue * (1 - alpha), alpha = 1f,
)

@Composable
fun SheetTitle(t: String, p: Pal) = Text(t, Modifier.fillMaxWidth().padding(bottom = 14.dp), textAlign = TextAlign.Center, style = T.sans(17f, p.fg.c(), FontWeight.SemiBold))

@Composable
fun SheetLabel(t: String, p: Pal) = Text(t, Modifier.padding(top = 14.dp, bottom = 8.dp), style = T.sans(13f, p.muted.c(), FontWeight.SemiBold))

/** Segmented control: one rounded track, the chosen one lifted. */
@Composable
fun <V> Seg(items: List<Pair<V, String>>, value: V, p: Pal, onPick: (V) -> Unit) {
    Row(Modifier.fillMaxWidth().height(38.dp).background(p.fg.c().copy(alpha = 0.08f), RoundedCornerShape(12.dp)).padding(3.dp)) {
        for ((k, label) in items) {
            val on = k == value
            val bg by animateColorAsState(if (on) p.primary.c().copy(alpha = 0.9f) else Color.Transparent, label = "seg")
            Box(Modifier.weight(1f).fillMaxHeight().background(bg, RoundedCornerShape(9.dp)).noRippleClick { onPick(k) }, contentAlignment = Alignment.Center) {
                Text(label, style = T.sans(13f, if (on) p.bg.c() else p.fg.c(), FontWeight.SemiBold), maxLines = 1)
            }
        }
    }
}

/** Colour dots; "auto" is drawn half and half, the two-tone palette. */
@Composable
fun Swatches(value: String, p: Pal, onPick: (String) -> Unit) {
    val colors = listOf("auto" to listOf(p.fg.c(), p.primary.c()), "light" to listOf(Color(0xFFF5F5F5)), "accent" to listOf(p.primary.c()), "gold" to listOf(p.gold.c()))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        for ((k, cs) in colors) Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.noRippleClick { onPick(k) }) {
            Row(Modifier.size(44.dp).border(2.dp, if (k == value) p.fg.c() else Color.Transparent, CircleShape).padding(3.dp).clip(CircleShape)) {
                for (c in cs) Box(Modifier.weight(1f).fillMaxHeight().background(c))
            }
            Text(k, style = T.sans(11.5f, if (k == value) p.fg.c() else p.muted.c()), modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** A scrolling row of colours for one tone of a clock face; the first follows the clock colour. */
@Composable
fun ToneSwatches(value: String, p: Pal, onPick: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (k in toneChoices) {
            val col = toneColor(k, p)
            Box(
                Modifier.size(38.dp).border(2.dp, if (k == value) p.fg.c() else Color.Transparent, CircleShape).padding(3.dp).clip(CircleShape)
                    .background(col ?: p.fg.c().copy(alpha = 0.08f)).noRippleClick { onPick(k) },
                contentAlignment = Alignment.Center,
            ) { if (col == null) Text("A", style = T.sans(13f, p.muted.c(), FontWeight.SemiBold)) }
        }
    }
}

@Composable
fun SheetRow(p: Pal, icon: ImageVector, label: String, danger: Boolean = false, onTap: () -> Unit) {
    val c = if (danger) Color(0xFFFF6B6B) else p.primary.c()
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).noRippleClick(onTap).padding(vertical = 13.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = c)
        Spacer(Modifier.width(14.dp))
        Text(label, style = T.sans(15f, if (danger) c else p.fg.c()))
    }
}

/** A slider that shows its value live and saves it once on release. */
@Composable
fun LiveSlider(value: Float, range: ClosedFloatingPointRange<Float>, p: Pal, live: (Float) -> Unit, save: (Float) -> Unit) {
    var v by remember(value) { mutableStateOf(value.coerceIn(range)) }
    Slider(
        v, { v = it; live(it) }, valueRange = range, onValueChangeFinished = { save(v) },
        colors = SliderDefaults.colors(thumbColor = p.primary.c(), activeTrackColor = p.primary.c(), inactiveTrackColor = p.muted.c().copy(alpha = 0.25f)),
    )
}

@Composable
private fun Toggle(label: String, on: Boolean, p: Pal, set: (Boolean) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(label, Modifier.weight(1f), style = T.sans(14.5f, p.fg.c()))
    Switch(on, set, colors = SwitchDefaults.colors(checkedThumbColor = p.bg.c(), checkedTrackColor = p.primary.c()))
}

// ---------------------------------------------------------------- the sheets

/** Options for one widget, applied live: style, colour, size, its text. */
@Composable
fun WidgetSheet(id: String, home: Boolean, scope: CoroutineScope, host: SheetHost, onRemove: () -> Unit, onUnplace: (() -> Unit)? = null) {
    val c by Store.cfg.collectAsState()
    val p = c.pal
    fun put(k: String, v: Any) = scope.launch { Store.set(Store.cfg.value.withStyle(id, k, v, home)) }
    var editing by remember { mutableStateOf(false) }
    Column {
        SheetTitle(widgetNames[id] ?: id, p)
        if (id != "seal") Seg(listOf(true to "Card", false to "Bare"), c.wCard(id, home), p) { put("card", it) }
        SheetLabel("Colour", p)
        Swatches(c.wTint(id, home), p) { put("tint", it) }
        SheetLabel("Size", p)
        LiveSlider(c.wScale(id, home).toFloat(), 0.5f..2.5f, p, { v -> Store.preview(Store.cfg.value.withStyle(id, "s", v.toDouble(), home)) }) { put("s", it.toDouble()) }
        if (c.wStretch(id, home) != Frac(1.0, 1.0)) SheetRow(p, Icons.Outlined.AspectRatio, "Reset width and height") {
            scope.launch { Store.set(Store.cfg.value.withStretch(id, Frac(1.0, 1.0), home)) }
        }
        if (id == "text") {
            if (editing) {
                var t by remember { mutableStateOf(widgetText(c, home)) }
                BasicTextField(
                    t, { t = it }, Modifier.fillMaxWidth().padding(vertical = 10.dp).border(1.dp, p.primary.c(), RoundedCornerShape(12.dp)).padding(12.dp),
                    textStyle = T.mono(LocalLook.current, 14f, p.fg.c()), cursorBrush = SolidColor(p.primary.c()),
                )
                SheetRow(p, Icons.Outlined.Edit, "Save text") { put("t", t); editing = false }
            } else SheetRow(p, Icons.Outlined.Edit, "Edit text") { editing = true }
        }
        if (onUnplace != null) SheetRow(p, Icons.Outlined.AspectRatio, "Back in line under the clock") { host.close(); onUnplace() }
        SheetRow(p, Icons.Outlined.RemoveCircleOutline, "Remove widget", danger = true) { host.close(); onRemove() }
    }
}

/** Style, colour, size and depth for the home or lock clock, live: every style shown as itself. */
@Composable
fun ClockSheet(lock: Boolean, scope: CoroutineScope) {
    val c by Store.cfg.collectAsState()
    val p = c.pal
    val style = if (lock) c.lockClockStyle else c.clockStyle
    val depth = if (lock) c.lockDepth else c.depth
    fun set(n: Cfg) = scope.launch { Store.set(n) }
    Column {
        SheetTitle("Clock", p)
        for (row in ClockStyle.entries.chunked(4)) Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (s in row) Column(
                Modifier.weight(1f).aspectRatio(0.95f)
                    .background(p.fg.c().copy(alpha = if (s == style) 0.12f else 0.05f), RoundedCornerShape(16.dp))
                    .border(2.dp, if (s == style) p.primary.c() else Color.Transparent, RoundedCornerShape(16.dp))
                    .noRippleClick { set(if (lock) c.copy(lockClockStyle = s) else c.copy(clockStyle = s)) }
                    .padding(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds(), contentAlignment = Alignment.Center) { BigClock(s, if (s == ClockStyle.stacked || s == ClockStyle.bubble) 0.22f else 0.42f, date = false, opts = c.styles(!lock)["clock"]) }
                Text(s.name, style = T.sans(11f, if (s == style) p.fg.c() else p.muted.c(), FontWeight.SemiBold), modifier = Modifier.padding(top = 4.dp))
            }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
        if (style == ClockStyle.glass) {
            val look = GlassLook.of(c.styles(!lock)["clock"])
            fun put(k: String, v: Any) = set(Store.cfg.value.withStyle("clock", k, v, !lock))
            fun live(k: String, v: Any) = Store.preview(Store.cfg.value.withStyle("clock", k, v, !lock))
            Spacer(Modifier.height(14.dp))
            Seg(listOf(true to "Glass", false to "Solid"), look.glass, p) { put("glass", it) }
            SheetLabel("Weight", p)
            LiveSlider(look.weight, 200f..700f, p, { live("wght", it.toDouble()) }) { put("wght", it.toDouble()) }
            if (look.glass) {
                SheetLabel("Transparency", p)
                LiveSlider(look.clear, 0f..1f, p, { live("clear", it.toDouble()) }) { put("clear", it.toDouble()) }
            }
        }
        SheetLabel("Colour", p)
        Swatches(c.clockTint.name, p) { v -> set(c.copy(clockTint = ClockTint.valueOf(v))) }
        // this face's own colours, over the clock colour: duo's hours and minutes apart, and so on
        val o = c.styles(!lock)["clock"]
        for ((i, name) in style.tones.withIndex()) {
            SheetLabel("${style.name} · $name", p)
            ToneSwatches(o?.get(toneKey(style, i)) as? String ?: "", p) { set(Store.cfg.value.withStyle("clock", toneKey(style, i), it, !lock)) }
        }
        SheetLabel("Size", p)
        LiveSlider(c.clockScale.toFloat(), 0.6f..1.4f, p, { Store.preview(Store.cfg.value.copy(clockScale = it.toDouble())) }) { set(Store.cfg.value.copy(clockScale = it.toDouble())) }
        if (c.wStretch("clock", !lock) != Frac(1.0, 1.0)) SheetRow(p, Icons.Outlined.AspectRatio, "Reset width and height") {
            set(Store.cfg.value.withStretch("clock", Frac(1.0, 1.0), !lock))
        }
        SheetLabel("Time", p)
        Seg(listOf(true to "24-hour", false to "12-hour"), c.hour24, p) { set(c.copy(hour24 = it)) }
        SheetLabel("Date", p)
        Seg(listOf(DateFmt.none to "Off", DateFmt.short to "Short", DateFmt.long to "Long", DateFmt.numeric to "12.03", DateFmt.kanji to "日付"), c.dateFmt, p) { set(c.copy(dateFmt = it)) }
        Spacer(Modifier.height(8.dp))
        SheetLabel("Depth effect", p)
        val mode = if (!depth) 0 else if (c.clockAlwaysBehind(!lock)) 2 else 1
        Seg(listOf(0 to "Off", 1 to "Auto", 2 to "Always"), mode, p) { v ->
            val n = (if (lock) c.copy(lockDepth = v > 0) else c.copy(depth = v > 0)).withStyle("clock", "behind", v == 2, !lock)
            set(n)
        }
        Text(
            when (mode) {
                0 -> "The clock is always drawn on top."
                1 -> "Behind the subject while the time stays readable, else in front."
                else -> "Always behind the subject, even where it hides the digits."
            },
            style = T.sans(12.5f, p.muted.c()), modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
        )
        Toggle("Glow", c.clockGlow, p) { set(c.copy(clockGlow = it)) }
        if (lock) Toggle("Widgets behind the subject too", c.widgetDepth, p) { set(c.copy(widgetDepth = it)) }
        SheetLabel("Tilt", p)
        LiveSlider(c.parallax.toFloat(), 0f..1.5f, p, { Store.preview(Store.cfg.value.copy(parallax = it.toDouble())) }) { set(Store.cfg.value.copy(parallax = it.toDouble())) }
    }
}

/** Gallery of widgets not placed yet, each shown live. */
@Composable
fun WidgetGallery(home: Boolean, pick: (String) -> Unit) {
    val c by Store.cfg.collectAsState()
    val p = c.pal
    val have = if (home) c.homeWidgets else c.lockWidgets
    val ids = (if (home) homeWidgetIds else lockWidgetIds).filter { it != "hint" && it !in have }
    Column {
        SheetTitle("Add widgets", p)
        if (ids.isEmpty()) Text("Every widget is already on the screen.", Modifier.fillMaxWidth().padding(vertical = 24.dp), textAlign = TextAlign.Center, style = T.sans(14f, p.muted.c()))
        for (row in ids.chunked(2)) Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (id in row) Column(
                Modifier.weight(1f).aspectRatio(1.25f).background(p.fg.c().copy(alpha = 0.06f), RoundedCornerShape(20.dp)).noRippleClick { pick(id) }.padding(start = 10.dp, end = 10.dp, top = 12.dp, bottom = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                FitScaled(Modifier.weight(1f).fillMaxWidth()) { WidgetFace(id, c, home, scale = if (id == "clock") 0.45f else 1f) }
                Text(widgetNames[id] ?: id, style = T.sans(13f, p.fg.c(), FontWeight.SemiBold), modifier = Modifier.padding(top = 8.dp))
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

/**
 * Lays [content] out as wide as it would be on screen, then shrinks it to fit:
 * squeezed into a gallery cell, widgets wrapped ("6 / 9 / %") and crushed their columns.
 */
@Composable
private fun FitScaled(modifier: Modifier, content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content, modifier.clipToBounds()) { ms, cs ->
        val natural = maxOf(cs.maxWidth, 320.dp.roundToPx())
        val pl = ms.map { it.measure(androidx.compose.ui.unit.Constraints(maxWidth = natural, maxHeight = androidx.compose.ui.unit.Constraints.Infinity)) }
        layout(cs.maxWidth, cs.maxHeight) {
            for (pc in pl) {
                val k = minOf(1f, cs.maxWidth.toFloat() / pc.width.coerceAtLeast(1), cs.maxHeight.toFloat() / pc.height.coerceAtLeast(1))
                pc.placeWithLayer((cs.maxWidth - pc.width) / 2, (cs.maxHeight - pc.height) / 2) { scaleX = k; scaleY = k }
            }
        }
    }
}

/** A filtered list of apps; resolves to the tapped one. */
@Composable
fun AppPicker(apps: List<App>, p: Pal, pick: (App) -> Unit) {
    var q by remember { mutableStateOf("") }
    val look = LocalLook.current
    val list = apps.filter { q in it.label.lowercase() }
    Column {
        Eyebrow("add app")
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            if (q.isEmpty()) Text("filter…", style = T.mono(look, 14f, p.muted.c()))
            BasicTextField(q, { q = it.lowercase() }, Modifier.fillMaxWidth(), singleLine = true, textStyle = T.mono(look, 14f, p.fg.c()), cursorBrush = SolidColor(p.primary.c()))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.muted.c().copy(alpha = 0.4f)))
        LazyColumn(Modifier.heightIn(max = 360.dp)) {
            items(list, key = { it.pkg }) { a ->
                Row(Modifier.fillMaxWidth().height(56.dp).noRippleClick { pick(a) }, verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(a, 34.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(a.label, style = T.mono(look, 13f, p.fg.c()), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
