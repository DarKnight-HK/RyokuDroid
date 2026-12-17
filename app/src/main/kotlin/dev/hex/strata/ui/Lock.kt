package dev.hex.strata.ui
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.PhotoCamera

import android.hardware.camera2.CameraManager
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.hex.strata.Cfg
import dev.hex.strata.Frac
import dev.hex.strata.Pal
import dev.hex.strata.Screen
import dev.hex.strata.Store
import dev.hex.strata.Sys
import dev.hex.strata.clockHeight
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What the lock asks of whatever window it is drawn in. */
interface LockHost {
    /** Swipe finished: hand over to the keyguard (or just leave, when there is none). */
    fun unlock()
    /** Unlock, then [run] (open a notification, press an action that wants the phone unlocked). */
    fun unlockThen(run: () -> Unit) { unlock(); run() }
    /** A notification tapped on the lock: unlock, then open it. */
    fun unlockOpen(key: String) = unlockThen { dev.hex.strata.Notifs.open(key) }
    /** Let the keyboard in, for an inline reply. */
    fun focus(on: Boolean) {}
    /** Double tap: screen off. */
    fun sleep()
    /** Editor: Done or Cancel. */
    fun close()
    /** Editor: see it as it will look. */
    fun preview()
    /** Editor: the wallpaper picker. */
    fun walls()
}

/** Bump [LockSignal.reset] to put the lock back the way it was raised: shut, unswiped. */
object LockSignal {
    var reset by mutableIntStateOf(0)
    /** Screen came on with the lock up: the scene settles in from a slight zoom. */
    var woke by mutableIntStateOf(0)
}

/**
 * 錠 — the lock. Widgets are drawn in the order the user set; those without a
 * spot of their own flow above or below the clock. The clock can sit behind
 * the depth cutout. [editing]: opened from home's edit mode, everything in
 * front where it can be touched.
 */
