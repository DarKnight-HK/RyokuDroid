package dev.hex.strata.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SpaceBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hex.strata.ChargeAnim
import dev.hex.strata.ChargeOverlay
import dev.hex.strata.BarService
import dev.hex.strata.Cfg
import dev.hex.strata.ClockStyle
import dev.hex.strata.ClockTint
import dev.hex.strata.ColorMode
import dev.hex.strata.DateFmt
import dev.hex.strata.IconShape
import dev.hex.strata.IconStyle
import dev.hex.strata.LockActivity
import dev.hex.strata.Pal
import dev.hex.strata.Parallax
import dev.hex.strata.Store
import dev.hex.strata.UiTheme
import dev.hex.strata.Wall
import dev.hex.strata.lockWidgetIds
import kotlinx.coroutines.launch

/** What the settings screen asks of the activity it lives in. */
interface SettingsHost {
    fun close()
    fun walls()
    fun crop()
    fun setup()
    fun vault()
}

private data class PageInfo(val id: String, val icon: ImageVector, val title: String, val sub: String)

private val pages = listOf(
    PageInfo("look", Icons.Outlined.Palette, "Wallpaper & style", "Wallpaper, colours, depth, text size"),
    PageInfo("clock", Icons.Rounded.Schedule, "Clock", "Style, size and position"),
    PageInfo("home", Icons.Outlined.Home, "Home screen", "Dock, double tap to lock"),
    PageInfo("lock", Icons.Outlined.Lock, "Lock screen", "Lock, widgets, depth"),
    PageInfo("bar", Icons.Rounded.SpaceBar, "Status bar & control center", "What the top bar shows, Strata bar everywhere"),
    PageInfo("drawer", Icons.Rounded.GridView, "App drawer", "List or grid, tabs, frequent apps, A–Z"),
    PageInfo("icons", Icons.Rounded.Apps, "Icons", "Shape, colour, style and size"),
    PageInfo("backup", Icons.Outlined.Backup, "Backup", "Save your setup to a file, or restore it"),
)

