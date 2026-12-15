package dev.hex.strata.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hex.strata.App
import dev.hex.strata.Apps
import dev.hex.strata.Cfg
import dev.hex.strata.Pal
import dev.hex.strata.Screen
import dev.hex.strata.Store
import dev.hex.strata.Sys
import kotlinx.coroutines.launch
import kotlin.math.abs

private val kanjiNum = listOf("一", "二", "三", "四", "五", "六")

/** What the home screen asks of the activity it lives in. */
interface HomeHost {
    fun launch(app: App, from: Rect?)
    fun lock()
}

/** The user's lists: dock, workspaces, hidden apps, recents and launch counts. */
class Lists {
    var pinned by mutableStateOf(Store.pins)
    var ws by mutableStateOf(Store.workspaces.ifEmpty { listOf(emptyList()) })
    var hidden by mutableStateOf(Store.hidden)
    var recent by mutableStateOf(Store.recents)
    var freq by mutableStateOf(Store.freq)

    fun launched(pkg: String) {
        recent = (listOf(pkg) + recent.filter { it != pkg }).take(8)
        Store.recents = recent
        freq = freq + (pkg to (freq[pkg] ?: 0) + 1)
        Store.freq = freq
    }

    fun togglePin(pkg: String) {
        pinned = if (pkg in pinned) pinned - pkg else if (pinned.size < 5) pinned + pkg else pinned
        Store.pins = pinned
    }

    fun toggleHidden(pkg: String) {
        hidden = if (pkg in hidden) hidden - pkg else hidden + pkg
        recent = recent - pkg
        Store.hidden = hidden
        Store.recents = recent
    }

    /** Put an app on workspace [i] (1-based page), taking it off the others. */
    fun sendTo(pkg: String, i: Int) {
        val w = ws.map { it - pkg }.toMutableList()
        while (w.size < i) w += listOf(emptyList())
        w[i - 1] = w[i - 1] + pkg
        ws = w
        Store.workspaces = ws
    }

    fun removeFromWorkspace(pkg: String) {
        ws = ws.map { it - pkg }
        Store.workspaces = ws
    }

    fun removeWorkspace(i: Int) {
        ws = ws.filterIndexed { k, _ -> k != i - 1 }.ifEmpty { listOf(emptyList()) }
        Store.workspaces = ws
    }

    /** Most-launched visible apps; recents fill in until counts exist. */
    fun frequent(byPkg: Map<String, App>): List<App> {
        val ids = freq.keys.filter { it in byPkg && it !in hidden }.sortedByDescending { freq[it] }.toMutableList()
        for (r in recent) if (r !in ids && r !in hidden) ids += r
        return ids.take(5).mapNotNull { byPkg[it] }
    }

    fun addWorkspace() {
        if (ws.size >= 5) return
        ws = ws + listOf(emptyList())
        Store.workspaces = ws
    }

    /** First run: a guess at the four apps everyone keeps at hand. */
    fun defaultPins(apps: List<App>) {
        if (pinned.isNotEmpty() || apps.isEmpty()) return
        val out = mutableListOf<String>()
        for (g in listOf("dialer", "messag", "camera", "chrome", "browser", "termux")) {
            apps.firstOrNull { g in it.pkg && it.pkg !in out }?.let { out += it.pkg }
            if (out.size == 4) break
        }
        pinned = out
    }
}