@Composable
fun LockScreen(host: LockHost, editing: Boolean = false) {
    val cfg by Store.cfg.collectAsState()
    val p = cfg.pal
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val d = LocalDensity.current

    // swipe-up progress, 0 → 1, and the quick panel pulled from the top
    val drag = remember { Animatable(0f) }
    val pull = remember { Animatable(0f) }
    val es = remember { EditState().also { it.editing = editing } }
    val sheets = remember { SheetHost() }
    // the lock as it was when editing began, for Cancel
    val snapshot = remember { Store.cfg.value }
    var clockBox by remember { mutableStateOf<IntSize?>(null) }
    val taps = remember { TapCounter() }
    var tip by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (editing) tip = Store.tip("lockEditor") }

    // wake: the whole scene eases back from a touch of zoom, like a breath
    val breath = remember { Animatable(1f) }
    LaunchedEffect(LockSignal.woke) {
        if (editing || LockSignal.woke == 0) return@LaunchedEffect
        breath.snapTo(1.06f)
        breath.animateTo(1f, tween(900, easing = androidx.compose.animation.core.FastOutSlowInEasing))
    }

    LaunchedEffect(LockSignal.reset) {
        drag.snapTo(0f)
        pull.snapTo(0f)
    }

    fun spring(a: Animatable<Float, *>, to: Float, v: Float = 0f) = scope.launch {
        a.animateTo(to, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 520f), v)
    }

    val editCallbacks = remember(es) {
        EditCallbacks(
            blocked = { sheets.content != null },
            ids = { Store.cfg.value.lockWidgets.filter { it != "hint" } },
            fixed = emptySet(),
            scaleOf = { Store.cfg.value.wScale(it).toFloat() },
            stretchOf = { Store.cfg.value.wStretch(it) },
            place = { id, at -> scope.launch { Store.set(Store.cfg.value.withPlace(id, at)) } },
            scale = { id, v -> scope.launch { Store.set(Store.cfg.value.withStyle(id, "s", v.toDouble())) } },
            stretch = { id, v -> scope.launch { Store.set(Store.cfg.value.withStretch(id, v)) } },
            tap = { id ->
                if (id == "clock") sheets.show { ClockSheet(lock = true, scope) }
                else sheets.show {
                    WidgetSheet(
                        id, home = false, scope, sheets,
                        onRemove = { sheets.close(); removeLockWidget(scope, id) },
                        onUnplace = if (Store.cfg.value.placeOf(id) == null) null else ({ scope.launch { Store.set(Store.cfg.value.unplaced(id)) } }),
                    )
                }
            },
            remove = { id -> removeLockWidget(scope, id) },
            top = 0.05f,
            bottom = 0.72f,
        )
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wPx = constraints.maxWidth.toFloat()
        val hPx = constraints.maxHeight.toFloat()
        val screen = Screen(wPx / d.density.toDouble(), hPx / d.density.toDouble())
        val safeTop = safeTopInsets.asPaddingValues().calculateTopPadding()
        val safeTopPx = with(d) { safeTop.toPx() }.coerceAtLeast(with(d) { 24.dp.toPx() })
        val panelH = with(d) { 260.dp.toPx() }

        val w = cfg.lockWidgets
        fun at(id: String) = es.live[id] ?: cfg.placeOf(id)
        val clockAt = at("clock")!!
        val clockScale = cfg.clockSize()
        val clockH = if ("clock" !in w) 0f else clockBox?.height?.toFloat() ?: (clockHeight(cfg.lockClockStyle, clockScale, cfg.dateFmt) * d.density).toFloat()
        val clockW = clockBox?.let { it.width / wPx.toDouble() } ?: (0.75 * clockScale).coerceIn(0.3, 0.95)
        val clockTop = hPx * clockAt.y.toFloat()
        // editing draws everything in front, where it can be touched
        val clockBehind = !editing && cfg.lockDepth && "clock" in w &&
            (cfg.clockAlwaysBehind() || !cfg.clockBuried(clockAt.y, clockH / hPx.toDouble(), clockAt.x, clockW, screen, cfg.dateUnder(cfg.lockClockStyle), seeThrough = cfg.lockClockStyle == dev.hex.strata.ClockStyle.glass))
        val ci = w.indexOf("clock")
        val flowing = w.filter { it != "hint" && it != "clock" && at(it) == null }
        val before = if (ci < 0) emptyList() else w.take(ci).filter { it in flowing }
        val after = flowing.filter { it !in before }

        // how bright the wall is behind each one, so bare text can turn dark
        val (clockFace, clockDate) = cfg.clockLum(cfg.lockClockStyle, clockAt.y, clockH / hPx.toDouble(), clockAt.x, clockW, screen)
        fun lumOf(id: String): Double? {
            if (id == "clock") return clockFace
            at(id)?.let { return cfg.wallLumAt(it.y, 0.06, it.x, 0.45, screen) }
            val y = if (id in before) clockAt.y - 0.1 else clockAt.y + clockH / hPx
            return cfg.wallLumAt(y.coerceIn(0.0, 0.9), 0.1, screen = screen)
        }

        @Composable
        fun item(id: String) {
            Box(
                Modifier
                    .then(if (id == "clock") Modifier.onSizeChanged { if (it != clockBox) clockBox = it } else Modifier)
                    .editFrame(es, id, p),
            ) {
                WidgetFace(id, cfg, home = false, scale = es.liveScale[id], stretch = es.liveStretch[id], lum = lumOf(id), dateLum = if (id == "clock") clockDate else null)
            }
        }

        // "widgets deep" (never while editing): each free widget goes behind the
        // subject only where the subject leaves it readable; one it would bury stays in front
        val deep = cfg.widgetDepth && cfg.lockDepth && !editing
        fun buried(a: Frac) = cfg.clockBuried(a.y, 0.06, a.x, 0.3, screen)
        val free = w.filter { it != "clock" && it != "hint" && at(it) != null }
        val freeBack = free.filter { deep && !buried(at(it)!!) }
        val freeFront = free - freeBack.toSet()
        val colsBuried = deep && cfg.clockBuried((clockTop + clockH) / hPx.toDouble(), 0.12, screen = screen)

        @Composable
        fun columns() = FlowColumns(
            top = safeTopPx + with(d) { 4.dp.toPx() },
            clockTop = clockTop,
            clockBottom = clockTop + clockH,
            gap = with(d) { (if (editing) 24.dp else 14.dp).toPx() },
            side = with(d) { 20.dp.roundToPx() },
            before = before.size,
        ) {
            for (id in before) item(id)
            for (id in after) item(id)
        }

        val fade = { 1f - drag.value }

        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { scaleX = breath.value; scaleY = breath.value }
                .editGestures(es, editCallbacks, haptic)
                .pointerInput(editing, cfg.tapLock) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                        if (editing) {
                            if (!up.isConsumed) es.sel = null
                        } else if (cfg.tapLock && taps.tap(up.position)) host.sleep()
                    }
                }
                .pointerInput(editing) {
                    if (editing) return@pointerInput
                    val vt = VelocityTracker()
                    var pulling = false
                    detectVerticalDragGestures(
                        onDragStart = { o ->
                            vt.resetTracking()
                            // from the top edge: the quick panel, not the unlock
                            pulling = o.y < safeTopPx + 48 * density
                        },
                        onVerticalDrag = { ch, dy ->
                            vt.addPosition(ch.uptimeMillis, ch.position)
                            scope.launch {
                                if (pulling) {
                                    if (pull.value == 0f && dy > 0) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    pull.snapTo((pull.value + dy / panelH).coerceIn(0f, 1f))
                                } else drag.snapTo((drag.value - dy / (hPx * 0.5f)).coerceIn(0f, 1f))
                            }
                        },
                        onDragEnd = {
                            val v = vt.calculateVelocity().y
                            if (pulling) {
                                val open = v > 300 || (v >= -300 && pull.value > 0.4f)
                                spring(pull, if (open) 1f else 0f, v / panelH)
                            } else if (drag.value > 0.35f || v < -600) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                spring(drag, 1f, -v / (hPx * 0.5f))
                                host.unlock()
                            } else spring(drag, 0f, -v / (hPx * 0.5f))
                        },
                        // touch taken mid-swipe: the lock falls back shut, the panel goes to the nearer end
                        onDragCancel = { if (pulling) spring(pull, if (pull.value > 0.4f) 1f else 0f) else spring(drag, 0f) },
                    )
                },
        ) {
            DepthScene(
                cfg = cfg,
                depth = cfg.lockDepth,
                middle = if (clockBehind || deep) ({
                    Box(Modifier.fillMaxSize()) {
                        if (deep && !colsBuried) columns()
                        for (id in freeBack) PlacedAt(at(id)!!) { item(id) }
                        if (clockBehind) PlacedAt(clockAt, Modifier.graphicsLayer { alpha = fade() }) { item("clock") }
                    }
                }) else null,
            )

            // everything in front: fades and lifts as the finger goes up
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    alpha = fade()
                    translationY = -hPx * 0.12f * drag.value
                    // going up, the lock's pieces fall back into the glass as they fade
                    val k = 1f - 0.1f * drag.value
                    scaleX = k; scaleY = k
                },
            ) {
                if (!editing) LockStatus(cfg, screen, Modifier.align(Alignment.TopCenter).height(with(d) { safeTopPx.coerceIn(30 * density, 60 * density).toDp() }))
                if (!editing) LivePill(p, host, Modifier.align(Alignment.TopCenter), below = with(d) { safeTopPx.toDp() } + 6.dp) { spring(drag, 1f) }
                if (!deep || colsBuried) columns()
                for (id in freeFront) PlacedAt(at(id)!!) { item(id) }
                if (!clockBehind && "clock" in w) PlacedAt(clockAt) { item("clock") }
                if (!editing) Shelf(p, host, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 92.dp)) { spring(drag, 1f) }
                if (!editing) Corners(cfg, screen, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 18.dp)) { spring(drag, 1f) }
                if (!editing && "hint" in w) Hint(cfg, screen, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 22.dp))
            }

            if (!editing) ChargeBurst(p)
            if (editing) {
                Guides(es, p)
                EditorBar(
                    p, tip,
                    Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 10.dp),
                    walls = host::walls,
                    add = {
                        sheets.show {
                            Column {
                                WidgetGallery(home = false) { id -> sheets.close(); addLockWidget(scope, es, id, hPx) }
                                HintSwitch(scope)
                            }
                        }
                    },
                    preview = host::preview,
                    cancel = { scope.launch { Store.set(snapshot); host.close() } },
                    done = host::close,
                )
                SheetLayer(sheets)
            } else {
                // the quick panel over the lock: a dim backdrop that closes it on a tap.
                // Only open/closed is read in composition; the travel itself is read at draw time,
                // so a pull frame redraws, it doesn't recompose the screen
                val pulled by remember { derivedStateOf { pull.value > 0f } }
                if (pulled) Box(
                    Modifier
                        .fillMaxSize()
                        .drawBehind { drawRect(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.35f * pull.value)) }
                        .pointerInput(Unit) {
                            val vt = VelocityTracker()
                            detectVerticalDragGestures(
                                onDragStart = { vt.resetTracking() },
                                onVerticalDrag = { ch, dy -> vt.addPosition(ch.uptimeMillis, ch.position); scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { pull.snapTo((pull.value + dy / panelH).coerceIn(0f, 1f)) } },
                                onDragEnd = {
                                    val v = vt.calculateVelocity().y
                                    spring(pull, if (v > 300 || (v >= -300 && pull.value > 0.4f)) 1f else 0f, v / panelH)
                                },
                                onDragCancel = { spring(pull, if (pull.value > 0.4f) 1f else 0f) },
                            )
                        }
                        .noRippleClick { spring(pull, 0f) },
                )
                if (pulled) LockPanel(
                    p,
                    Modifier.align(Alignment.TopCenter).graphicsLayer { translationY = -size.height * (1 - pull.value) },
                    close = { spring(pull, 0f) },
                )
            }
        }
    }
}