/** 設定 — every knob, live. */
@Composable
fun SettingsScreen(host: SettingsHost, start: String? = null) {
    val stack = remember { mutableStateListOf<String?>(start) }
    val page = stack.last()
    // each page keeps its own place: a new page opens at the top, back returns to where the list was
    val scrolls = remember { mutableMapOf<String?, androidx.compose.foundation.ScrollState>() }
    val scroll = scrolls.getOrPut(page) { androidx.compose.foundation.ScrollState(0) }
    BackHandler { if (stack.size > 1) scrolls.remove(stack.removeAt(stack.lastIndex)) else host.close() }
    val c by Store.cfg.collectAsState()
    val p = c.pal
    val status by Wall.status.collectAsState()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    fun put(n: Cfg, recolor: Boolean = false) = scope.launch {
        if (recolor) busy = true
        Store.set(n, recolor)
        busy = false
    }
    val s = Ui(p)

    Column(
        Modifier.fillMaxSize().background(p.bg.c()).statusBarsPadding().verticalScroll(scroll)
            .navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 30.dp),
    ) {
        Row(Modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.AutoMirrored.Rounded.ArrowBack, "back",
                Modifier.size(48.dp).clip(CircleShape).noRippleClick { if (stack.size > 1) scrolls.remove(stack.removeAt(stack.lastIndex)) else host.close() }.padding(12.dp),
                tint = p.fg.c(),
            )
            Spacer(Modifier.weight(1f))
            if (busy || status != null) CircularProgressIndicator(Modifier.padding(end = 12.dp).size(18.dp), color = p.primary.c(), strokeWidth = 2.dp)
        }
        val title = pages.firstOrNull { it.id == page }?.title ?: "Settings"
        Text(title, Modifier.padding(8.dp, 36.dp, 8.dp, 28.dp), style = T.sans(if (page == null) 40f else 34f, p.fg.c()))
        status?.let { Text(it, Modifier.padding(start = 8.dp, end = 8.dp, bottom = 12.dp), style = T.sans(14f, p.primary.c())) }

        when (page) {
            null -> {
                Themes(c, p) { put(c.withTheme(it), recolor = true) }
                s.Card {
                    for (pg in pages) s.Row(pg.title, pg.sub, leading = pg.icon) { stack += pg.id }
                    s.Row("Hidden apps", "Vault, secret and gestures", leading = Icons.Outlined.VisibilityOff, onTap = host::vault)
                    s.Row("Permissions & setup", "Home, notifications, status bar, lock and more", leading = Icons.Outlined.VerifiedUser, onTap = host::setup)
                }
            }
            "look" -> Look(c, s, host, ::put)
            "clock" -> {
                Box(
                    Modifier.fillMaxWidth().height(220.dp).padding(bottom = 20.dp).clip(RoundedCornerShape(28.dp))
                        .background(lerpColorC(p.bg.c(), p.primary.c(), 0.10f)).padding(20.dp),
                    contentAlignment = Alignment.Center,
                ) { BigClock(c.clockStyle, 0.7f, date = true, opts = c.styles(true)["clock"]) }
                s.Section("format") {
                    s.Toggle("24-hour time", if (c.hour24) "Shown as 13:00" else "Shown as 1:00 PM", c.hour24) { put(c.copy(hour24 = it)) }
                    s.Segments(DateFmt.entries, c.dateFmt) { put(c.copy(dateFmt = it)) }
                }
                s.Section("colour") {
                    s.Segments(ClockTint.entries, c.clockTint) { put(c.copy(clockTint = it)) }
                    s.Toggle("glow", "soft shadow, readable on bright walls", c.clockGlow) { put(c.copy(clockGlow = it)) }
                }
                s.Section("style") {
                    s.Segments(ClockStyle.entries, c.clockStyle) { put(c.copy(clockStyle = it)) }
                    s.Slider("size", c.clockScale, 0.6, 1.4, "${(c.clockScale * 100).toInt()}%") { put(c.copy(clockScale = it)) }
                    s.Slider("height", c.clockY, 0.04, 0.6, "${(c.clockY * 100).toInt()}%") { put(c.copy(clockY = it)) }
                }
            }
            "home" -> s.Section("shell") {
                s.Toggle("double tap to lock", "on empty home space · needs the Strata bar service", c.tapLock) { put(c.copy(tapLock = it)) }
                if (c.theme == UiTheme.ryoku) s.TextField("seal glyph", c.mark) { put(c.copy(mark = lastGlyph(it, c.mark))) }
                s.Toggle("dock labels", "show names under pinned apps", c.dockLabels) { put(c.copy(dockLabels = it)) }
            }
            "lock" -> {
                val ctx = LocalContext.current
                s.Section("lockscreen") {
                    s.Action("edit lockscreen", "clock, widgets and layout, live") { LockActivity.open(ctx, edit = true) }
                    s.Toggle("Strata lock", "shown over the system keyguard; your PIN still applies · needs the Strata bar", c.lock) { on ->
                        if (on && BarService.instance == null) Sw.panel(ctx, "access") else put(c.copy(lock = on))
                    }
                    if (c.lock) {
                        s.Segments(ClockStyle.entries, c.lockClockStyle) { put(c.copy(lockClockStyle = it)) }
                        s.Toggle("depth clock", "clock behind the subject", c.lockDepth) { put(c.copy(lockDepth = it)) }
                        s.Toggle("widgets deep", "widgets behind the subject too, where they stay readable", c.widgetDepth) { put(c.copy(widgetDepth = it)) }
                        s.TextField("custom text", c.lockText) { put(c.copy(lockText = it)) }
                        s.Label("Widgets · drag ≡ to reorder")
                        LockWidgetList(c) { put(c.copy(lockWidgets = it)) }
                        s.Action("preview", "show the lock now") { LockActivity.open(ctx, edit = false) }
                    }
                }
            }
            "bar" -> {
                val ctx = LocalContext.current
                s.Section("status bar") {
                    s.Toggle("weekday", "SUN next to the time", c.barDay) { put(c.copy(barDay = it)) }
                    s.Toggle("network", "signal bars, 4G/5G, VoLTE, wifi", c.barNet) { put(c.copy(barNet = it)) }
                    s.Toggle("battery number", "percentage next to the glyph", c.barPct) { put(c.copy(barPct = it)) }
                    s.Toggle("solid strip", "home bar on a solid band instead of a fade", c.barSolid) { put(c.copy(barSolid = it)) }
                    s.Action("Strata bar everywhere", if (BarService.instance != null) "on · accessibility → Strata bar" else "replace the stock bar + shade in every app · accessibility → Strata bar") { Sw.panel(ctx, "access") }
                }
                Spacer(Modifier.height(20.dp))
                s.Section("charging animation") {
                    s.Label("ring · ColorOS-like   bubbles · HyperOS-like   liquid · OriginOS-like   edge · light, no dim")
                    s.Segments(ChargeAnim.entries, c.chargeAnim) { put(c.copy(chargeAnim = it)) }
                    if (c.chargeAnim != ChargeAnim.off) Box(
                        Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth().height(260.dp)
                            .clip(RoundedCornerShape(18.dp)).background(Color(0xFF0B0B0F)),
                    ) { key(c.chargeAnim) { ChargeFx(c.chargeAnim, 72, 0, loop = true) } }
                    s.Action("play it now", if (BarService.instance != null) "over the whole screen, as when a charger goes in" else "needs the Strata bar") {
                        BarService.instance?.let { ChargeOverlay.play(it, c.chargeAnim) } ?: Sw.panel(ctx, "access")
                    }
                }
            }
            "drawer" -> s.Section("layout") {
                s.Segments(listOf("list", "4", "5"), if (!c.drawerGrid) "list" else "${c.drawerColumns}") {
                    put(if (it == "list") c.copy(drawerGrid = false) else c.copy(drawerGrid = true, drawerColumns = it.toInt()))
                }
                if (c.drawerGrid) s.Toggle("names", "under each icon in the grid", c.drawerLabels) { put(c.copy(drawerLabels = it)) }
                s.Toggle("category tabs", "Social, Media, Games… along the top", c.drawerTabs) { put(c.copy(drawerTabs = it)) }
                s.Toggle("frequent apps", "the apps you open most, first", c.drawerFrequent) { put(c.copy(drawerFrequent = it)) }
                s.Toggle("A–Z strip", "slide along it to jump to a letter", c.drawerLetters) { put(c.copy(drawerLetters = it)) }
            }
            "icons" -> IconsPage(c, s) { n -> put(n) }
            "backup" -> BackupPage(s)
        }
    }
}