@Composable
fun Home(host: HomeHost) {
    val cfg by Store.cfg.collectAsState()
    val raw by Apps.all.collectAsState()
    val apps = remember(raw, cfg.iconOverrides) { Apps.named(raw, cfg) }
    val byPkg = remember(apps) { apps.associateBy { it.pkg } }
    val lists = remember { Lists() }
    LaunchedEffect(apps) { lists.defaultPins(apps) }

    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val d = LocalDensity.current
    val conf = LocalConfiguration.current
    val hPx = with(d) { conf.screenHeightDp.dp.toPx() }
    val wPx = with(d) { conf.screenWidthDp.dp.toPx() }

    // drawer: 0 closed → 1 open, driven directly by the finger
    val sheet = remember { Animatable(0f) }
    val pages = 1 + lists.ws.size
    val pager = rememberPagerState { pages }

    fun settle(target: Float, velocity: Float = 0f) = scope.launch {
        sheet.animateTo(target, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 520f), velocity)
    }

    fun launch(a: App, from: Rect?) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        lists.launched(a.pkg)
        host.launch(a, from)
    }

    // long-press menu: the app, and the workspace it was pressed on
    var menuFor by remember { mutableStateOf<Pair<App, Int?>?>(null) }
    fun menu(a: App, onWs: Int? = null) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        menuFor = a to onWs
    }

    // home pressed: drawer shut, back to the first page
    HomeKey.handler = {
        if (menuFor != null) menuFor = null
        else if (sheet.value > 0) settle(0f)
        else if (pager.currentPage > 0) scope.launch { pager.animateScrollToPage(0) }
    }

    // full drawer hides the whole scene: no sensor while it is up
    LaunchedEffect(Unit) {
        snapshotFlow { sheet.value >= 1f }.collect { dev.hex.strata.Parallax.hold("drawer", it) }
    }

    val taps = remember { TapCounter() }
    // the clock as last drawn, px: depth and ink checks use its real box, not a guess
    var clockBox by remember { mutableStateOf<androidx.compose.ui.unit.IntSize?>(null) }
    val p = cfg.pal

    Box(
        Modifier
            .fillMaxSize()
            // taps are only watched, never consumed: a tap detector here would
            // claim the down and starve the drawer swipe
            .pointerInput(cfg.tapLock) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                    if (cfg.tapLock && taps.tap(up.position)) host.lock()
                }
            }
            .pointerInput(Unit) {
                val vt = VelocityTracker()
                detectVerticalDragGestures(
                    onDragStart = { vt.resetTracking() },
                    onVerticalDrag = { ch, dy ->
                        vt.addPosition(ch.uptimeMillis, ch.position)
                        scope.launch { sheet.snapTo((sheet.value - dy / (hPx * 0.6f)).coerceIn(0f, 1f)) }
                    },
                    onDragEnd = {
                        val v = vt.calculateVelocity().y
                        val open = v < -300 || (abs(v) <= 300 && sheet.value > 0.5f)
                        if (open && sheet.value < 1) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        settle(if (open) 1f else 0f, -v / (hPx * 0.6f))
                    },
                )
            },
    ) {
        // wallpaper, clock between the layers
        DepthScene(
            cfg = cfg,
            veil = { sheet.value },
            // workspace slide: the wall drifts a little; total stays inside the overscan
            drift = {
                if (pages > 1) -((pager.currentPage + pager.currentPageOffsetFraction) / (pages - 1) - 0.5f) * wPx * 0.05f else 0f
            },
            middleInFront = clockBuried(cfg, wPx, hPx, d.density, clockBox),
            middle = {
                if ("clock" in cfg.homeWidgets) Placed(cfg, "clock", wPx, hPx, clockBox, { clockBox = it }) {
                    (1 - sheet.value) * (1 - (pager.currentPage + pager.currentPageOffsetFraction)).coerceIn(0f, 1f)
                }
            },
        )

        // home widgets, first page only, in front of the wallpaper
        for (id in cfg.homeWidgets) if (id != "clock") Placed(cfg, id, wPx, hPx) {
            (1 - sheet.value) * (1 - (pager.currentPage + pager.currentPageOffsetFraction)).coerceIn(0f, 1f)
        }

        // workspaces
        HorizontalPager(
            state = pager,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 48.dp, bottom = 200.dp)
                .graphicsLayer { alpha = 1 - sheet.value },
        ) { i ->
            if (i == 0) Spacer(Modifier.fillMaxSize())
            else Workspace(i, lists.ws[i - 1].mapNotNull { byPkg[it] }, p, ::launch, { menu(it, i) }, if (lists.ws.size > 1 && i == lists.ws.size) ({ lists.removeWorkspace(i) }) else null)
        }

        // status bar where the system one used to be
        TopBar(cfg, wPx, hPx, Modifier.align(Alignment.TopCenter).graphicsLayer { translationY = -size.height * 1.2f * sheet.value })

        // workspace switcher and dock, thumb reach
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 14.dp, end = 14.dp, bottom = 8.dp)
                .graphicsLayer { translationY = size.height * 1.3f * sheet.value },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            WorkspaceBar(pages, pager.currentPage, p, lists.ws.size < 5, { scope.launch { pager.animateScrollToPage(it) } }, lists::addWorkspace)
            Spacer(Modifier.height(8.dp))
            Dock(cfg, lists.pinned.mapNotNull { byPkg[it] }, ::launch, { menu(it) }) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); settle(1f) }
        }

        // the drawer: not composed at all while closed
        if (sheet.value > 0f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { translationY = size.height * (1 - sheet.value) }
                    // swallow taps so nothing falls through to home
                    .pointerInput(Unit) { detectTapGestures { } },
            ) {
                val pull = remember {
                    object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
                        // list at its top and still pulled down: the sheet follows the finger
                        override fun onPostScroll(consumed: androidx.compose.ui.geometry.Offset, available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                            if (available.y <= 0f || source != androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput) return androidx.compose.ui.geometry.Offset.Zero
                            scope.launch { sheet.snapTo((sheet.value - available.y / (hPx * 0.6f)).coerceIn(0f, 1f)) }
                            return available
                        }
                        override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                            // partly pulled down and the finger goes back up: the sheet takes it first
                            if (sheet.value >= 1f || available.y >= 0f) return androidx.compose.ui.geometry.Offset.Zero
                            scope.launch { sheet.snapTo((sheet.value - available.y / (hPx * 0.6f)).coerceIn(0f, 1f)) }
                            return available
                        }
                        override suspend fun onPreFling(available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
                            if (sheet.value >= 1f) return androidx.compose.ui.unit.Velocity.Zero
                            val v = available.y
                            val open = v < -300 || (abs(v) <= 300 && sheet.value > 0.5f)
                            settle(if (open) 1f else 0f, -v / (hPx * 0.6f))
                            return available
                        }
                    }
                }
                Drawer(
                    apps.filter { it.pkg !in lists.hidden },
                    lists.frequent(byPkg),
                    cfg,
                    Modifier.nestedScroll(pull),
                    launch = { a, r -> launch(a, r); scope.launch { sheet.snapTo(0f) } },
                    menu = { menu(it) },
                    onHeaderDrag = { dy -> scope.launch { sheet.snapTo((sheet.value - dy / (hPx * 0.6f)).coerceIn(0f, 1f)) } },
                    onHeaderDragEnd = { settle(if (sheet.value > 0.5f) 1f else 0f) },
                )

            }
        }
        menuFor?.let { (a, onWs) ->
            AppMenu(a, onWs, lists, p, { menuFor = null }, host)
        }
    }
}