/**
 * Widgets without a spot of their own: those ordered before the clock stack
 * upward from its top edge, the rest down from its bottom. The first [before]
 * children go above.
 */
@Composable
private fun FlowColumns(top: Float, clockTop: Float, clockBottom: Float, gap: Float, side: Int, before: Int, content: @Composable () -> Unit) {
    Layout(content, Modifier.fillMaxSize()) { ms, c ->
        val cc = Constraints(maxWidth = (c.maxWidth - 2 * side).coerceAtLeast(0))
        val pl = ms.map { it.measure(cc) }
        layout(c.maxWidth, c.maxHeight) {
            // upward from the clock: the last one sits nearest it
            var y = clockTop - 12 * density + 0f
            for (i in (before - 1) downTo 0) {
                val p = pl[i]
                y -= p.height
                if (y < top) break
                p.place((c.maxWidth - p.width) / 2, y.toInt())
                y -= gap
            }
            y = clockBottom + 4 * density
            for (i in before until pl.size) {
                y += gap
                val p = pl[i]
                p.place((c.maxWidth - p.width) / 2, y.toInt())
                y += p.height
            }
        }
    }
}

/** What the system status bar shows on any lock screen: carrier, signal, battery. */
@Composable
private fun LockStatus(cfg: Cfg, screen: Screen, modifier: Modifier) {
    val p = cfg.pal.inkFor(cfg.wallLumAt(0.0, 0.035, w = 1.0, screen = screen))
    val net by Sys.net.collectAsState()
    val bat by Sys.battery.collectAsState()
    val t = T.sans(12.5f, p.fg.c().copy(alpha = 0.9f), FontWeight.SemiBold).copy(shadow = Shadow(p.bg.c().copy(alpha = 0.7f), blurRadius = 8f))
    // the band the status bar would take (the hole's height): carrier and icons centred on the camera, beside it
    Row(modifier.fillMaxWidth().padding(start = 22.dp, end = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        val carriers = net.sims.map { it.carrier }.filter { it.isNotEmpty() }
        Text(if (net.sims.isEmpty()) (if (net.kind == "none") "No service" else "") else carriers.joinToString(" | "), style = t, maxLines = 1)
        Spacer(Modifier.weight(1f))
        if (cfg.barNet) {
            if (net.kind == "air") Text("󰀝", style = t.copy(fontFamily = Fonts.mono))
            else {
                if (net.kind == "wifi") Text("󰖩", Modifier.padding(end = 6.dp), style = t.copy(fontFamily = Fonts.mono))
                for ((i, sim) in net.sims.withIndex()) { if (i > 0) Spacer(Modifier.width(5.dp)); SignalBars(sim.level, t.color) }
            }
            Spacer(Modifier.width(10.dp))
        }
        Text("${if (bat.charging) "⚡ " else ""}${bat.level}%", style = t)
    }
}

@Composable
private fun Hint(cfg: Cfg, screen: Screen, modifier: Modifier) {
    val look = LocalLook.current
    // over a bright floor (fire, sand, snow) the hint turns dark
    val q = cfg.pal.inkFor(cfg.wallLumAt(0.9, 0.04, w = 0.4, screen = screen))
    val glow = Shadow(q.bg.c().copy(alpha = 0.6f), blurRadius = 10f)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("↑", style = T.mono(look, 16f, q.primary.c()).copy(shadow = glow))
        Spacer(Modifier.height(6.dp))
        Text(T.k(look, "SWIPE · 解錠", "SWIPE UP"), style = T.eyebrow(look, q.fg.c().copy(alpha = 0.85f)).copy(shadow = glow))
    }
}

/**
 * What's playing, then recent notifications, one card per app, newest first.
 * Tap to unlock and open; swipe a card sideways to clear it. Follows the
 * system's lock screen choices: none at all, contents hidden, and each app's
 * own "hide on lock screen" (secret) or redacted public version.
 */
