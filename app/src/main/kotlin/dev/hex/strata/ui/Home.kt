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
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hex.strata.App
import dev.hex.strata.Apps
import dev.hex.strata.Cfg
import dev.hex.strata.Pal
import dev.hex.strata.Screen
import dev.hex.strata.Store
import dev.hex.strata.Sys
import kotlinx.coroutines.launch
import dev.hex.strata.Wall
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import kotlinx.coroutines.delay
import dev.hex.strata.Vault
import kotlin.math.abs

private val kanjiNum = listOf("一", "二", "三", "四", "五", "六")

/** What the home screen asks of the activity it lives in. */
interface HomeHost {
    fun launch(app: App, from: Rect?)
    fun lock()
    /** The lock screen editor. */
    fun editLock()
    /** Settings, or straight into one of its screens ("walls", "crop"). */
    fun settings(sub: String? = null)
    /** The vault, after its gesture. */
    fun vault()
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

    /** Move [pkg] into the dock (list 0) or workspace [list], before [before]. False when the dock is full. */
    fun place(pkg: String, list: Int, before: String? = null): Boolean {
        if (list == 0 && pkg !in pinned && pinned.size >= 5) return false
        val pins = (pinned - pkg).toMutableList()
        val w = ws.map { (it - pkg).toMutableList() }.toMutableList()
        while (list > 0 && w.size < list) w.add(mutableListOf())
        val target = if (list == 0) pins else w[list - 1]
        val i = before?.let { target.indexOf(it) } ?: -1
        if (i < 0) target += pkg else target.add(i, pkg)
        pinned = pins
        ws = w
        Store.pins = pinned
        Store.workspaces = ws
        return true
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
    // the vault hides and shows apps from its own screen
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { lists.hidden = Store.hidden; onPauseOrDispose { } }
    CompositionLocalProvider(LocalLists provides lists) { HomeBody(host, cfg, apps, byPkg, lists) }
}

@Composable
private fun HomeBody(host: HomeHost, cfg: Cfg, apps: List<App>, byPkg: Map<String, App>, lists: Lists) {

    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val d = LocalDensity.current
    val conf = LocalConfiguration.current
    // the whole window, as the lock measures it: screenHeightDp leaves out the bars
    val win = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val hPx = if (win.height > 0) win.height.toFloat() else with(d) { conf.screenHeightDp.dp.toPx() }
    val wPx = if (win.width > 0) win.width.toFloat() else with(d) { conf.screenWidthDp.dp.toPx() }

    // drawer: 0 closed → 1 open, driven directly by the finger
    val sheet = remember { Animatable(0f) }
    val pages = 1 + lists.ws.size
    val pager = rememberPagerState { pages }

    fun settle(target: Float, velocity: Float = 0f) = scope.launch {
        sheet.animateTo(target, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 520f), velocity)
    }