/** Set by the activity: the home key pressed while home is already showing. */
object HomeKey {
    var handler: () -> Unit = {}
}

/** Two taps close in time and place, without a double-tap recognizer delaying every single tap. */
class TapCounter {
    private var last = 0L
    private var at = androidx.compose.ui.geometry.Offset.Zero
    fun tap(p: androidx.compose.ui.geometry.Offset): Boolean {
        val now = System.currentTimeMillis()
        val pair = now - last < 300 && (p - at).getDistance() < 48 * 3
        last = if (pair) 0 else now
        at = p
        return pair
    }
}

/** The subject would hide the home clock: draw it in front instead. */
private fun clockBuried(c: Cfg, wPx: Float, hPx: Float, density: Float, box: androidx.compose.ui.unit.IntSize?): Boolean {
    if ("clock" !in c.homeWidgets || c.clockAlwaysBehind(home = true)) return false
    val at = c.placeOf("clock", home = true)!!
    val sc = c.clockSize(home = true)
    return c.clockBuried(
        at.y,
        (box?.height?.toDouble() ?: (dev.hex.strata.clockHeight(c.clockStyle, sc, c.dateFmt) * density)) / hPx,
        x = at.x,
        w = box?.let { it.width / wPx.toDouble() } ?: (0.75 * sc).coerceIn(0.3, 0.95),
        screen = Screen(wPx.toDouble(), hPx.toDouble()),
        dateBelow = c.dateUnder(c.clockStyle),
    )
}