/** Icons: a live preview of your own apps, shapes drawn as shapes, colours as swatches. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IconsPage(c: Cfg, s: Ui, put: (Cfg) -> Unit) {
    val p = c.pal
    val all by dev.hex.strata.Apps.all.collectAsState()
    // your dock first: those are the icons you look at most
    val sample = remember(all) {
        val pinned = Store.pins
        (all.filter { it.pkg in pinned } + all).distinctBy { it.pkg }.take(5)
    }
    if (sample.isNotEmpty()) Row(
        Modifier.padding(bottom = 20.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(lerpColorC(p.bg.c(), p.fg.c(), 0.05f)).padding(vertical = 20.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) { for (a in sample) AppIcon(a, 48.dp) }

    s.Section("shape") {
        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            for (sh in IconShape.entries) {
                val on = c.iconShape == sh
                Column(Modifier.noRippleClick { put(c.copy(iconShape = sh)) }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(52.dp).clip(RoundedCornerShape(14.dp))
                            .background(if (on) p.primary.c().copy(alpha = 0.16f) else p.fg.c().copy(alpha = 0.05f))
                            .border(1.5.dp, if (on) p.primary.c() else Color.Transparent, RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        val shape: androidx.compose.ui.graphics.Shape = when (sh) {
                            IconShape.system -> RoundedCornerShape(30)
                            IconShape.circle -> CircleShape
                            IconShape.squircle -> RoundedCornerShape(38)
                            IconShape.rounded -> RoundedCornerShape(24)
                            IconShape.square -> RoundedCornerShape(6)
                        }
                        Box(Modifier.size(24.dp).clip(shape).background(if (on) p.primary.c() else p.muted.c()))
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(sh.name.replaceFirstChar { it.uppercase() }, style = T.sans(12f, if (on) p.fg.c() else p.muted.c(), if (on) FontWeight.SemiBold else FontWeight.Normal))
                }
            }
        }
    }
    s.Section("style") {
        s.Segments(IconStyle.entries, c.iconStyle) { put(c.copy(iconStyle = it, iconTint = if (it == IconStyle.tinted) 1.0 else c.iconTint)) }
        s.Label(when (c.iconStyle) {
            IconStyle.original -> "Each app's own colours. Pick a colour below to theme them."
            IconStyle.themed -> "One colour from your wallpaper, like Android's themed icons. Apps without a themed glyph get tinted."
            IconStyle.tinted -> "The whole icon washed in your wallpaper's colour."
            IconStyle.grey -> "Black and white. Pick a colour below to theme them."
        })
        // the wallpaper's colours first, then fixed ones; picking one while icons are in their own colours makes them themed
        FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((k, name) in listOf("accent" to "Wallpaper", "second" to "Second", "soft" to "Soft", "#FFFFFF" to "White", "#FF8A80" to "Coral",
                "#FFD27F" to "Amber", "#8DE0B5" to "Mint", "#82B1FF" to "Sky", "#C9A7FF" to "Lilac")) {
                // no colour is in use in original or grey: none shows as picked
                val on = c.iconColor == k && c.iconStyle != IconStyle.original && c.iconStyle != IconStyle.grey
                Column(Modifier.noRippleClick {
                    put(c.copy(iconColor = k, iconStyle = if (c.iconStyle == IconStyle.original || c.iconStyle == IconStyle.grey) IconStyle.themed else c.iconStyle))
                }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(34.dp).background(Color(c.copy(iconColor = k).iconInk(p)), CircleShape).border(2.5.dp, if (on) p.fg.c() else Color.Transparent, CircleShape))
                    Spacer(Modifier.height(4.dp))
                    Text(name, style = T.sans(11f, if (on) p.fg.c() else p.muted.c()))
                }
            }
        }
        if (c.iconStyle == IconStyle.tinted) s.Slider("tint", c.iconTint.coerceIn(0.1, 1.0), 0.1, 1.0, "${(c.iconTint * 100).toInt()}%") { put(c.copy(iconTint = it)) }
        s.Slider("size", c.iconScale, 0.8, 1.25, "${(c.iconScale * 100).toInt()}%") { put(c.copy(iconScale = it)) }
        s.Label("Long-press any app to rename it or give it a picture of your own.")
    }
}

internal fun lerpColorC(a: Color, b: Color, t: Float) = androidx.compose.ui.graphics.lerp(a, b, t)

@Composable
private fun Look(c: Cfg, s: Ui, host: SettingsHost, put: (Cfg, Boolean) -> Any) {
    val p = c.pal
    val scope = rememberCoroutineScope()
    val pickWall = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { Wall.copyIn(uri, "wall")?.let { Wall.apply(it) } }
    }
    val pickSubject = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { Wall.copyIn(uri, "cutout")?.let { Wall.setSubject(it) } }
    }
    val image = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    s.Section("text") {
        s.Slider("text size", c.textScale, 0.75, 1.15, "${(c.textScale * 100).toInt()}%") { put(c.copy(textScale = it), false) }
    }
    s.Section("wallpaper") {
        s.Action("wallpapers", "your collection + wallhaven search", host::walls)
        s.Action("crop & position", "drag and pinch to frame it", host::crop)
        s.Action("from file", if (c.bundled) "default wallpaper" else "pick any image") { pickWall.launch(image) }
        if (!c.bundled) s.Action("auto cutout", if (c.subject != null) "subject cut · tap to redo" else "cut the subject out") { scope.launch { Wall.recut() } }
        s.Action("cutout from file", "use your own PNG") { pickSubject.launch(image) }
        if (!c.bundled) {
            // throws away the framing and the cutout: a second tap confirms, and the ask lapses on its own
            var armed by remember { mutableStateOf(false) }
            LaunchedEffect(armed) { if (armed) { kotlinx.coroutines.delay(3000); armed = false } }
            s.Action("reset", if (armed) "tap again to reset · framing and cutout are lost" else "back to the default wallpaper") {
                if (armed) { armed = false; scope.launch { Wall.reset() } } else armed = true
            }
        }
        s.Toggle("depth effect", "clock between wall and subject", c.depth) { put(c.copy(depth = it), false) }
        s.Slider("parallax", c.parallax, 0.0, 1.0, if (c.parallax == 0.0) "off · sensor idle" else "${(c.parallax * 100).toInt()}%") {
            put(c.copy(parallax = it), false)
            Parallax.apply()
        }
    }
    s.Section("color") {
        s.Segments(ColorMode.entries, c.colorMode) { put(c.copy(colorMode = it), true) }
        if (c.colorMode == ColorMode.custom) Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (seed in listOf(0xFFFFB782, 0xFFE34234, 0xFFE6C277, 0xFF7FB8A4, 0xFF8AA4FF, 0xFFC49BFF, 0xFFFF8FB1, 0xFFB0B0B0)) {
                val i = seed.toInt()
                Box(
                    Modifier.size(30.dp).background(Color(i), RoundedCornerShape(8.dp))
                        .border(1.5.dp, if (c.seed == i) p.fg.c() else Color.Transparent, RoundedCornerShape(8.dp))
                        .noRippleClick { put(c.copy(seed = i), true) },
                )
            }
        }
        Row(Modifier.padding(20.dp, 10.dp, 20.dp, 16.dp)) {
            for (col in listOf(p.bg, p.fg, p.primary, p.gold, p.muted, p.urgent)) Box(Modifier.weight(1f).height(16.dp).padding(end = 3.dp).background(col.c()))
        }
    }
}

/** One tap themes: a small preview of each, the current one outlined. */
@Composable
private fun Themes(c: Cfg, p: Pal, pick: (UiTheme) -> Unit) {
    val haptic = LocalHapticFeedback.current
    Text("Theme", Modifier.padding(start = 8.dp, end = 8.dp, bottom = 12.dp), style = T.sans(15f, p.primary.c(), FontWeight.SemiBold))
    Row(Modifier.padding(bottom = 22.dp)) {
        for (t in UiTheme.entries) {
            val look = Look.of(t)
            val on = c.theme == t
            val (bg, ink, time) = when (t) {
                UiTheme.strata -> Triple(listOf(p.primary.c().copy(alpha = 0.55f), p.bg.c()), Color.White.copy(alpha = 0.9f), TextStyle(fontFamily = Fonts.tall, fontSize = 34.sp, fontWeight = FontWeight.Light))
                UiTheme.ryoku -> Triple(listOf(p.bg.c(), lerpColorC(p.bg.c(), p.primary.c(), 0.18f)), p.primary.c(), TextStyle(fontFamily = Fonts.mono, fontSize = 22.sp, fontWeight = FontWeight.Bold))
                UiTheme.mono -> Triple(listOf(Color(0xFF2A2A2A), Color(0xFF0E0E0E)), Color(0xFFEDEDED), TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 24.sp, fontWeight = FontWeight.ExtraLight))
                UiTheme.pop -> Triple(listOf(p.primary.c(), p.gold.c()), p.bg.c(), TextStyle(fontFamily = Fonts.bubble, fontSize = 26.sp))
            }
            Column(Modifier.weight(1f).noRippleClick { if (!on) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); pick(t) } }, horizontalAlignment = Alignment.CenterHorizontally) {
                Column(
                    Modifier.padding(horizontal = 4.dp).fillMaxWidth().height(112.dp).clip(RoundedCornerShape(18.dp))
                        .background(Brush.verticalGradient(bg))
                        .border(if (on) 2.5.dp else 1.dp, if (on) p.primary.c() else p.fg.c().copy(alpha = 0.12f), RoundedCornerShape(18.dp)),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (look.kanji) Text("力", style = T.jp(12f, ink))
                    if (look.kanji) Spacer(Modifier.height(6.dp))
                    Text("9:41", style = time.copy(color = ink))
                    Spacer(Modifier.height(8.dp))
                    Text(if (look.mono) "Aa 01" else "Aa", style = TextStyle(fontFamily = if (look.mono) Fonts.mono else FontFamily.SansSerif, fontSize = 11.sp, color = ink.copy(alpha = 0.75f)))
                }
                Spacer(Modifier.height(8.dp))
                Text(t.name.replaceFirstChar { it.uppercase() }, style = T.sans(14f, if (on) p.primary.c() else p.fg.c(), if (on) FontWeight.SemiBold else FontWeight.Normal))
            }
        }
    }
}