    // control center: 0 closed → 1 open, pulled down from anywhere on home
    val cc = remember { Animatable(0f) }
    fun ccTo(target: Float, velocity: Float = 0f) = scope.launch {
        cc.animateTo(target, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 520f), velocity)
    }
    var dragDir by remember { mutableIntStateOf(0) } // -1 drawer, 1 control center
    // while either sheet is out, a pull on the Strata bar over home opens nothing (see BarService.homeSheet)
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { cc.value > 0f || sheet.value > 0f }.collect { out ->
            dev.hex.strata.BarService.homeSheet = out
        }
    }
    DisposableEffect(Unit) { onDispose { dev.hex.strata.BarService.homeSheet = false } }

    fun launch(a: App, from: Rect?) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        lists.launched(a.pkg)
        host.launch(a, from)
    }

    // long-press menu: the app, and the workspace it was pressed on
    var menuFor by remember { mutableStateOf<Pair<App, Int?>?>(null) }
    // a picture for an app's icon; held here since the menu closes before the picker returns
    var iconFor by remember { mutableStateOf<String?>(null) }
    val pickIcon = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
        val pkg = iconFor
        if (uri != null && pkg != null) scope.launch {
            Wall.iconFrom(uri, pkg)?.let { Store.set(Store.cfg.value.withIconOverride(pkg, "image", it)) }
        }
    }
    fun menu(a: App, onWs: Int? = null) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        menuFor = a to onWs
    }

    // open/closed only changes at 0: reading the animated value here would recompose home every frame
    val drawerOpen by remember { derivedStateOf { sheet.value > 0f } }
    val ccOpen by remember { derivedStateOf { cc.value > 0f } }
    var drawerWarm by remember { mutableStateOf(false) }
    var ccWarm by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(600); drawerWarm = true; delay(400); ccWarm = true }
    // home leaves the screen: come back to it closed, not to a half-open panel
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) {
        scope.launch { sheet.snapTo(0f) }
        scope.launch { cc.snapTo(0f) }
        menuFor = null
    }
    val drawerApps = remember(apps, lists.hidden) { apps.filter { it.pkg !in lists.hidden } }
    val frequentApps by remember(byPkg) { derivedStateOf { lists.frequent(byPkg) } }
    val es = remember { EditState() }
    val sheets = remember { SheetHost() }
    fun enterEdit() {
        if (es.editing) return
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        es.editing = true
    }
    fun exitEdit() {
        es.sel = null
        es.editing = false
    }

    // home pressed: drawer shut, back to the first page
    HomeKey.handler = {
        if (cc.value > 0) ccTo(0f)
        else if (sheets.content != null) sheets.close()
        else if (es.editing) exitEdit()
        else if (menuFor != null) menuFor = null
        else if (sheet.value > 0) settle(0f)
        else if (pager.currentPage > 0) scope.launch { pager.animateScrollToPage(0) }
    }

    // full drawer hides the whole scene: no sensor while it is up
    LaunchedEffect(Unit) {
        snapshotFlow { sheet.value >= 1f || cc.value >= 1f }.collect { dev.hex.strata.Parallax.hold("drawer", it) }
    }

    val taps = remember { TapCounter() }
    // the clock as last drawn, px: depth and ink checks use its real box, not a guess
    var clockBox by remember { mutableStateOf<androidx.compose.ui.unit.IntSize?>(null) }
    val p = cfg.pal
    val editCallbacks = remember(es) {
        EditCallbacks(
            blocked = { sheets.content != null },
            ids = { if (pager.currentPage == 0) Store.cfg.value.homeWidgets else emptyList() },
            fixed = emptySet(),
            scaleOf = { Store.cfg.value.wScale(it, home = true).toFloat() },
            stretchOf = { Store.cfg.value.wStretch(it, home = true) },
            place = { id, at -> scope.launch { Store.set(Store.cfg.value.withPlace(id, at, home = true)) } },
            scale = { id, v -> scope.launch { Store.set(Store.cfg.value.withStyle(id, "s", v.toDouble(), home = true)) } },
            stretch = { id, v -> scope.launch { Store.set(Store.cfg.value.withStretch(id, v, home = true)) } },
            tap = { id ->
                if (id == "clock") sheets.show { ClockSheet(lock = false, scope) }
                else sheets.show { WidgetSheet(id, home = true, scope, sheets, onRemove = { removeWidget(scope, id) }) }
            },
            remove = { id -> removeWidget(scope, id) },
            top = 0.06f,
            bottom = 0.86f,
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            // taps are only watched, never consumed: a tap detector here would
            // claim the down and starve the drawer swipe
            // widgets in edit mode: claims only touches that land on one
            .editGestures(es, editCallbacks, haptic)
            .vaultGestures { if (!es.editing) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); host.vault() } }
            // taps and long presses are only watched, never consumed: a detector
            // here would claim the down and starve the drawer swipe
            .pointerInput(cfg.tapLock) {
                var pendingLock: kotlinx.coroutines.Job? = null
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var up: androidx.compose.ui.input.pointer.PointerInputChange? = null
                    var ended = false
                    withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        up = waitForUpOrCancellation()
                        ended = true
                    }
                    if (!ended) {
                        // held still on empty space: edit mode (icons and widgets have their own long press)
                        val onSomething = es.iconRects.values.any { it.contains(down.position) } ||
                            es.rects.values.any { it.contains(down.position) }
                        val moved = currentEvent.changes.any { it.isConsumed || (it.position - down.position).getDistance() > viewConfiguration.touchSlop }
                        if (!onSomething && !moved && sheet.value == 0f) enterEdit()
                        // held on a widget: straight to that widget's own menu, in edit mode with it picked
                        val widget = es.rects.entries.filter { it.value.contains(down.position) }.minByOrNull { it.value.width * it.value.height }?.key
                        if (widget != null && !moved && sheet.value == 0f && !es.editing) {
                            enterEdit()
                            es.sel = widget
                            editCallbacks.tap(widget)
                        }
                        return@awaitEachGesture
                    }
                    val u = up ?: return@awaitEachGesture
                    if (es.editing) {
                        if (!u.isConsumed && es.dragPkg == null) exitEdit()
                        return@awaitEachGesture
                    }
                    // a third tap means the vault's triple tap: hold the lock until that can't come
                    if (pendingLock?.isActive == true) { pendingLock?.cancel(); pendingLock = null; return@awaitEachGesture }
                    if (cfg.tapLock && taps.tap(u.position)) {
                        val v = Vault.cfg.value
                        if (v.armed && "triple" in v.gestures) pendingLock = scope.launch { delay(380); host.lock() }
                        else host.lock()
                    }
                }
            }
            .pointerInput(es.editing) {
                if (es.editing) return@pointerInput // no drawer while arranging
                val vt = VelocityTracker()
                var lastDy = 0f
                detectVerticalDragGestures(
                    onDragStart = { lastDy = 0f; vt.resetTracking(); dragDir = if (sheet.value > 0) -1 else if (cc.value > 0) 1 else 0 },
                    onVerticalDrag = { ch, dy ->
                        vt.addPosition(ch.uptimeMillis, ch.position)
                        if (dragDir == 0 && dy != 0f) dragDir = if (dy < 0) -1 else 1
                        if (abs(dy) > 0.5f) lastDy = dy
                        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                            if (dragDir > 0) cc.snapTo((cc.value + dy / (hPx * 0.6f)).coerceIn(0f, 1f))
                            else sheet.snapTo((sheet.value - dy / (hPx * 0.6f)).coerceIn(0f, 1f))
                        }
                    },
                    onDragEnd = {
                        val v = vt.calculateVelocity().y
                        if (dragDir > 0) {
                            dragDir = 0
                            // no fling (finger paused before lifting): past 15%, go the way it was last moving
                            val open = v > 300 || (abs(v) <= 300 && (cc.value > 0.5f || cc.value > 0.15f && lastDy > 0))
                            if (open && cc.value < 1) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            ccTo(if (open) 1f else 0f, v / (hPx * 0.6f))
                            return@detectVerticalDragGestures
                        }
                        dragDir = 0
                        val open = v < -300 || (abs(v) <= 300 && (sheet.value > 0.5f || sheet.value > 0.15f && lastDy < 0))
                        if (open && sheet.value < 1) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        settle(if (open) 1f else 0f, -v / (hPx * 0.6f))
                    },
                    // the system took the touch mid-drag (a gesture, a dialog): never leave a sheet half-way
                    onDragCancel = {
                        if (dragDir > 0) ccTo(if (cc.value > 0.5f) 1f else 0f, 0f)
                        else settle(if (sheet.value > 0.5f) 1f else 0f)
                        dragDir = 0
                    },
                )
            },
    ) {
        // wallpaper, clock between the layers
        DepthScene(
            cfg = cfg,
            veil = { maxOf(sheet.value, cc.value) },
            sheets = { androidx.compose.ui.geometry.Offset(cc.value, sheet.value) },
            // workspace slide: the wall drifts a little; total stays inside the overscan
            drift = {
                if (pages > 1) -((pager.currentPage + pager.currentPageOffsetFraction) / (pages - 1) - 0.5f) * wPx * 0.05f else 0f
            },
            // editing: in front, where its frame can be seen and touched
            middleInFront = es.editing || clockBuried(cfg, wPx, hPx, d.density, clockBox),
            middle = {
                if ("clock" in cfg.homeWidgets) Placed(cfg, "clock", wPx, hPx, es, clockBox, { clockBox = it }) {
                    (1 - 3 * maxOf(sheet.value, cc.value)).coerceAtLeast(0f) * (1 - (pager.currentPage + pager.currentPageOffsetFraction)).coerceIn(0f, 1f)
                }
            },
        )

        // home widgets, first page only, in front of the wallpaper
        for (id in cfg.homeWidgets) if (id != "clock") Placed(cfg, id, wPx, hPx, es) {
            (1 - 3 * maxOf(sheet.value, cc.value)).coerceAtLeast(0f) * (1 - (pager.currentPage + pager.currentPageOffsetFraction)).coerceIn(0f, 1f)
        }

        // workspaces
        HorizontalPager(
            state = pager,
            // neighbours stay composed: a swipe slides a built page in instead of building it mid-gesture
            beyondViewportPageCount = 1,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 48.dp, bottom = 200.dp)
                // gone in the first third of either pull (drawer up, control center down): nothing
                // half-faded drawn under a sheet, and nothing at all once it's past a third
                .graphicsLayer { alpha = (1 - 3 * maxOf(sheet.value, cc.value)).coerceAtLeast(0f); compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha },
        ) { i ->
            // a workspace just deleted is still laid out once with the old page count: draw nothing for it
            val ws = if (i == 0) null else lists.ws.getOrNull(i - 1)
            if (ws == null) Spacer(Modifier.fillMaxSize())
            else Workspace(
                i, ws.mapNotNull { byPkg[it] }, p, ::launch, { menu(it, i) },
                // any workspace can go, full or not: its apps stay in the drawer
                { lists.removeWorkspace(i); scope.launch { pager.scrollToPage((i - 1).coerceAtLeast(0)) } },
                es, { pkg -> lists.removeFromWorkspace(pkg) }, { addTo(sheets, apps, lists, i, p) },
            )
        }

        // status bar where the system one used to be
        TopBar(cfg, wPx, hPx, Modifier.align(Alignment.TopCenter).graphicsLayer { translationY = -size.height * 1.2f * maxOf(sheet.value, cc.value) })

        // workspace switcher and dock, thumb reach
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 14.dp, end = 14.dp, bottom = 8.dp)
                .graphicsLayer {
                    // out of the way ahead of the sheet, and not drawn at all once it's out
                    val v = (maxOf(sheet.value, cc.value) * 3).coerceAtMost(1f)
                    translationY = size.height * 1.3f * v
                    alpha = if (v >= 1f) 0f else 1f
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // the page is read inside the bar: a page change recomposes the bar, not the whole home
            WorkspaceBar(pages, { pager.currentPage }, p, lists.ws.size < 5, { scope.launch { pager.animateScrollToPage(it) } }, lists::addWorkspace, es)
            Spacer(Modifier.height(8.dp))
            Dock(
                cfg, lists.pinned.mapNotNull { byPkg[it] }, ::launch, { menu(it) }, es,
                onUnpin = { lists.togglePin(it) },
                onAdd = { addTo(sheets, apps, lists, 0, p) },
                tools = {
                    EditTool("件", "widgets", p, modifier = Modifier.weight(1f)) {
                        scope.launch { pager.animateScrollToPage(0) }
                        sheets.show { WidgetGallery(home = true) { id -> sheets.close(); addWidget(scope, es, id) } }
                    }
                    EditTool("壁", "wallpaper", p, modifier = Modifier.weight(1f)) { exitEdit(); host.settings("walls") }
                    EditTool("切", "crop", p, modifier = Modifier.weight(1f)) { exitEdit(); host.settings("crop") }
                    EditTool("錠", "lock", p, modifier = Modifier.weight(1f)) { exitEdit(); host.editLock() }
                    EditTool("設", "settings", p, modifier = Modifier.weight(1f)) { exitEdit(); host.settings() }
                    EditTool("完", "done", p, strong = true, modifier = Modifier.weight(1f)) { exitEdit() }
                },
            ) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); settle(1f) }
        }

        // the drawer: built once shortly after start, then parked below the screen,
        // so opening it never pays for a first composition
        if ((drawerWarm || drawerOpen)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { translationY = size.height * (1 - sheet.value); alpha = if (sheet.value > 0f) 1f else 0f }
                    // swallow taps so nothing falls through to home
                    .pointerInput(Unit) { detectTapGestures { } },
            ) {
                val pull = remember {
                    object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
                        // list at its top and still pulled down: the sheet follows the finger
                        override fun onPostScroll(consumed: androidx.compose.ui.geometry.Offset, available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                            if (available.y <= 0f || source != androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput) return androidx.compose.ui.geometry.Offset.Zero
                            scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { sheet.snapTo((sheet.value - available.y / (hPx * 0.6f)).coerceIn(0f, 1f)) }
                            return available
                        }
                        override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                            // partly pulled down and the finger goes back up: the sheet takes it first
                            if (sheet.value >= 1f || available.y >= 0f) return androidx.compose.ui.geometry.Offset.Zero
                            scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { sheet.snapTo((sheet.value - available.y / (hPx * 0.6f)).coerceIn(0f, 1f)) }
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
                    drawerApps,
                    frequentApps,
                    cfg,
                    Modifier.nestedScroll(pull),
                    launch = { a, r -> launch(a, r); scope.launch { sheet.snapTo(0f) } },
                    menu = { menu(it) },
                    onHeaderDrag = { dy -> scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { sheet.snapTo((sheet.value - dy / (hPx * 0.6f)).coerceIn(0f, 1f)) } },
                    onHeaderDragEnd = { v -> settle(if (v > 300 || (v >= -300 && sheet.value < 0.5f)) 0f else 1f, -v / (hPx * 0.6f)) },
                    open = { drawerOpen },
                )

            }
        }
        if (es.editing) Guides(es, p)
        menuFor?.let { (a, onWs) ->
            AppMenu(a, onWs, lists, p, { menuFor = null }, host) {
                iconFor = it
                pickIcon.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
        }
        // the icon being carried, under the finger
        es.dragPkg?.let { pkg ->
            byPkg[pkg]?.let { a ->
                Box(Modifier.graphicsLayer { translationX = es.dragAt.x - 29.dp.toPx(); translationY = es.dragAt.y - 29.dp.toPx(); scaleX = 1.1f; scaleY = 1.1f }) { AppIcon(a, 58.dp) }
            }
        }
        // control center, composed only while pulled
        HomeKey.cc = { if (cc.value == 0f && !es.editing) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); ccTo(1f) } }
        if (ccWarm || ccOpen) Box(Modifier.fillMaxSize().graphicsLayer { translationY = -(1 - cc.value) * size.height; alpha = if (cc.value > 0f) 1f else 0f }) {
            ControlCenter(
                onDrag = { dy -> scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { cc.snapTo((cc.value + dy / (hPx * 0.6f)).coerceIn(0f, 1f)) } },
                // let go after pushing it up: a fifth of the way, or any upward flick, puts it away
                onDragEnd = { v -> ccTo(if (v < -250 || (v <= 300 && cc.value < 0.8f)) 0f else 1f, v / (hPx * 0.6f)) },
                onClose = { ccTo(0f) },
                open = ccOpen,
            )
        }

        SheetLayer(sheets)
    }
}