@Composable
private fun Shelf(p: Pal, host: LockHost, modifier: Modifier, lift: () -> Unit) {
    val ctx = LocalContext.current
    val all by dev.hex.strata.Notifs.list.collectAsState()
    val media by dev.hex.strata.Notifs.media.collectAsState()
    val haptic = LocalHapticFeedback.current
    val cs = rememberCoroutineScope()
    val show = remember(all) { dev.hex.strata.Notifs.showOnLock(ctx) }
    val priv = remember(all) { dev.hex.strata.Notifs.showPrivate(ctx) }
    // cleared here, hidden at once while the listener catches up
    val gone = remember { mutableStateMapOf<String, Boolean>() }
    val groups = remember(all, show, gone.size) {
        if (!show) emptyList()
        else all.filter { !it.silent && !it.live && it.vis != android.app.Notification.VISIBILITY_SECRET && it.key !in gone }
            .groupBy { it.pkg }.values.toList()
    }
    // one app's stack opened up, and the reply being typed (notification key, action index)
    var expanded by remember { mutableStateOf<String?>(null) }
    var replying by remember { mutableStateOf<Pair<String, Int>?>(null) }
    fun endReply() { replying = null; host.focus(false) }
    LaunchedEffect(LockSignal.reset) { expanded = null; if (replying != null) endReply() }
    DisposableEffect(Unit) { onDispose { host.focus(false) } }
    val m = media
    if (groups.isEmpty() && m == null) return
    Column(modifier.imePadding().fillMaxWidth().padding(horizontal = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (m != null) Box(Modifier.padding(bottom = 6.dp)) { MediaCard(p, m) }
        for (g in groups.take(3)) key(g.first().pkg) {
            val n = g.first()
            // public ones always show; the rest only when the system allows sensitive content
            val open = priv || n.vis == android.app.Notification.VISIBILITY_PUBLIC
            val title = when { open && n.title.isNotEmpty() -> n.title; !open && n.pub != null -> n.pub.first; else -> n.app }
            val body = when {
                open -> n.text ?: n.app
                n.pub?.second != null -> n.pub.second!!
                g.size > 1 -> "${g.size} notifications"
                else -> "Contents hidden"
            }
            val clearable = g.any { it.clearable }
            val dx = remember { Animatable(0f) }
            var wPx by remember { mutableFloatStateOf(1f) }
            Row(
                Modifier
                    .padding(bottom = 6.dp)
                    .fillMaxWidth()
                    .onSizeChanged { wPx = it.width.toFloat().coerceAtLeast(1f) }
                    .graphicsLayer { translationX = dx.value; alpha = 1f - (kotlin.math.abs(dx.value) / wPx).coerceIn(0f, 1f) * 0.8f }
                    .then(if (!clearable) Modifier else Modifier.pointerInput(g) {
                        val vt = VelocityTracker()
                        detectHorizontalDragGestures(
                            onDragStart = { vt.resetTracking() },
                            onHorizontalDrag = { ch, d -> ch.consume(); vt.addPosition(ch.uptimeMillis, ch.position); cs.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { dx.snapTo(dx.value + d) } },
                            onDragEnd = {
                                val v = vt.calculateVelocity().x
                                val out = kotlin.math.abs(dx.value) > wPx * 0.4f || kotlin.math.abs(v) > 1200 && kotlin.math.sign(v) == kotlin.math.sign(dx.value)
                                cs.launch {
                                    if (out) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        dx.animateTo(kotlin.math.sign(dx.value) * wPx, spring(stiffness = 800f))
                                        for (x in g) if (x.clearable) { gone[x.key] = true; dev.hex.strata.Notifs.dismiss(x.key) }
                                    } else dx.animateTo(0f, spring(stiffness = 800f))
                                }
                            },
                            onDragCancel = { cs.launch { dx.animateTo(0f) } },
                        )
                    })
                    .background(p.bg.c().copy(alpha = 0.62f), RoundedCornerShape(20.dp))
                    .noRippleClick {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        // with contents showing, a tap opens the stack up; hidden, there is nothing to read here
                        if (open && expanded != n.pkg) { expanded = n.pkg; if (replying != null) endReply() }
                        else { lift(); host.unlockOpen(n.key) }
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
              if (open && expanded == n.pkg) Expanded(p, g, host, replying, startReply = { k, i -> host.focus(true); replying = k to i }, endReply = ::endReply, collapse = { expanded = null; if (replying != null) endReply() }, lift = lift)
              else Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(30.dp).background(p.primary.c().copy(alpha = 0.2f), CircleShape), contentAlignment = Alignment.Center) {
                    n.icon?.let {
                        androidx.compose.foundation.Image(
                            it.asImageBitmap(), null, Modifier.size(16.dp),
                            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(p.primary.c()),
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, style = T.sans(14f, p.fg.c(), FontWeight.SemiBold))
                        Text(" · ${ago(n.time)}", maxLines = 1, style = T.sans(12f, p.fg.c().copy(alpha = 0.55f)))
                    }
                    Text(body, maxLines = 1, overflow = TextOverflow.Ellipsis, style = T.sans(13f, p.fg.c().copy(alpha = 0.75f)))
                }
                if (g.size > 1) Text(
                    "${g.size}",
                    Modifier.padding(start = 8.dp).background(p.fg.c().copy(alpha = 0.1f), CircleShape).padding(horizontal = 8.dp, vertical = 2.dp),
                    style = T.sans(12f, p.fg.c(), FontWeight.SemiBold),
                )
              }
            }
        }
        if (groups.size > 3) Text("+${groups.size - 3} more apps", style = T.sans(12.5f, p.muted.c(), FontWeight.SemiBold))
    }
}

/**
 * One app's stack opened on the lock: each notification with its full text and
 * its buttons. A row's text opens it (after unlocking); a reply button types
 * the answer right here; a button the app guards unlocks first.
 */
@Composable
private fun Expanded(
    p: Pal, g: List<dev.hex.strata.Notif>, host: LockHost, replying: Pair<String, Int>?,
    startReply: (String, Int) -> Unit, endReply: () -> Unit, collapse: () -> Unit, lift: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val first = g.first()
    Column {
        Row(Modifier.fillMaxWidth().noRippleClick(collapse).padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            first.icon?.let {
                androidx.compose.foundation.Image(it.asImageBitmap(), null, Modifier.size(14.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(p.primary.c()))
                Spacer(Modifier.width(8.dp))
            }
            Text(first.app, Modifier.weight(1f), maxLines = 1, style = T.sans(12.5f, p.primary.c(), FontWeight.SemiBold))
            Text("⌃", style = T.sans(14f, p.fg.c().copy(alpha = 0.6f)))
        }
        for ((idx, n) in g.take(4).withIndex()) key(n.key) {
            if (idx > 0) Box(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(1.dp).background(p.fg.c().copy(alpha = 0.08f)))
            Column(Modifier.fillMaxWidth().noRippleClick { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); lift(); host.unlockOpen(n.key) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(n.title.ifEmpty { n.app }, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, style = T.sans(14f, p.fg.c(), FontWeight.SemiBold))
                    Text(" · ${ago(n.time)}", maxLines = 1, style = T.sans(12f, p.fg.c().copy(alpha = 0.55f)))
                }
                if (n.msgs.size > 1) for ((who, t) in n.msgs.takeLast(3)) Text(
                    if (who.isNotEmpty()) "$who: $t" else t, maxLines = 2, overflow = TextOverflow.Ellipsis, style = T.sans(13f, p.fg.c().copy(alpha = 0.8f)),
                )
                else n.text?.let { Text(it, maxLines = 4, overflow = TextOverflow.Ellipsis, style = T.sans(13f, p.fg.c().copy(alpha = 0.8f))) }
                n.progress?.let { (v, max, ind) ->
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { if (ind || max <= 0) 0f else v / max.toFloat() },
                        Modifier.padding(top = 6.dp).fillMaxWidth(), color = p.primary.c(), trackColor = p.muted.c().copy(alpha = 0.25f),
                    )
                }
            }
            val r = replying?.takeIf { it.first == n.key }?.second
            if (r != null && r < n.actions.size) Box(Modifier.padding(top = 8.dp)) {
                ReplyField(p, n.actions[r].title, send = { t -> dev.hex.strata.Notifs.action(n.key, r, t); endReply() }, cancel = endReply)
            } else if (n.actions.isNotEmpty()) Row(Modifier.padding(top = 8.dp).horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((i, a) in n.actions.withIndex()) Chip(p, a.title) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    when {
                        a.auth -> { lift(); host.unlockThen { dev.hex.strata.Notifs.action(n.key, i, null) } }
                        a.reply -> startReply(n.key, i)
                        else -> dev.hex.strata.Notifs.action(n.key, i, null)
                    }
                }
            }
        }
        if (g.size > 4) Text("+${g.size - 4} more · unlock to see all", Modifier.padding(top = 8.dp), style = T.sans(12f, p.muted.c(), FontWeight.SemiBold))
    }
}