/** Lock widgets: on ones in their order first, then the off ones. Drag ≡ to rearrange the on ones. */
@Composable
private fun LockWidgetList(c: Cfg, set: (List<String>) -> Unit) {
    val p = c.pal
    val look = LocalLook.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val live = remember { mutableStateOf(c.lockWidgets) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var dy by remember { mutableFloatStateOf(0f) } // the dragged row's offset from its slot
    var rowH by remember { mutableIntStateOf(1) }
    LaunchedEffect(c.lockWidgets) { if (dragging == null) live.value = c.lockWidgets }
    val on = live.value
    val order = on + lockWidgetIds.filter { it !in on }
    Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
        for (id in order) key(id) {
            val isOn = id in on
            val lifted = dragging == id
            Row(
                Modifier.fillMaxWidth()
                    .onSizeChanged { rowH = it.height }
                    .zIndex(if (lifted) 1f else 0f)
                    .graphicsLayer { if (lifted) { translationY = dy; shadowElevation = 8f; shape = RoundedCornerShape(10.dp) } }
                    .padding(bottom = 4.dp)
                    .background(lerpColorC(p.bg.c(), p.fg.c(), if (lifted) 0.12f else 0.04f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "≡",
                    Modifier.then(if (!isOn) Modifier else Modifier.pointerInput(id) {
                        detectDragGestures(
                            onDragStart = { dragging = id; dy = 0f; haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress) },
                            onDragEnd = { dragging = null; dy = 0f; if (live.value != c.lockWidgets) set(live.value) },
                            onDragCancel = { dragging = null; dy = 0f; live.value = c.lockWidgets },
                        ) { ch, d ->
                            ch.consume()
                            dy += d.y
                            val l = live.value
                            val i = l.indexOf(id)
                            // past half a row: swap with the neighbour, and carry the offset over
                            val step = rowH.toFloat().coerceAtLeast(1f)
                            if (dy > step / 2 && i < l.lastIndex) {
                                live.value = l.toMutableList().apply { removeAt(i); add(i + 1, id) }; dy -= step
                                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            } else if (dy < -step / 2 && i > 0) {
                                live.value = l.toMutableList().apply { removeAt(i); add(i - 1, id) }; dy += step
                                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            }
                        }
                    }).padding(horizontal = 8.dp, vertical = 2.dp),
                    style = T.mono(look, 18f, if (isOn) p.primary.c() else p.muted.c().copy(alpha = 0.25f)),
                )
                Spacer(Modifier.width(6.dp))
                Text(widgetNames[id] ?: id, Modifier.weight(1f), style = T.mono(look, 13f, if (isOn) p.fg.c() else p.muted.c()))
                Text(if (isOn) "[on]" else "[off]", Modifier.noRippleClick {
                    set(if (isOn) on - id else order.filter { it in on || it == id })
                }, style = T.mono(look, 11f, if (isOn) p.primary.c() else p.muted.c(), FontWeight.Bold))
            }
        }
    }
}