/** Where a carried icon lands, from the boxes the icons and page numbers reported. */
fun dropIcon(es: EditState, lists: Lists, haptic: androidx.compose.ui.hapticfeedback.HapticFeedback) {
    val pkg = es.dragPkg ?: return
    val at = es.dragAt
    es.dragPkg = null
    val onIcon = es.iconRects.entries.firstOrNull { (k, r) -> r.contains(at) && !k.endsWith(":$pkg") && k != "dock" }
    val ok = when {
        onIcon != null -> {
            val (list, before) = onIcon.key.split(":", limit = 2)
            lists.place(pkg, list.toInt(), before)
        }
        else -> es.pageRects.entries.firstOrNull { it.value.contains(at) && it.key > 0 }?.let { lists.place(pkg, it.key) }
            ?: es.iconRects["dock"]?.takeIf { it.contains(at) }?.let { lists.place(pkg, 0) }
            ?: true
    }
    haptic.performHapticFeedback(if (ok) HapticFeedbackType.TextHandleMove else HapticFeedbackType.LongPress)
}

private fun removeWidget(scope: kotlinx.coroutines.CoroutineScope, id: String) = scope.launch {
    val c = Store.cfg.value
    Store.set(c.copy(homeWidgets = c.homeWidgets - id).unplaced(id, home = true))
}