/**
 * Live pill (after ColorOS's Fluid Cloud): what is happening now, out of the
 * card list and into one capsule under the status bar: a running timer or
 * stopwatch, navigation, a call, a transfer. Collapsed it shows up to three
 * app icons and the first one's live line; a tap opens a card per item with
 * its text, a ticking time, progress and buttons. Follows the lock's privacy:
 * nothing when notifications are off on the lock, the app's public text when
 * contents are hidden, and never a secret one.
 */
@Composable
private fun LivePill(p: Pal, host: LockHost, modifier: Modifier, below: androidx.compose.ui.unit.Dp, lift: () -> Unit) {
    val ctx = LocalContext.current
    val all by dev.hex.strata.Notifs.list.collectAsState()
    val haptic = LocalHapticFeedback.current
    val show = remember(all) { dev.hex.strata.Notifs.showOnLock(ctx) }
    val priv = remember(all) { dev.hex.strata.Notifs.showPrivate(ctx) }
    val live = remember(all, show) {
        if (!show) emptyList() else all.filter { it.live && it.vis != android.app.Notification.VISIBILITY_SECRET }.sortedBy { liveRank(it) }.take(4)
    }
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(LockSignal.reset) { open = false }
    if (live.isEmpty()) { open = false; return }
    fun visible(n: dev.hex.strata.Notif) = priv || n.vis == android.app.Notification.VISIBILITY_PUBLIC
    fun line(n: dev.hex.strata.Notif) = when {
        visible(n) -> n.title.ifEmpty { n.text ?: n.app }
        n.pub != null -> n.pub.first
        else -> n.app
    }
    val ink = Color.White
    // a camera hole centred at the top: the collapsed pill wraps round it, as the island does,
    // icons on one side and the live line on the other; no hole (or off to a side), it sits below the bar
    val view = androidx.compose.ui.platform.LocalView.current
    val d = LocalDensity.current
    val hole = remember(view) {
        val w = view.rootView.width.takeIf { it > 0 } ?: view.resources.displayMetrics.widthPixels
        topCutout(view)?.takeIf { kotlin.math.abs(it.centerX() - w / 2) < w * 0.12f }
    }
    val around = hole != null && !open
    val pad = with(d) { 4.dp.toPx() }
    val top = if (around) with(d) { (hole!!.top - pad).coerceAtLeast(0f).toDp() } else below
    val rowH = if (around) with(d) { (hole!!.height() + 2 * pad).toDp() - 10.dp }.coerceAtLeast(26.dp) else 28.dp
    val gap = if (around) with(d) { hole!!.width().toDp() } + 14.dp else 0.dp
    // where the gap sits inside the pill (px from its left edge), written as the pill measures
    val gapAt = remember { IntArray(1) }
    val holeX = hole?.centerX() ?: 0
    Layout({ PillBody(open, live, around, rowH, gap, gapAt, p, host, lift, haptic, ::line, ::visible) { open = !open } }, modifier.fillMaxWidth().padding(top = top)) { ms, c ->
        val pl = ms[0].measure(c.copy(minWidth = 0))
        val x = if (around) (holeX - gapAt[0]).coerceIn(0, (c.maxWidth - pl.width).coerceAtLeast(0)) else (c.maxWidth - pl.width) / 2
        layout(c.maxWidth, pl.height) { pl.place(x, 0) }
    }
}

@Composable
private fun PillBody(
    open: Boolean, live: List<dev.hex.strata.Notif>, around: Boolean, rowH: androidx.compose.ui.unit.Dp, gap: androidx.compose.ui.unit.Dp, gapAt: IntArray,
    p: Pal, host: LockHost, lift: () -> Unit, haptic: androidx.compose.ui.hapticfeedback.HapticFeedback,
    line: (dev.hex.strata.Notif) -> String, visible: (dev.hex.strata.Notif) -> Boolean, toggle: () -> Unit,
) {
    val ink = Color.White
    Column(
        Modifier
            .animateContentSize(spring(dampingRatio = 0.8f, stiffness = 600f))
            .widthIn(max = if (open) 420.dp else 260.dp)
            .then(if (open) Modifier.fillMaxWidth().padding(horizontal = 14.dp) else Modifier)
            .background(Color.Black.copy(alpha = if (open) 0.88f else 0.8f), RoundedCornerShape(if (open) 24.dp else 19.dp))
            .noRippleClick { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); toggle() }
            .padding(horizontal = if (open) 14.dp else 6.dp, vertical = if (open) 12.dp else 5.dp),
    ) {
        if (!open) {
            val lead = live.first()
            // round the hole: each side as wide as it needs, the gap's place reported so the pill can be
            // shifted onto the hole; the stacked icons already say how many, so no +n there
            Split(gap, gapAt, 6.dp, Modifier.height(rowH)) {
                Box { for ((i, n) in live.take(3).withIndex().reversed()) LiveIcon(n, Modifier.padding(start = (i * 14).dp)) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (lead.chrono != null) LiveTime(lead.chrono, lead.countDown, T.sans(13.5f, ink, FontWeight.Bold))
                    else lead.progress?.takeIf { !it.third && it.second > 0 }?.let { (v, mx, _) ->
                        Text("${v * 100 / mx}%", style = T.sans(13.5f, ink, FontWeight.Bold))
                    } ?: Text(line(lead), Modifier.widthIn(max = if (around) 64.dp else 120.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = T.sans(13f, ink, FontWeight.SemiBold))
                    if (live.size > 1 && !around) Text("+${live.size - 1}", Modifier.padding(start = 6.dp), style = T.sans(11.5f, ink.copy(alpha = 0.6f), FontWeight.SemiBold))
                }
            }
        } else for ((i, n) in live.withIndex()) key(n.key) {
            if (i > 0) Box(Modifier.padding(vertical = 10.dp).fillMaxWidth().height(1.dp).background(ink.copy(alpha = 0.1f)))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().noRippleClick { lift(); host.unlockOpen(n.key) }) {
                LiveIcon(n, Modifier, big = true)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(line(n), maxLines = 1, overflow = TextOverflow.Ellipsis, style = T.sans(14.5f, ink, FontWeight.SemiBold))
                    val sub = if (visible(n)) n.text else n.pub?.second
                    if (!sub.isNullOrBlank()) Text(sub, maxLines = 2, overflow = TextOverflow.Ellipsis, style = T.sans(12.5f, ink.copy(alpha = 0.7f)))
                }
                if (n.chrono != null) LiveTime(n.chrono, n.countDown, T.digits(20f, p.primary.c(), FontWeight.Bold), Modifier.padding(start = 10.dp))
            }
            n.progress?.let { (v, mx, ind) ->
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { if (ind || mx <= 0) 0f else v / mx.toFloat() },
                    Modifier.padding(top = 8.dp).fillMaxWidth(), color = p.primary.c(), trackColor = ink.copy(alpha = 0.15f),
                )
            }
            // buttons that need no typing: pause, stop, lap, end call. One the app guards unlocks first
            val acts = if (visible(n)) n.actions.withIndex().filter { !it.value.reply }.take(3) else emptyList()
            if (acts.isNotEmpty()) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((ai, a) in acts) Chip(p, a.title) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (a.auth) { lift(); host.unlockThen { dev.hex.strata.Notifs.action(n.key, ai, null) } }
                    else dev.hex.strata.Notifs.action(n.key, ai, null)
                }
            }
        }
    }
}