/** Android-Settings-style building blocks in the palette's colours. */
internal class Ui(val p: Pal) {
    @Composable
    fun Card(content: @Composable ColumnScope.() -> Unit) = Column(
        Modifier.padding(bottom = 20.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(lerpColorC(p.bg.c(), p.fg.c(), 0.05f)),
        content = content,
    )

    @Composable
    fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
        Text(title.replaceFirstChar { it.uppercase() }, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp), style = T.sans(14f, p.primary.c(), FontWeight.SemiBold))
        Card(content)
    }

    @Composable
    fun Row(title: String, sub: String?, leading: ImageVector? = null, trailing: (@Composable () -> Unit)? = null, onTap: (() -> Unit)? = null) {
        val haptic = LocalHapticFeedback.current
        Row(
            Modifier.fillMaxWidth().then(if (onTap != null) Modifier.noRippleClick { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onTap() } else Modifier)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                Box(Modifier.size(40.dp).background(p.primary.c().copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(leading, null, Modifier.size(22.dp), tint = p.primary.c())
                }
                Spacer(Modifier.width(18.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title.replaceFirstChar { it.uppercase() }, style = T.sans(17f, p.fg.c()))
                if (!sub.isNullOrEmpty()) Text(sub.replaceFirstChar { it.uppercase() }, Modifier.padding(top = 3.dp), style = T.sans(14f, p.muted.c()))
            }
            if (trailing != null) { Spacer(Modifier.width(16.dp)); trailing() }
        }
    }

    @Composable
    fun Action(title: String, sub: String, onTap: () -> Unit) =
        Row(title, sub, trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = p.muted.c()) }, onTap = onTap)

    @Composable
    fun Toggle(title: String, sub: String, v: Boolean, on: (Boolean) -> Unit) = Row(title, sub, trailing = {
        Switch(v, on, colors = SwitchDefaults.colors(
            checkedThumbColor = p.bg.c(), checkedTrackColor = p.primary.c(), checkedBorderColor = p.primary.c(),
            uncheckedThumbColor = p.muted.c(), uncheckedTrackColor = p.muted.c().copy(alpha = 0.18f), uncheckedBorderColor = p.muted.c().copy(alpha = 0.5f),
        ))
    }, onTap = { on(!v) })

    /** Moves freely; saved when the finger lifts. */
    @Composable
    fun Slider(title: String, v: Double, min: Double, max: Double, label: String, on: (Double) -> Unit) {
        var live by remember(v) { mutableFloatStateOf(v.toFloat()) }
        Column(Modifier.padding(20.dp, 14.dp, 20.dp, 6.dp)) {
            Row {
                Text(title.replaceFirstChar { it.uppercase() }, Modifier.weight(1f), style = T.sans(17f, p.fg.c()))
                Text(label, style = T.sans(14f, p.muted.c()))
            }
            Slider(
                // applied as it moves, so the preview follows the thumb; the store saves once it settles
                live.coerceIn(min.toFloat(), max.toFloat()), { live = it; on(it.toDouble()) },
                valueRange = min.toFloat()..max.toFloat(),
                colors = SliderDefaults.colors(thumbColor = p.primary.c(), activeTrackColor = p.primary.c(), inactiveTrackColor = p.primary.c().copy(alpha = 0.18f)),
            )
        }
    }

    /** Choice chips, wrapping: names read as words. */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    fun <E> Segments(values: List<E>, current: E, on: (E) -> Unit) {
        val haptic = LocalHapticFeedback.current
        FlowRow(Modifier.padding(20.dp, 14.dp, 20.dp, 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (v in values) {
                val sel = v == current
                val name = if (v is Enum<*>) v.name else v.toString()
                Text(
                    (if (sel) "✓ " else "") + name.trimEnd('_').replaceFirstChar { it.uppercase() },
                    Modifier.clip(RoundedCornerShape(10.dp)).background(if (sel) p.primary.c() else Color.Transparent)
                        .border(1.dp, if (sel) p.primary.c() else p.muted.c().copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                        .noRippleClick { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); on(v) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    style = T.sans(14f, if (sel) p.bg.c() else p.fg.c(), FontWeight.Medium),
                )
            }
        }
    }

    @Composable
    fun TextField(title: String, value: String, on: (String) -> Unit) {
        var t by remember(value) { mutableStateOf(value) }
        Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title.replaceFirstChar { it.uppercase() }, style = T.sans(17f, p.fg.c()))
            Spacer(Modifier.width(16.dp))
            BasicTextField(
                t, { t = it; on(it) }, Modifier.weight(1f), singleLine = true,
                textStyle = T.sans(16f, p.primary.c()).copy(textAlign = TextAlign.End), cursorBrush = SolidColor(p.primary.c()),
            )
        }
    }

    @Composable
    fun Label(t: String) = Text(t, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = T.sans(14f, p.muted.c()))
}