/** A home widget at its spot, fading out as the drawer rises or the pages slide. */
@Composable
private fun Placed(
    cfg: Cfg, id: String, wPx: Float, hPx: Float,
    box: androidx.compose.ui.unit.IntSize? = null,
    onBox: (androidx.compose.ui.unit.IntSize) -> Unit = {},
    alpha: () -> Float,
) {
    val at = cfg.placeOf(id, home = true) ?: dev.hex.strata.Frac(0.5, 0.3)
    val screen = Screen(wPx.toDouble(), hPx.toDouble())
    val (face, date) = if (id == "clock") cfg.clockLum(cfg.clockStyle, at.y, (box?.height ?: 360) / hPx.toDouble(), at.x, (box?.width ?: (wPx * 0.7f).toInt()) / wPx.toDouble(), screen) else null to null
    PlacedAt(at, Modifier.graphicsLayer { this.alpha = alpha() }) {
        Box(Modifier.onSizeChanged { if (it != box) onBox(it) }) { WidgetFace(id, cfg, home = true, lum = if (id == "clock") face else cfg.wallLumAt(at.y, 0.06, at.x, 0.45, screen), dateLum = date) }
    }
}

@Composable
private fun TopBar(cfg: Cfg, wPx: Float, hPx: Float, modifier: Modifier) {
    // dark ink over a bright sky, like a light status bar
    val p = cfg.pal.inkFor(cfg.wallLumAt(0.0, 0.035, w = 1.0, screen = Screen(wPx.toDouble(), hPx.toDouble())))
    val now by Sys.now.collectAsState()
    val bat by Sys.battery.collectAsState()
    val net by Sys.net.collectAsState()
    val look = LocalLook.current
    fun t(s: Float, c: androidx.compose.ui.graphics.Color = p.fg.c(), w: FontWeight = FontWeight.Bold) =
        T.mono(look, s, c, w, 0.5f).copy(shadow = Shadow(p.bg.c().copy(alpha = 0.8f), blurRadius = 8f))
    val bg = if (cfg.barSolid) Modifier.background(p.bg.c().copy(alpha = 0.85f))
    else Modifier.background(Brush.verticalGradient(listOf(p.bg.c().copy(alpha = 0.55f), p.bg.c().copy(alpha = 0f))))
    Row(
        modifier.fillMaxWidth().then(bg).statusBarsPadding().padding(horizontal = 18.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(Sys.hhmm(now, cfg.hour24), style = t(14f))
        if (cfg.barDay) {
            Box(Modifier.padding(horizontal = 8.dp).size(3.dp).background(p.primary.c()))
            Text("${Sys.weekdayEn[now.dayOfWeek.value - 1]} ${now.dayOfMonth}", style = t(11f, p.fg.c().copy(alpha = 0.7f), FontWeight.Normal), maxLines = 1)
        }
        Spacer(Modifier.weight(1f))
        Row(
            Modifier
                .background(p.bg.c().copy(alpha = 0.45f), CircleShape)
                .border(1.dp, p.fg.c().copy(alpha = 0.10f), CircleShape)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (cfg.barNet) {
                val sims = net.sims.joinToString(" ") { s -> "${s.type} " + "▂▄▆█".take(s.level.coerceIn(0, 4)).padEnd(4, '·') }
                Text(if (net.kind == "wifi") "󰖩 $sims" else if (net.kind == "air") "󰀝" else sims, style = t(10f, w = FontWeight.Normal).copy(fontFamily = Fonts.mono))
                Box(Modifier.padding(horizontal = 8.dp).size(1.dp, 10.dp).background(p.fg.c().copy(alpha = 0.2f)))
            }
            BatteryGlyph(bat.level, bat.charging, p)
            if (cfg.barPct) Text("${bat.level}", style = t(11f), modifier = Modifier.padding(start = 5.dp))
        }
    }
}

/** hyprland-style workspace switcher, above the dock. */
@Composable
private fun WorkspaceBar(pages: Int, current: Int, p: Pal, canAdd: Boolean, go: (Int) -> Unit, add: () -> Unit) {
    val look = LocalLook.current
    Row(
        Modifier.background(p.bg.c().copy(alpha = 0.38f), RoundedCornerShape(8.dp)).padding(start = 4.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0 until pages) {
            val on = i == current
            Box(
                Modifier.size(if (look.mono) 24.dp else 22.dp, 18.dp).noRippleClick { go(i) },
                contentAlignment = Alignment.Center,
            ) {
                if (look.mono) {
                    Box(
                        Modifier.size(20.dp, 18.dp)
                            .background(p.primary.c().copy(alpha = if (on) T.selectedFill else 0f), RoundedCornerShape(3.dp))
                            .border(1.dp, if (on) p.primary.c() else p.muted.c().copy(alpha = 0.3f), RoundedCornerShape(3.dp)),
                        contentAlignment = Alignment.Center,
                    ) { Text("${i + 1}", style = T.mono(look, 10f, if (on) p.fg.c() else p.muted.c(), FontWeight.Bold)) }
                } else {
                    Box(Modifier.size(if (on) 16.dp else 6.dp, 6.dp).background(p.fg.c().copy(alpha = if (on) 1f else 0.4f), RoundedCornerShape(3.dp)))
                }
            }
        }
        if (canAdd) Text("+", style = T.mono(look, 13f, p.muted.c().copy(alpha = 0.8f)), modifier = Modifier.noRippleClick(add).padding(start = 6.dp, end = 10.dp, top = 4.dp, bottom = 4.dp))
        else Spacer(Modifier.width(4.dp))
    }
}

@Composable
private fun Dock(cfg: Cfg, pins: List<App>, launch: (App, Rect?) -> Unit, menu: (App) -> Unit, openDrawer: () -> Unit) {
    val p = cfg.pal
    val look = LocalLook.current
    Panel(alpha = 0.55f, padding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 8.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                for (a in pins) IconCell(a, 48.dp, if (cfg.dockLabels) a.label.lowercase() else null, p, launch, labelSize = 9f, labelColor = p.muted, onMenu = menu)
                if (pins.isEmpty()) Text(
                    if (look.mono) "long-press an app → pin to dock" else "Long-press an app to pin it here",
                    style = T.mono(look, 10f, p.muted.c()),
                )
            }
            // the whole strip is a big tap target for the drawer
            Box(Modifier.fillMaxWidth().noRippleClick(openDrawer).padding(top = 10.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
                if (look.kanji) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("起動", style = T.jp(11f, p.primary.c()))
                    Spacer(Modifier.width(8.dp))
                    Text("APPS · SWIPE UP", style = T.eyebrow(look, p.muted.c(), 0.9f))
                } else Box(Modifier.padding(vertical = 3.dp).size(36.dp, 4.dp).background(p.fg.c().copy(alpha = 0.35f), RoundedCornerShape(2.dp)))
            }
        }
    }
}