/**
 * Two children with [gap] between, each its own width; where the gap's middle
 * falls (px from the left edge, counting the pill's [inset]) goes into [gapAt].
 */
@Composable
private fun Split(gap: androidx.compose.ui.unit.Dp, gapAt: IntArray, inset: androidx.compose.ui.unit.Dp, modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { ms, c ->
        val g = gap.roundToPx()
        val loose = c.copy(minWidth = 0)
        val a = ms[0].measure(loose); val b = ms[1].measure(loose)
        val sp = 4.dp.roundToPx()
        val h = maxOf(a.height, b.height, c.minHeight)
        gapAt[0] = inset.roundToPx() + sp + a.width + g / 2
        layout(sp + a.width + g + b.width + sp, h) {
            a.place(sp, (h - a.height) / 2)
            b.place(sp + a.width + g, (h - b.height) / 2)
        }
    }
}

/** Calls first, then navigation, then timers, then the rest. */
private fun liveRank(n: dev.hex.strata.Notif) = when {
    n.category == android.app.Notification.CATEGORY_CALL -> 0
    n.category == android.app.Notification.CATEGORY_NAVIGATION -> 1
    n.chrono != null -> 2
    else -> 3
}

/** The app's mark in a dark disc: navigation shows its turn arrow (the large icon) instead. */
@Composable
private fun LiveIcon(n: dev.hex.strata.Notif, modifier: Modifier, big: Boolean = false) {
    val sz = if (big) 34.dp else 26.dp
    val nav = n.category == android.app.Notification.CATEGORY_NAVIGATION && n.large != null
    val tint = if (n.color != 0) Color(n.color or 0xFF000000.toInt()) else Color.White
    Box(
        modifier.size(sz).background(Color(0xFF1E1E1E), CircleShape).border(1.5.dp, Color.Black, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = if (nav) n.large else n.icon
        // an app that sent no icon shows its initial
        if (bmp == null) Text(n.app.take(1).uppercase(), style = T.sans(if (big) 15f else 12f, lerp(tint, Color.White, 0.35f), FontWeight.Bold))
        bmp?.let {
            androidx.compose.foundation.Image(
                it.asImageBitmap(), null, Modifier.size(sz * if (nav) 0.8f else 0.55f),
                colorFilter = if (nav) null else androidx.compose.ui.graphics.ColorFilter.tint(lerp(tint, Color.White, 0.35f)),
            )
        }
    }
}

/**
 * A chronometer, ticking once a second while the screen is lit: time since
 * [base], or left until it when [down]. Only this text recomposes.
 */
@Composable
private fun LiveTime(base: Long, down: Boolean, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier) {
    val lit by Sys.live.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lit) {
        while (lit) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(1000 - now % 1000 + 2)
        }
    }
    val ms = if (down) (base - now).coerceAtLeast(0) else (now - base).coerceAtLeast(0)
    val t = ms / 1000
    val txt = if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60)
    Text(txt, modifier, style = style.copy(fontFeatureSettings = "tnum"))
}

/**
 * Plugged in with the lock up: a ring sweeps round from the bottom to the
 * battery's level while the number counts up inside it, then it all fades.
 */
@Composable
private fun ChargeBurst(p: Pal) {
    val bat by Sys.battery.collectAsState()
    var was by remember { mutableStateOf<Boolean?>(null) }
    val run = remember { Animatable(0f) }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(bat.charging) {
        val before = was
        was = bat.charging
        if (before == false && bat.charging) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            run.snapTo(0f)
            run.animateTo(1f, tween(2600, easing = androidx.compose.animation.core.LinearEasing))
            run.snapTo(0f)
        }
    }
    if (run.value == 0f) return
    val t = run.value
    // 0..0.45 fill, hold, 0.8..1 fade
    val fill = androidx.compose.animation.core.FastOutSlowInEasing.transform((t / 0.45f).coerceIn(0f, 1f))
    val alpha = when { t < 0.08f -> t / 0.08f; t > 0.8f -> (1 - t) / 0.2f; else -> 1f }
    val level = bat.level / 100f
    val accent = p.primary.c()
    val look = LocalLook.current
    Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }.drawBehind { drawRect(Color.Black.copy(alpha = 0.45f)) }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(220.dp).graphicsLayer { val k = 0.9f + 0.1f * fill; scaleX = k; scaleY = k }) {
            val sw = 10.dp.toPx()
            val inset = androidx.compose.ui.geometry.Size(size.width - sw, size.height - sw)
            val tl = Offset(sw / 2, sw / 2)
            drawArc(accent.copy(alpha = 0.18f), 0f, 360f, false, tl, inset, style = Stroke(sw))
            val sweep = 360f * level * fill
            drawArc(
                Brush.sweepGradient(listOf(accent.copy(alpha = 0.4f), accent, accent.copy(alpha = 0.4f))),
                90f, sweep, false, tl, inset, style = Stroke(sw, cap = StrokeCap.Round),
            )
            // bubbles rising inside the ring
            for (i in 0 until 7) {
                val ph = (t * 2.2f + i * 0.143f) % 1f
                val x = size.width * (0.3f + 0.4f * ((i * 37) % 10) / 10f)
                drawCircle(accent.copy(alpha = 0.5f * (1 - ph)), (3 + i % 3).dp.toPx(), Offset(x, size.height * (0.8f - 0.55f * ph)))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${(bat.level * fill).toInt()}%", style = T.digits(46f, p.fg.c(), FontWeight.Bold))
            Text(T.k(look, "充電 · CHARGING", "CHARGING"), style = T.eyebrow(look, p.fg.c().copy(alpha = 0.7f)))
        }
    }
}