/**
 * The seal is one character, a whole one: an emoji or a joined glyph stays intact. Typing next
 * to the old mark replaces it with the new one, so changing it doesn't need a delete first.
 */
internal fun lastGlyph(typed: String, old: String): String {
    if (typed.isBlank()) return "力"
    val b = java.text.BreakIterator.getCharacterInstance().apply { setText(typed) }
    val parts = buildList { var a = b.first(); var e = b.next(); while (e != java.text.BreakIterator.DONE) { add(typed.substring(a, e)); a = e; e = b.next() } }
    return parts.lastOrNull { it != old && it.isNotBlank() } ?: parts.first()
}


/** Save the whole setup to a file the user keeps (it outlives an uninstall), or bring one back. */
@Composable
private fun BackupPage(s: Ui) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        status = "saving…"
        scope.launch {
            status = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { Store.export(it) }; "saved" }.getOrElse { "could not save: ${it.message}" }
            }
        }
    }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        status = "restoring…"
        scope.launch {
            val err = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { ctx.contentResolver.openInputStream(uri)!!.use { Store.import(it) } }.getOrElse { it.message ?: "could not read it" }
            }
            if (err != null) { status = err; return@launch }
            status = "restored · restarting"
            kotlinx.coroutines.delay(600)
            // every screen reads its lists at start: begin again from home
            ctx.startActivity(android.content.Intent(ctx, dev.hex.strata.HomeActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }
    s.Section("backup") {
        s.Action("save backup", "settings, dock, workspaces, wallpaper and cutout, app pictures · not the vault or hidden apps") {
            save.launch("strata-backup-${java.time.LocalDate.now()}.zip")
        }
        s.Action("restore backup", "from a file saved here; the vault and hidden apps stay as they are") {
            load.launch(arrayOf("application/zip", "application/octet-stream"))
        }
    }
    status?.let { Text(it, Modifier.padding(horizontal = 28.dp, vertical = 4.dp), style = T.sans(14f, LocalPal.current.primary.c())) }
    s.Section("google backup") {
        Text(
            "Android also keeps Strata in your Google backup, vault included, encrypted with your screen lock. " +
                "It restores when Strata is reinstalled on a phone signed in to the same account.",
            Modifier.padding(horizontal = 20.dp, vertical = 14.dp), style = T.sans(13f, LocalPal.current.muted.c()),
        )
    }
}