@Composable
private fun Workspace(i: Int, list: List<App>, p: Pal, launch: (App, Rect?) -> Unit, menu: (App) -> Unit, remove: (() -> Unit)?) {
    val look = LocalLook.current
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (look.kanji) {
                Text(kanjiNum[i], style = T.jp(26f, p.primary.c()))
                Spacer(Modifier.width(10.dp))
            }
            Text(
                if (look.mono) "WORKSPACE ${i + 1}" else "Page ${i + 1}",
                style = if (look.mono) T.eyebrow(look, p.muted.c(), 1.1f) else T.sans(15f, p.muted.c(), FontWeight.SemiBold),
            )
            Spacer(Modifier.weight(1f))
            if (list.isEmpty() && remove != null) Text("[remove]", style = T.mono(look, 11f, p.muted.c()), modifier = Modifier.noRippleClick(remove))
        }
        Spacer(Modifier.height(14.dp))
        if (list.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Panel(alpha = 0.5f, padding = PaddingValues(16.dp)) {
                    Text("empty workspace\nlong-press any app → send to ${kanjiNum[i]}", style = T.mono(look, 11f, p.muted.c()), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        } else Panel(alpha = 0.45f, padding = PaddingValues(6.dp)) {
            LazyVerticalGrid(GridCells.Fixed(4), userScrollEnabled = false) {
                items(list, key = { it.pkg }) { a ->
                    IconCell(a, 48.dp, a.label, p, launch, Modifier.padding(vertical = 8.dp), onMenu = menu)
                }
            }
        }
    }
}