/** The torch's camera id and its live state, kept in step with the system. */
@Composable
private fun rememberTorch(): Triple<String?, Boolean, (Boolean) -> Unit> {
    val ctx = LocalContext.current
    val cam = remember { ctx.getSystemService(CameraManager::class.java) }
    val id = remember { runCatching { cam.cameraIdList.firstOrNull { cam.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } }.getOrNull() }
    var on by remember { mutableStateOf(false) }
    DisposableEffect(cam) {
        val cb = object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(t: String, v: Boolean) { if (t == id) on = v }
        }
        cam.registerTorchCallback(cb, null)
        onDispose { cam.unregisterTorchCallback(cb) }
    }
    return Triple(id, on) { v -> if (id != null) runCatching { cam.setTorchMode(id, v) } }
}

/**
 * Torch bottom left, camera bottom right. Each fires on a long press only, so a
 * pocket can't set them off: the button swells under the finger, then answers
 * with a buzz. The camera opens in its secure mode, over the lock.
 */
@Composable
private fun Corners(cfg: Cfg, screen: Screen, modifier: Modifier, lift: () -> Unit) {
    val ctx = LocalContext.current
    val q = cfg.pal.inkFor(cfg.wallLumAt(0.9, 0.06, w = 1.0, screen = screen))
    val (torchId, torch, setTorch) = rememberTorch()
    Row(modifier.fillMaxWidth().padding(horizontal = 30.dp), verticalAlignment = Alignment.CenterVertically) {
        if (torchId != null) CornerButton(q, if (torch) androidx.compose.material.icons.Icons.Rounded.FlashlightOn else androidx.compose.material.icons.Icons.Rounded.FlashlightOff, torch) { setTorch(!torch) } else Spacer(Modifier.size(52.dp))
        Spacer(Modifier.weight(1f))
        CornerButton(q, androidx.compose.material.icons.Icons.Rounded.PhotoCamera, false) {
            val secure = android.content.Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            val ok = runCatching { ctx.startActivity(secure) }.isSuccess
            if (!ok) { lift(); runCatching { ctx.startActivity(android.content.Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } }
        }
    }
}

@Composable
private fun CornerButton(p: Pal, glyph: androidx.compose.ui.graphics.vector.ImageVector, on: Boolean, fire: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val grow = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    // the gesture outlives recompositions: read the latest action, not the first one's torch state
    val act by rememberUpdatedState(fire)
    Box(
        Modifier
            .size(52.dp)
            .graphicsLayer { scaleX = grow.value; scaleY = grow.value }
            .background(if (on) p.fg.c().copy(alpha = 0.92f) else p.bg.c().copy(alpha = 0.45f), CircleShape)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    val swell = scope.launch { grow.animateTo(1.22f, tween(380)) }
                    val up = withTimeoutOrNull(400L) { waitForUpOrCancellation() }
                    if (up == null) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        act()
                        waitForUpOrCancellation()
                    }
                    swell.cancel()
                    scope.launch { grow.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 500f)) }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Icon(glyph, null, Modifier.size(24.dp), tint = if (on) p.bg.c() else p.fg.c())
    }
}

// ------------------------------------------------------------ quick panel

/**
 * Pulled down on the lock. Deliberately small: a phone in someone else's hand
 * may light the torch or dim the screen, nothing more. No network toggles
 * (they would take a stolen phone off Find My Device), nothing that opens an app.
 */