/** A new widget goes under the lowest one, centred, above the dock, and comes in selected. */
private fun addWidget(scope: kotlinx.coroutines.CoroutineScope, es: EditState, id: String) = scope.launch {
    val c = Store.cfg.value
    val h = es.rects.values.maxOfOrNull { it.bottom } ?: 0f
    var y = 0.25
    val total = android.content.res.Resources.getSystem().displayMetrics.heightPixels.toDouble()
    if (h > 0) y = maxOf(y, h / total + 0.025)
    if (y > 0.6) y = 0.4
    Store.set(c.copy(homeWidgets = c.homeWidgets + id).withPlace(id, dev.hex.strata.Frac(0.5, y), home = true))
    es.sel = id
}

/** Pick an app that is on no page yet and put it on [list]. */
private fun addTo(sheets: SheetHost, apps: List<App>, lists: Lists, list: Int, p: Pal) {
    val taken = lists.pinned.toSet() + lists.ws.flatten()
    val free = apps.filter { it.pkg !in lists.hidden && it.pkg !in taken }
    sheets.show { AppPicker(free, p) { a -> sheets.close(); lists.place(a.pkg, list) } }
}

/** Set by the activity: the home key pressed while home is already showing. */
object HomeKey {
    var handler: () -> Unit = {}
    /** Open home's control center (the stock shade was pulled over home). */
    var cc: () -> Unit = {}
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
internal fun clockBuried(c: Cfg, wPx: Float, hPx: Float, density: Float, box: androidx.compose.ui.unit.IntSize?): Boolean {
    if ("clock" !in c.homeWidgets || c.clockAlwaysBehind(home = true)) return false
    val at = c.placeOf("clock", home = true)!!
    val sc = c.clockSize(home = true)
    return c.clockBuried(
        at.y,
        (box?.height?.toDouble() ?: (dev.hex.strata.clockHeight(c.clockStyle, sc, c.dateFmt) * density)) / hPx,
        x = at.x,
        w = box?.let { it.width / wPx.toDouble() } ?: (0.75 * sc).coerceIn(0.3, 0.95),
        screen = Screen(wPx / density.toDouble(), hPx / density.toDouble()),
        dateBelow = c.dateUnder(c.clockStyle),
        seeThrough = c.clockStyle == dev.hex.strata.ClockStyle.glass,
    )
}

/** A home widget at its spot, fading out as the drawer rises or the pages slide. */
@Composable
private fun Placed(
    cfg: Cfg, id: String, wPx: Float, hPx: Float,
    es: EditState,
    box: androidx.compose.ui.unit.IntSize? = null,
    onBox: (androidx.compose.ui.unit.IntSize) -> Unit = {},
    alpha: () -> Float,
) {
    val at = es.live[id] ?: cfg.placeOf(id, home = true) ?: dev.hex.strata.Frac(0.5, 0.3)
    val density = LocalDensity.current.density
    val screen = Screen(wPx / density.toDouble(), hPx / density.toDouble())
    val (face, date) = if (id == "clock") cfg.clockLum(cfg.clockStyle, at.y, (box?.height ?: 360) / hPx.toDouble(), at.x, (box?.width ?: (wPx * 0.7f).toInt()) / wPx.toDouble(), screen) else null to null
    PlacedAt(at, Modifier.graphicsLayer { this.alpha = alpha(); compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha }) {
        Box(Modifier.onSizeChanged { if (it != box) onBox(it) }.editFrame(es, id, cfg.pal)) { WidgetFace(id, cfg, home = true, scale = es.liveScale[id], stretch = es.liveStretch[id], lum = if (id == "clock") face else cfg.wallLumAt(at.y, 0.06, at.x, 0.45, screen), dateLum = date) }
    }
}

@Composable
private fun TopBar(cfg: Cfg, wPx: Float, hPx: Float, modifier: Modifier) {
    val density = LocalDensity.current.density
    // dark ink over a bright sky, like a light status bar
    val p = cfg.pal.inkFor(cfg.wallLumAt(0.0, 0.035, w = 1.0, screen = Screen(wPx / density.toDouble(), hPx / density.toDouble())))
    val now by Sys.now.collectAsState()
    val bat by Sys.battery.collectAsState()
    val net by Sys.net.collectAsState()
    // the speed reads once a second only while home is up and lit
    val live by Sys.live.collectAsState()
    DisposableEffect(live, cfg.barNet) {
        val on = live && cfg.barNet
        if (on) dev.hex.strata.Traffic.watch(true)
        onDispose { if (on) dev.hex.strata.Traffic.watch(false) }
    }
    val rate by dev.hex.strata.Traffic.rate.collectAsState()
    val look = LocalLook.current
    fun t(s: Float, c: androidx.compose.ui.graphics.Color = p.fg.c(), w: FontWeight = FontWeight.Bold) =
        T.mono(look, s, c, w, 0.5f).copy(shadow = Shadow(p.bg.c().copy(alpha = 0.8f), blurRadius = 8f))
    val bg = if (cfg.barSolid) Modifier.background(p.bg.c().copy(alpha = 0.85f))
    else Modifier.background(Brush.verticalGradient(listOf(p.bg.c().copy(alpha = 0.55f), p.bg.c().copy(alpha = 0f))))
    // a punch-hole near either edge: keep the time and the pill clear of it. One in the middle:
    // the time keeps left of it and the pill right of it, the hole's width left free between
    val view = androidx.compose.ui.platform.LocalView.current
    val cut = remember(view) {
        topCutout(view)?.let { r ->
            val w = (view.width.takeIf { it > 0 } ?: view.resources.displayMetrics.widthPixels).toFloat()
            when {
                r.centerX() < w / 3 -> Triple(r.right / density, 0f, null)
                r.centerX() > w * 2 / 3 -> Triple(0f, (w - r.left) / density, null)
                else -> Triple(0f, 0f, r.left / density to (w - r.right) / density)
            }
        } ?: Triple(0f, 0f, null)
    }
    val mid = cut.third
    Row(
        modifier.fillMaxWidth().then(bg).statusBarsPadding()
            .padding(start = maxOf(18f, cut.first + 8f).dp, end = maxOf(18f, cut.second + 8f).dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // left of a centred hole: the time and day fit what's left of it (the day goes first)
        Row(if (mid != null) Modifier.width((mid.first - 18f - 10f).dp) else Modifier, verticalAlignment = Alignment.CenterVertically) {
            Text(Sys.hhmm(now, cfg.hour24), style = t(14f), maxLines = 1, softWrap = false)
            if (cfg.barDay) {
                Box(Modifier.padding(horizontal = 8.dp).size(3.dp).background(p.primary.c()))
                Text("${Sys.weekdayEn[now.dayOfWeek.value - 1]} ${now.dayOfMonth}", style = t(11f, p.fg.c().copy(alpha = 0.7f), FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Clip, softWrap = false)
            }
        }
        Spacer(Modifier.weight(1f))
        Row(
            Modifier
                .then(if (mid != null) Modifier.widthIn(max = (mid.second - 18f - 10f).dp) else Modifier)
                .background(p.bg.c().copy(alpha = 0.45f), CircleShape)
                .border(1.dp, p.fg.c().copy(alpha = 0.10f), CircleShape)
                .padding(horizontal = if (mid != null) 7.dp else 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (cfg.barNet) {
                val glyph = t(11f, w = FontWeight.Normal).copy(fontFamily = Fonts.mono)
                when {
                    net.kind == "air" -> Text("󰀝", style = glyph)
                    net.sims.isEmpty() && net.kind != "wifi" -> Text("󰖪", style = glyph.copy(color = p.muted.c()))
                    else -> {
                        if (net.kind != "none") Speed(rate, p.fg.c(), Modifier.padding(end = if (mid != null) 4.dp else 6.dp))
                        if (net.kind == "wifi") {
                            Box {
                                Text("󰖩", style = glyph)
                                // up but no internet: the stock bar's cross
                                if (!net.online) Text("✕", Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 2.dp), style = t(7f, p.urgent.c(), FontWeight.Bold))
                            }
                            Arrows(rate, p.fg.c(), Modifier.padding(start = 2.dp, end = 6.dp))
                        }
                        for ((i, sim) in net.sims.withIndex()) {
                            if (i > 0) Spacer(Modifier.width(if (mid != null) 4.dp else 6.dp))
                            // network type only where it matters: the SIM carrying data, off wifi
                            if (sim.data && net.kind != "wifi" && sim.type.isNotEmpty()) {
                                Text(sim.type, style = t(9f, w = FontWeight.Bold))
                                if (net.kind == "cell") Arrows(rate, p.fg.c(), Modifier.padding(start = 1.dp, end = 3.dp)) else Spacer(Modifier.width(3.dp))
                            }
                            SignalBars(sim.level, p.fg.c())
                        }
                    }
                }
                // beside a centred hole there is no room for the VoLTE / VoWiFi tags: the control center shows them
                if (mid == null) for (tag in net.ims.sorted()) Text(tag, Modifier.padding(start = 5.dp), style = t(8f, p.fg.c().copy(alpha = 0.75f), FontWeight.Bold))
                Box(Modifier.padding(horizontal = if (mid != null) 4.dp else 8.dp).size(1.dp, 10.dp).background(p.fg.c().copy(alpha = 0.2f)))
            }
            BatteryGlyph(bat.level, bat.charging, p)
            if (cfg.barPct) Text("${bat.level}", style = t(11f), modifier = Modifier.padding(start = 5.dp), maxLines = 1, softWrap = false)
        }
    }
}

/** The speed, number over unit, small as the stock bar has it. */
@Composable
fun Speed(r: dev.hex.strata.Rate, c: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    val (n, u) = r.label()
    val st = androidx.compose.ui.text.TextStyle(color = c, fontSize = 8.sp, lineHeight = 8.5.sp, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(n, style = st, maxLines = 1)
        Text(u, style = st.copy(fontSize = 6.5.sp, lineHeight = 7.sp, fontWeight = FontWeight.Normal), maxLines = 1)
    }
}

/** ▲ over ▼, each lit while data moves that way. */
@Composable
fun Arrows(r: dev.hex.strata.Rate, c: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier.size(5.dp, 10.dp)) {
        val w = size.width; val h = size.height
        fun tri(up: Boolean, lit: Boolean) {
            val path = androidx.compose.ui.graphics.Path().apply {
                if (up) { moveTo(w / 2, 0f); lineTo(w, h * 0.42f); lineTo(0f, h * 0.42f) }
                else { moveTo(0f, h * 0.58f); lineTo(w, h * 0.58f); lineTo(w / 2, h) }
                close()
            }
            drawPath(path, c.copy(alpha = if (lit) 1f else 0.28f))
        }
        tri(true, r.up >= 1024)
        tri(false, r.down >= 1024)
    }
}

/** Four rising bars, lit up to [level] (0..4). */
@Composable
fun SignalBars(level: Int, color: androidx.compose.ui.graphics.Color, h: androidx.compose.ui.unit.Dp = 10.dp) {
    Row(verticalAlignment = Alignment.Bottom) {
        for (i in 0 until 4) Box(
            Modifier.padding(start = if (i > 0) 1.5.dp else 0.dp).size(2.5.dp, h * (0.4f + 0.2f * i))
                .background(color.copy(alpha = if (i < level) 1f else 0.28f), RoundedCornerShape(1.dp)),
        )
    }
}

/** hyprland-style workspace switcher, above the dock. */
@Composable
private fun WorkspaceBar(pages: Int, currentOf: () -> Int, p: Pal, canAdd: Boolean, go: (Int) -> Unit, add: () -> Unit, es: EditState) {
    val look = LocalLook.current
    val current = currentOf()
    Row(
        Modifier.background(p.bg.c().copy(alpha = 0.38f), RoundedCornerShape(8.dp)).padding(start = 4.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0 until pages) {
            val on = i == current
            Box(
                Modifier.size(if (look.mono) 24.dp else 22.dp, 18.dp)
                    .onGloballyPositioned { es.pageRects[i] = it.boundsInRoot().inflate(8f) }
                    .graphicsLayer { val over = es.dragPkg != null && i > 0 && es.pageRects[i]?.contains(es.dragAt) == true; scaleX = if (over) 1.5f else 1f; scaleY = scaleX }
                    .noRippleClick { go(i) },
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
private fun Dock(
    cfg: Cfg, pins: List<App>, launch: (App, Rect?) -> Unit, menu: (App) -> Unit, es: EditState,
    onUnpin: (String) -> Unit, onAdd: () -> Unit, tools: @Composable RowScope.() -> Unit,
    openDrawer: () -> Unit,
) {
    val p = cfg.pal
    val look = LocalLook.current
    Panel(Modifier.onGloballyPositioned { es.iconRects["dock"] = it.boundsInRoot() }, alpha = 0.55f, padding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 8.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                pins.forEachIndexed { k, a ->
                    EditableIcon(es, 0, k, a, p, { onUnpin(a.pkg) }) {
                        IconCell(a, 48.dp, if (cfg.dockLabels) a.label.lowercase() else null, p, launch, labelSize = 9f, labelColor = p.muted, onMenu = menu, es = es, list = 0)
                    }
                }
                if (es.editing && pins.size < 5) AddSlot(48.dp, p, onAdd)
                if (pins.isEmpty() && !es.editing) Text(
                    if (look.mono) "long-press an app → pin to dock" else "Long-press an app to pin it here",
                    style = T.mono(look, 10f, p.muted.c()),
                )
            }
            if (es.editing) Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly, content = tools)
            // the whole strip is a big tap target for the drawer
            else Box(Modifier.fillMaxWidth().noRippleClick(openDrawer).padding(top = 10.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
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
private fun Workspace(
    i: Int, list: List<App>, p: Pal, launch: (App, Rect?) -> Unit, menu: (App) -> Unit, remove: (() -> Unit)?,
    es: EditState, onRemoveApp: (String) -> Unit, onAdd: () -> Unit,
) {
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
            // shown while editing, or on an empty page; a page with apps asks once more before it goes
            if (remove != null && (es.editing || list.isEmpty())) {
                var sure by remember(i, list.size) { mutableStateOf(list.isEmpty()) }
                val haptic = LocalHapticFeedback.current
                Text(
                    if (!sure) (if (look.mono) "[DELETE PAGE]" else "Delete page") else (if (list.isEmpty()) (if (look.mono) "[DELETE]" else "Delete") else (if (look.mono) "[TAP AGAIN · ${list.size} APPS LEAVE]" else "Tap again to delete")),
                    style = if (look.mono) T.mono(look, 11f, if (sure && list.isNotEmpty()) p.urgent.c() else p.muted.c()) else T.sans(13f, if (sure && list.isNotEmpty()) p.urgent.c() else p.primary.c(), FontWeight.SemiBold),
                    modifier = Modifier
                        .background(p.bg.c().copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .noRippleClick { haptic.performHapticFeedback(HapticFeedbackType.LongPress); if (sure) remove() else sure = true }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        if (list.isEmpty() && es.editing) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { AddSlot(64.dp, p, onAdd) }
        else if (list.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Panel(alpha = 0.5f, padding = PaddingValues(16.dp)) {
                    Text("empty workspace\nlong-press any app → send to ${kanjiNum[i]}", style = T.mono(look, 11f, p.muted.c()), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        } else Panel(alpha = 0.45f, padding = PaddingValues(6.dp)) {
            LazyVerticalGrid(GridCells.Fixed(4), userScrollEnabled = false) {
                items(list.size, key = { list[it].pkg }) { k ->
                    val a = list[k]
                    Box(contentAlignment = Alignment.Center) {
                        EditableIcon(es, i, k, a, p, { onRemoveApp(a.pkg) }) {
                            IconCell(a, 48.dp, a.label, p, launch, Modifier.padding(vertical = 8.dp), onMenu = menu, es = es, list = i)
                        }
                    }
                }
                if (es.editing && list.size < 16) item { Box(Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) { AddSlot(48.dp, p, onAdd) } }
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
    es: EditState? = null,
    list: Int = -1,
) {
    var bounds by remember { mutableStateOf<Rect?>(null) }
    val haptic = LocalHapticFeedback.current
    val lists = LocalLists.current
    Column(
        modifier
            .onGloballyPositioned {
                bounds = it.boundsInWindow()
                if (es != null && list >= 0) es.iconRects["$list:${a.pkg}"] = it.boundsInRoot()
            }
            .then(
                // editing: hold and carry it to another spot, page or the dock
                if (es?.editing == true && lists != null) Modifier.pointerInput(a.pkg) {
                    detectDragGestures(
                        onDragStart = { o -> es.dragPkg = a.pkg; es.dragAt = (es.iconRects["$list:${a.pkg}"]?.topLeft ?: androidx.compose.ui.geometry.Offset.Zero) + o; haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                        onDragEnd = { dropIcon(es, lists, haptic) },
                        onDragCancel = { es.dragPkg = null },
                    ) { ch, delta -> ch.consume(); es.dragAt += delta }
                } else Modifier,
            )
            .graphicsLayer { alpha = if (es?.dragPkg == a.pkg) 0.25f else 1f }
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(enabled = es?.editing != true, interactionSource = remember { MutableInteractionSource() }, indication = null, onLongClick = onMenu?.let { { it(a) } }, onClick = { launch(a, bounds) }),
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
private fun AppMenu(a: App, onWs: Int?, lists: Lists, p: Pal, close: () -> Unit, host: HomeHost, pickIcon: (String) -> Unit) {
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
            Modifier.navigationBarsPadding().imePadding().padding(14.dp).pointerInput(Unit) { detectTapGestures { } },
            alpha = 0.94f,
            padding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp),
        ) {
            Column {
                // the name is the rename field: tap it and type
                val scope = rememberCoroutineScope()
                var name by remember(a.pkg) { mutableStateOf(a.label) }
                val nameFocus = remember { androidx.compose.ui.focus.FocusRequester() }
                fun rename() {
                    val t = name.trim()
                    val c = Store.cfg.value
                    scope.launch { Store.set(c.withIconOverride(a.pkg, "label", if (t.isEmpty() || t == a.sysLabel) null else t)) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.noRippleClick {
                        pickIcon(a.pkg)
                    }) { AppIcon(a, 34.dp) }
                    Spacer(Modifier.width(12.dp))
                    androidx.compose.foundation.text.BasicTextField(
                        name, { name = it }, Modifier.weight(1f).focusRequester(nameFocus).onFocusChanged { if (!it.isFocused && name.trim() != a.label) rename() },
                        singleLine = true, textStyle = T.mono(look, 15f, p.fg.c(), FontWeight.Bold), cursorBrush = SolidColor(p.primary.c()),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { rename(); close() }),
                    )
                    // the pencil starts the rename: a 48dp button, not a bare glyph
                    Box(
                        Modifier.size(48.dp).semantics { contentDescription = "Rename"; role = androidx.compose.ui.semantics.Role.Button }
                            .noRippleClick { nameFocus.requestFocus() },
                        contentAlignment = Alignment.Center,
                    ) { Text("✎", style = T.mono(look, 15f, p.muted.c())) }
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
                item("絵", if (Store.cfg.value.iconImage(a.pkg) != null) "choose another icon" else "custom icon from a picture") {
                    pickIcon(a.pkg)
                }
                if (Store.cfg.value.iconOverrides[a.pkg] != null) item("戻", "back to the app's own icon and name") {
                    scope.launch { Store.set(Store.cfg.value.withIconOverride(a.pkg, "image", null).withIconOverride(a.pkg, "label", null)) }
                }
                item("情", "app info") {
                    ctx.startActivity(
                        android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + a.pkg))
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
                // the system asks to confirm; preinstalled apps can't be removed, so they get no row
                val removable = remember(a.pkg) {
                    runCatching { ctx.packageManager.getApplicationInfo(a.pkg, 0).flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0 }.getOrDefault(false)
                }
                if (removable) item("除", "uninstall") {
                    ctx.startActivity(
                        android.content.Intent(android.content.Intent.ACTION_DELETE, android.net.Uri.parse("package:" + a.pkg))
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
        }
    }
}

/** The lists, for icons deep in the tree that can be carried while editing. */
val LocalLists = androidx.compose.runtime.staticCompositionLocalOf<Lists?> { null }

/** In edit mode an icon jiggles and shows "−"; otherwise it is just itself. */
@Composable
private fun EditableIcon(es: EditState, list: Int, index: Int, a: App, p: Pal, onRemove: () -> Unit, content: @Composable () -> Unit) {
    if (!es.editing) { content(); return }
    // icons dropped onto another shrink it a little, to show where it will land
    val over = es.dragPkg != null && es.dragPkg != a.pkg && es.iconRects["$list:${a.pkg}"]?.contains(es.dragAt) == true
    Box(Modifier.graphicsLayer { scaleX = if (over) 0.82f else 1f; scaleY = scaleX }) { Jiggle(index, p, onRemove, content) }
}