/** An icon with an optional label; reports where it is so the app grows out of it. */
@Composable
private fun IconCell(
    a: App,
    size: androidx.compose.ui.unit.Dp,
    label: String?,
    p: Pal,
    launch: (App, Rect?) -> Unit,
    modifier: Modifier = Modifier,
    labelSize: Float = 10.5f,
    labelColor: Int = p.fg,
    onMenu: ((App) -> Unit)? = null,
) {
    var bounds by remember { mutableStateOf<Rect?>(null) }
    Column(
        modifier
            .onGloballyPositioned { bounds = it.boundsInWindow() }
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onLongClick = onMenu?.let { { it(a) } }, onClick = { launch(a, bounds) }),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AppIcon(a, size)
        if (label != null) Text(
            label, style = T.mono(LocalLook.current, labelSize, labelColor.c()),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp).widthIn(max = 72.dp),
        )
    }
}

fun Modifier.noRippleClick(on: () -> Unit) = composed {
    combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = on)
}

/** Long-press menu for an app: a panel at thumb height over a dim veil. */
@Composable
private fun AppMenu(a: App, onWs: Int?, lists: Lists, p: Pal, close: () -> Unit, host: HomeHost) {
    val look = LocalLook.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    @Composable
    fun item(glyph: String, label: String, on: () -> Unit) = Row(
        Modifier.fillMaxWidth().noRippleClick { close(); on() }.padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(32.dp)) { Mark(glyph, p.primary.c(), 16f) }
        Text(if (look.mono) label else label.replaceFirstChar { it.uppercase() }, style = T.mono(look, 14f, p.fg.c()))
    }
    Box(
        Modifier.fillMaxSize().background(p.bg.c().copy(alpha = 0.5f)).pointerInput(Unit) { detectTapGestures { close() } },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Panel(
            Modifier.navigationBarsPadding().padding(14.dp).pointerInput(Unit) { detectTapGestures { } },
            alpha = 0.94f,
            padding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp),
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(a, 34.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(a.label, style = T.mono(look, 15f, p.fg.c(), FontWeight.Bold))
                }
                Spacer(Modifier.height(6.dp))
                item("力", if (a.pkg in lists.pinned) "unpin from dock" else "pin to dock") { lists.togglePin(a.pkg) }
                Text("SEND TO WORKSPACE", style = T.eyebrow(look, p.muted.c()), modifier = Modifier.padding(top = 2.dp, bottom = 8.dp))
                Row {
                    val n = lists.ws.size + if (lists.ws.size < 5) 1 else 0
                    for (i in 1..n) {
                        val on = i == onWs
                        Box(
                            Modifier.padding(end = 8.dp).size(44.dp)
                                .background(p.primary.c().copy(alpha = if (on) T.selectedFill else 0.04f), RoundedCornerShape(T.radius(look) - 2.dp))
                                .border(1.dp, if (on) p.primary.c() else p.muted.c().copy(alpha = 0.35f), RoundedCornerShape(T.radius(look) - 2.dp))
                                .noRippleClick { close(); lists.sendTo(a.pkg, i) },
                            contentAlignment = Alignment.Center,
                        ) { Text(if (i <= lists.ws.size) "${i + 1}" else "+", style = T.mono(look, 15f, p.fg.c(), FontWeight.Bold)) }
                    }
                }
                Spacer(Modifier.height(4.dp))
                if (onWs != null) item("外", "remove from workspace") { lists.removeFromWorkspace(a.pkg) }
                item("隠", "hide from drawer") { lists.toggleHidden(a.pkg) }
                item("情", "app info") {
                    ctx.startActivity(
                        android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + a.pkg))
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
        }
    }
}