@Composable
private fun LockPanel(p: Pal, modifier: Modifier, close: () -> Unit) {
    val ctx = LocalContext.current
    val look = LocalLook.current
    val haptic = LocalHapticFeedback.current
    val (torchId, torch, setTorch) = rememberTorch()
    val canWrite = remember { Settings.System.canWrite(ctx) }
    var rotate by remember { mutableStateOf(Settings.System.getInt(ctx.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1) }
    var bright by remember { mutableFloatStateOf(Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f) }
    var auto by remember { mutableStateOf(Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) == 1) }
    val dnd by dev.hex.strata.Notifs.dnd.collectAsState()
    val dndOk = remember { dev.hex.strata.Notifs.access(ctx) }
    // night light can only be switched directly with the adb-granted permission; the fallback opens a screen
    val nightOk = remember { ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == android.content.pm.PackageManager.PERMISSION_GRANTED }
    var night by remember { mutableStateOf(Settings.Secure.getInt(ctx.contentResolver, "night_display_activated", 0) == 1) }

    @Composable
    fun RowScope.tile(glyph: String, label: String, on: Boolean, tap: () -> Unit) = Column(
        Modifier
            .weight(1f)
            .height(64.dp)
            .padding(horizontal = 3.dp)
            .background(if (on) p.primary.c().copy(alpha = 0.85f) else p.bg.c().copy(alpha = 0.55f), RoundedCornerShape(T.radius(look)))
            .border(1.dp, if (on) p.primary.c() else p.muted.c().copy(alpha = 0.25f), RoundedCornerShape(T.radius(look)))
            .noRippleClick { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); tap() },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(glyph, style = T.mono(look, 18f, if (on) p.bg.c() else p.fg.c()).copy(fontFamily = Fonts.mono))
        Spacer(Modifier.height(4.dp))
        Text(T.label(look, label), maxLines = 1, style = T.caption(look, if (on) p.bg.c() else p.muted.c(), 0.8f))
    }

    Column(
        modifier
            .fillMaxWidth()
            .background(p.bg.c().copy(alpha = 0.94f))
            // pushed back up, it closes; nothing underneath gets the drag
            .pointerInput(Unit) {
                var pulled = 0f
                detectVerticalDragGestures(onDragStart = { pulled = 0f }) { ch, dy ->
                    ch.consume(); pulled += dy
                    if (pulled < -40.dp.toPx()) { pulled = 0f; close() }
                }
            }
            .safeTopPadding()
            .padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 10.dp),
    ) {
        Row {
            if (torchId != null) tile("󰛨", "torch", torch) { setTorch(!torch) }
            tile("󰑵", "rotate", rotate) {
                if (canWrite) {
                    rotate = !rotate
                    Settings.System.putInt(ctx.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (rotate) 1 else 0)
                }
            }
            if (dndOk) tile("󰂛", "silence", dnd) { dev.hex.strata.Notifs.setDnd(!dnd) }
            if (nightOk) tile("󰖔", "night", night) { if (dev.hex.strata.ui.Sw.night(ctx, !night)) night = !night }
        }
        // only when brightness may already be written: asking opens a settings screen, no place on the lock
        if (canWrite) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().background(p.bg.c().copy(alpha = 0.55f), RoundedCornerShape(T.radius(look))).padding(horizontal = 14.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("󰃟", style = T.mono(look, 16f, p.primary.c()).copy(fontFamily = Fonts.mono))
                Slider(
                    bright, {
                        bright = it
                        Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, (it * 255).toInt().coerceIn(1, 255))
                    },
                    Modifier.weight(1f).padding(horizontal = 6.dp),
                    colors = SliderDefaults.colors(thumbColor = p.primary.c(), activeTrackColor = p.primary.c(), inactiveTrackColor = p.muted.c().copy(alpha = 0.3f)),
                )
                Box(
                    Modifier.size(30.dp).background(if (auto) p.primary.c() else p.muted.c().copy(alpha = 0.18f), CircleShape).noRippleClick {
                        auto = !auto
                        Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, if (auto) 1 else 0)
                    },
                    contentAlignment = Alignment.Center,
                ) { Text("A", style = T.mono(look, 12f, if (auto) p.bg.c() else p.fg.c(), FontWeight.Bold)) }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("Unlock for more", Modifier.fillMaxWidth(), textAlign = TextAlign.Center, style = T.caption(look, p.muted.c(), 0.8f))
        Box(Modifier.fillMaxWidth().noRippleClick(close).padding(top = 10.dp, bottom = 2.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(44.dp, 3.dp).background(p.muted.c().copy(alpha = 0.6f)))
        }
    }
}

// ------------------------------------------------------------ editing

private fun removeLockWidget(scope: CoroutineScope, id: String) = scope.launch {
    val c = Store.cfg.value
    Store.set(c.copy(lockWidgets = c.lockWidgets - id).unplaced(id))
}

/** Dropped just under the lowest thing on screen, centred. */
private fun addLockWidget(scope: CoroutineScope, es: EditState, id: String, hPx: Float) = scope.launch {
    val c = Store.cfg.value
    var y = 0.3
    for (o in c.lockWidgets) es.rects[o]?.let { r -> if (r.bottom / hPx + 0.025 > y) y = r.bottom / hPx + 0.025 }
    if (y > 0.62) y = 0.42
    Store.set(c.copy(lockWidgets = c.lockWidgets + id).withPlace(id, Frac(0.5, y)))
    es.sel = id
}

@Composable
private fun HintSwitch(scope: CoroutineScope) {
    val c by Store.cfg.collectAsState()
    val on = "hint" in c.lockWidgets
    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("\"Swipe up\" hint at the bottom", Modifier.weight(1f), style = T.sans(14f, c.pal.fg.c()))
        Switch(on, { v ->
            scope.launch { Store.set(Store.cfg.value.copy(lockWidgets = if (v) Store.cfg.value.lockWidgets + "hint" else Store.cfg.value.lockWidgets - "hint")) }
        }, colors = SwitchDefaults.colors(checkedThumbColor = c.pal.bg.c(), checkedTrackColor = c.pal.primary.c()))
    }
}

/** Everything the editor adds sits low, clear of the clock and the widgets. */
@Composable
private fun EditorBar(p: Pal, tip: Boolean, modifier: Modifier, walls: () -> Unit, add: () -> Unit, preview: () -> Unit, cancel: () -> Unit, done: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    fun tap(f: () -> Unit) = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); f() }
    val glow = Shadow(p.bg.c().copy(alpha = 0.8f), blurRadius = 8f)

    @Composable
    fun round(icon: ImageVector, label: String, strong: Boolean = false, on: () -> Unit) = Column(Modifier.noRippleClick(tap(on)), horizontalAlignment = Alignment.CenterHorizontally) {
        val s = if (strong) 60.dp else 50.dp
        Box(Modifier.size(s).background(if (strong) p.primary.c() else p.bg.c().copy(alpha = 0.72f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(if (strong) 30.dp else 22.dp), tint = if (strong) p.bg.c() else p.fg.c())
        }
        Spacer(Modifier.height(6.dp))
        Text(label, style = T.sans(12f, p.fg.c(), FontWeight.SemiBold).copy(shadow = glow))
    }

    @Composable
    fun RowScope.pill(label: String, strong: Boolean = false, on: () -> Unit) = Box(
        Modifier.weight(1f).background(if (strong) p.primary.c() else p.bg.c().copy(alpha = 0.72f), CircleShape).noRippleClick(tap(on)).padding(vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = T.sans(15f, if (strong) p.bg.c() else p.fg.c(), FontWeight.SemiBold)) }

    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (tip) {
            Text(
                "Tap to style · drag to move · pinch to resize",
                Modifier.background(p.bg.c().copy(alpha = 0.55f), CircleShape).padding(horizontal = 12.dp, vertical = 5.dp),
                style = T.sans(12f, p.fg.c().copy(alpha = 0.85f)),
            )
            Spacer(Modifier.height(14.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Bottom) {
            round(Icons.Outlined.Wallpaper, "Wallpaper", on = walls)
            round(Icons.Filled.Add, "Add widget", strong = true, on = add)
            round(Icons.Outlined.Visibility, "Preview", on = preview)
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            pill("Cancel", on = cancel)
            pill("Done", strong = true, on = done)
        }
    }
}
