package dev.hex.strata.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.hex.strata.Frac
import dev.hex.strata.Pal
import androidx.compose.ui.layout.findRootCoordinates
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * 置 — free placement for the clock and widgets. Every placed thing reports
 * its box; one gesture handler on the screen's root reads those boxes and
 * claims only the touches that land on one (or its × / handles), so pages
 * still swipe and empty taps still reach the scene.
 */
class EditState {
    var editing by mutableStateOf(false)
    var sel by mutableStateOf<String?>(null)
    /** The root's size, for keeping frames and their handles on screen. */
    var screen = Size.Zero

    /** Each placed thing's box, in root px. */
    val rects = mutableStateMapOf<String, Rect>()

    // live values while a finger is down; saved on release
    val live = mutableStateMapOf<String, Frac>()
    val liveScale = mutableStateMapOf<String, Float>()
    val liveStretch = mutableStateMapOf<String, Frac>()
    var guideX by mutableStateOf<Float?>(null)
    var guideY by mutableStateOf<Float?>(null)

    // ---- icons ----
    /** Icon cells: "list:pkg" → box (list 0 = dock, n = workspace n). */
    val iconRects = mutableMapOf<String, Rect>()
    /** Page numbers in the workspace bar: page → box. */
    val pageRects = mutableMapOf<Int, Rect>()
    var dragPkg by mutableStateOf<String?>(null)
    var dragAt by mutableStateOf(Offset.Zero)
}

private const val OUT = 8f // frame sits this far outside the box, dp
private const val BADGE = 11f // × and knob radius, dp

private enum class Part { Body, Remove, Knob, Left, Right, Bottom }

/** Wraps one placed thing: reports its box, and while editing paints its frame, × and knob. */
fun Modifier.editFrame(st: EditState, id: String, p: Pal, removable: Boolean = true) =
    onGloballyPositioned {
        // tilt moves widgets at sensor rate; a box only counts as moved past a pixel,
        // so the map (and whatever reads it) stays quiet while the phone just wobbles
        val r = it.boundsInRoot()
        val o = st.rects[id]
        it.findRootCoordinates().size.let { z -> st.screen = Size(z.width.toFloat(), z.height.toFloat()) }
        if (o == null || kotlin.math.abs(o.left - r.left) > 1f || kotlin.math.abs(o.top - r.top) > 1f ||
            kotlin.math.abs(o.width - r.width) > 1f || kotlin.math.abs(o.height - r.height) > 1f) st.rects[id] = r
    }
        .drawWithContent {
            drawContent()
            if (!st.editing) return@drawWithContent
            val on = st.sel == id
            val o = OUT * density
            val b = BADGE * density
            // the frame, kept on screen: a widget at the edge must not push its handles off it
            val at = st.rects[id]?.topLeft ?: Offset.Zero
            val fr = keepOnScreen(Rect(at.x - o, at.y - o, at.x + size.width + o, at.y + size.height + o), st.screen, b + 4 * density).translate(-at)
            val tl = fr.topLeft
            val sz = fr.size
            val pr = p.primary.c()
            if (on) drawRoundRect(pr.copy(alpha = 0.10f), tl, sz, CornerRadius(16 * density))
            drawRoundRect(pr.copy(alpha = if (on) 0.95f else 0.5f), tl, sz, CornerRadius(16 * density), style = Stroke((if (on) 2f else 1.2f) * density))
            val x = p.fg.c()
            if (removable) {
                drawCircle(p.bg.c().copy(alpha = 0.92f), b, tl)
                drawCircle(p.muted.c().copy(alpha = 0.7f), b, tl, style = Stroke(1.2f * density))
                val d = 4 * density
                drawLine(x, tl + Offset(-d, -d), tl + Offset(d, d), 1.8f * density, StrokeCap.Round)
                drawLine(x, tl + Offset(d, -d), tl + Offset(-d, d), 1.8f * density, StrokeCap.Round)
            }
            val br = fr.bottomRight
            if (on) {
                // edge pills: pull a side for width, the bottom for height
                for ((c, w, h) in listOf(Triple(fr.centerLeft, 8f, 30f), Triple(fr.centerRight, 8f, 30f), Triple(fr.bottomCenter, 30f, 8f))) {
                    val s = Size(w * density, h * density)
                    drawRoundRect(pr, c - Offset(s.width / 2, s.height / 2), s, CornerRadius(4 * density))
                    drawRoundRect(p.bg.c(), c - Offset(s.width / 2, s.height / 2), s, CornerRadius(4 * density), style = Stroke(1.5f * density))
                }
            }
            // the resize knob is on every frame, so resizing never has to be found
            drawCircle(pr.copy(alpha = if (on) 1f else 0.75f), b, br)
            val d = 4 * density
            val a = p.bg.c()
            drawLine(a, br + Offset(-d, -d), br + Offset(d, d), 1.8f * density, StrokeCap.Round)
            drawLine(a, br + Offset(d, d), br + Offset(d, 0f), 1.8f * density, StrokeCap.Round)
            drawLine(a, br + Offset(d, d), br + Offset(0f, d), 1.8f * density, StrokeCap.Round)
            drawLine(a, br + Offset(-d, -d), br + Offset(-d, 0f), 1.8f * density, StrokeCap.Round)
            drawLine(a, br + Offset(-d, -d), br + Offset(0f, -d), 1.8f * density, StrokeCap.Round)
        }

/** [f] pulled inside the screen by [m] on every side (or left alone while the screen size is unknown). */
internal fun keepOnScreen(f: Rect, screen: Size, m: Float): Rect {
    if (screen.width <= 0f) return f
    return Rect(max(f.left, m), max(f.top, m), minOf(f.right, screen.width - m), minOf(f.bottom, screen.height - m))
}

/** What the canvas gestures report back. */
class EditCallbacks(
    val ids: () -> List<String>,
    val fixed: Set<String>,
    val scaleOf: (String) -> Float,
    val stretchOf: (String) -> Frac,
    val place: (String, Frac) -> Unit,
    val scale: (String, Float) -> Unit,
    val stretch: (String, Frac) -> Unit,
    val tap: (String) -> Unit,
    val remove: (String) -> Unit,
    val top: Float, // allowed band, screen fractions
    val bottom: Float,
    val minScale: Float = 0.5f,
    val maxScale: Float = 2.5f,
    /** An options sheet is up over the canvas: its controls own every touch, the widgets under it none. */
    val blocked: () -> Boolean = { false },
)

/**
 * The widget gestures, on the screen's root: drag (snapping to the centre
 * line and to the other widgets, with a guide and a tick), pinch or pull the
 * knob to resize, pull an edge to stretch, tap for options, × to remove.
 * Touches that miss every widget pass through untouched.
 */
fun Modifier.editGestures(st: EditState, cb: EditCallbacks, haptic: HapticFeedback) = pointerInput(st, cb) {
    val o = OUT * density
    val b = BADGE * density
    fun hit(pos: Offset): Pair<String, Part>? {
        val ids = cb.ids()
        var best: Pair<String, Part>? = null
        var area = Float.MAX_VALUE
        // the selected one first, then the smallest
        for (id in listOfNotNull(st.sel?.takeIf { it in ids }) + ids.filter { it != st.sel }) {
            val r = st.rects[id] ?: continue
            val f = keepOnScreen(r.inflate(o), Size(size.width.toFloat(), size.height.toFloat()), b + 4 * density)
            if ((pos - f.bottomRight).getDistance() < b + 12 * density) return id to Part.Knob
            if (id == st.sel) {
                if ((pos - f.centerLeft).getDistance() < 22 * density) return id to Part.Left
                if ((pos - f.centerRight).getDistance() < 22 * density) return id to Part.Right
                if ((pos - f.bottomCenter).getDistance() < 22 * density) return id to Part.Bottom
            }
            if (id !in cb.fixed && (pos - f.topLeft).getDistance() < b + 10 * density) return id to Part.Remove
            // small things get a finger-sized target
            val t = Rect(f.center, 0f).let { Rect(f.center.x - max(f.width, 48 * density) / 2, f.center.y - max(f.height, 48 * density) / 2, f.center.x + max(f.width, 48 * density) / 2, f.center.y + max(f.height, 48 * density) / 2) }
            if (t.contains(pos)) {
                if (id == st.sel) return id to Part.Body
                val a = r.width * r.height
                if (a < area) { area = a; best = id to Part.Body }
            }
        }
        return best
    }

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (!st.editing || cb.blocked()) return@awaitEachGesture
        val (id, part) = hit(down.position) ?: return@awaitEachGesture
        down.consume()
        val r0 = st.rects[id] ?: return@awaitEachGesture
        val s0 = cb.scaleOf(id)
        val st0 = cb.stretchOf(id)
        val w = size.width.toFloat()
        val h = size.height.toFloat()
        var moved = false
        var pinch = false
        var pinch0 = 0f
        var atLimit = false
        fun limit(on: Boolean) {
            if (on && !atLimit) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            atLimit = on
        }
        fun setScale(want: Float) {
            val fit = s0 * (w - 12 * density) / max(r0.width, 1f) // as wide as the screen, no wider
            val s = want.coerceIn(cb.minScale, max(cb.minScale, min(cb.maxScale, fit)))
            limit(abs(s - want) > 0.001f)
            st.liveScale[id] = s
        }
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val ps = e.changes.filter { it.pressed }
            e.changes.forEach(PointerInputChange::consume)
            if (ps.isEmpty()) break
            if (ps.size >= 2) {
                // two fingers: pinch the touched one
                val d = (ps[0].position - ps[1].position).getDistance()
                if (!pinch) { pinch = true; pinch0 = d; st.sel = id }
                setScale(s0 * d / max(pinch0, 1f))
                continue
            }
            if (pinch) continue
            val p = ps[0].position
            val d = p - down.position
            if (!moved && d.getDistance() < 6 * density) continue
            if (!moved) { moved = true; st.sel = id }
            when (part) {
                Part.Knob -> {
                    // the knob pulls away from the centre: grow by the ratio of distances
                    val k0 = (r0.inflate(o).bottomRight - r0.center).getDistance()
                    setScale(s0 * (p - r0.center).getDistance() / max(k0, 1f))
                }
                Part.Left, Part.Right, Part.Bottom -> {
                    // width and height drift apart only so far, and neither beyond its limit
                    var sx = st0.x.toFloat()
                    var sy = st0.y.toFloat()
                    val want: Float
                    if (part == Part.Bottom) {
                        want = sy * (r0.height + d.y) / r0.height
                        sy = want.coerceIn(max(0.6f, sx * 0.75f), max(max(0.6f, sx * 0.75f), min(2.2f, sx * 1.6f)))
                    } else {
                        val grow = (if (part == Part.Right) d.x else -d.x) * 2
                        val room = (w - 12 * density) / (r0.width / sx)
                        want = sx * (r0.width + grow) / r0.width
                        val lo = max(0.6f, sy / 1.6f)
                        sx = want.coerceIn(lo, max(lo, min(2.2f, min(room, sy / 0.75f))))
                    }
                    limit(abs(want - if (part == Part.Bottom) sy else sx) > 0.001f)
                    st.liveStretch[id] = Frac(sx.toDouble(), sy.toDouble())
                }
                else -> {
                    var r = r0.translate(d)
                    // keep it on screen, inside the allowed band
                    val m = 6 * density
                    val dx = if (r.left < m) m - r.left else if (r.right > w - m) w - m - r.right else 0f
                    val lo = cb.top * h
                    val hi = cb.bottom * h
                    val dy = if (r.top < lo) lo - r.top else if (r.bottom > hi) hi - r.bottom else 0f
                    r = r.translate(dx, dy)
                    // snap: centre line, then the other widgets' centres and edges
                    val near = 10 * density
                    var gx: Float? = null
                    var gy: Float? = null
                    val xs = mutableListOf(w / 2)
                    val ys = mutableListOf<Float>()
                    for (other in cb.ids()) {
                        if (other == id) continue
                        val q = st.rects[other] ?: continue
                        xs += q.center.x
                        ys += listOf(q.top, q.bottom, q.center.y)
                    }
                    xs.firstOrNull { abs(r.center.x - it) < near }?.let { r = r.translate(it - r.center.x, 0f); gx = it }
                    outer@ for (y in ys) for (mine in listOf(r.top, r.bottom, r.center.y)) {
                        if (abs(mine - y) < near * 0.8f) { r = r.translate(0f, y - mine); gy = y; break@outer }
                    }
                    if ((gx != null && st.guideX == null) || (gy != null && st.guideY == null)) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    st.guideX = gx
                    st.guideY = gy
                    st.live[id] = Frac((r.center.x / w).toDouble(), (r.top / h).toDouble())
                }
            }
        }
        st.guideX = null
        st.guideY = null
        if (!moved && !pinch) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            if (part == Part.Remove) { st.sel = null; cb.remove(id) } else { st.sel = id; cb.tap(id) }
        } else {
            st.live.remove(id)?.let { cb.place(id, it) }
            st.liveScale.remove(id)?.let { cb.scale(id, it) }
            st.liveStretch.remove(id)?.let { cb.stretch(id, it) }
        }
    }
}

/** Dashed guide lines while a widget snaps. */
@Composable
fun Guides(st: EditState, p: Pal) {
    Canvas(Modifier.fillMaxSize()) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(6 * density, 6 * density))
        val c = p.primary.c().copy(alpha = 0.75f)
        st.guideX?.let { drawLine(c, Offset(it, 0f), Offset(it, size.height), density, pathEffect = dash) }
        st.guideY?.let { drawLine(c, Offset(0f, it), Offset(size.width, it), density, pathEffect = dash) }
    }
}

/** Wobbles its child while editing; neighbours swing the other way. A "−" badge removes it. */
@Composable
fun Jiggle(index: Int, p: Pal, onRemove: (() -> Unit)?, content: @Composable () -> Unit) {
    val t = rememberInfiniteTransition(label = "jiggle")
    val v by t.animateFloat(0f, 1f, infiniteRepeatable(tween(260), RepeatMode.Reverse), label = "w")
    val dir = if (index % 2 == 0) 1f else -1f
    Box {
        Box(Modifier.graphicsLayer { rotationZ = (v - 0.5f) * 0.05f * dir * 57.3f }) { content() }
        if (onRemove != null) Box(
            Modifier.offset((-6).dp, (-6).dp).size(22.dp)
                .background(p.bg.c().copy(alpha = 0.9f), CircleShape)
                .border(1.dp, p.muted.c().copy(alpha = 0.6f), CircleShape)
                .noRippleClick(onRemove),
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.size(9.dp, 2.dp).background(p.fg.c())) }
    }
}

/** Dashed "+" slot that matches an icon's footprint. */
@Composable
fun AddSlot(size: androidx.compose.ui.unit.Dp, p: Pal, onTap: () -> Unit) {
    Box(
        Modifier.size(size)
            .background(p.primary.c().copy(alpha = 0.08f), RoundedCornerShape(size * 0.28f))
            .border(1.dp, p.primary.c().copy(alpha = 0.5f), RoundedCornerShape(size * 0.28f))
            .noRippleClick(onTap),
        contentAlignment = Alignment.Center,
    ) { Text("+", style = T.mono(LocalLook.current, size.value * 0.45f, p.primary.c())) }
}

/** One tool in the edit bar: mark over a small label. */
@Composable
fun EditTool(glyph: String, label: String, p: Pal, strong: Boolean = false, modifier: Modifier = Modifier, onTap: () -> Unit) {
    val look = LocalLook.current
    Column(
        modifier.widthIn(min = if (strong) 60.dp else 0.dp, max = 72.dp).padding(horizontal = 2.dp)
            .then(if (strong) Modifier.background(p.primary.c().copy(alpha = T.selectedFill), RoundedCornerShape(T.radius(look))).border(1.dp, p.primary.c(), RoundedCornerShape(T.radius(look))) else Modifier)
            .noRippleClick(onTap).padding(horizontal = if (strong) 10.dp else 0.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Mark(glyph, if (strong && !look.kanji) p.fg.c() else p.primary.c(), 18f)
        Spacer(Modifier.height(4.dp))
        Text(
            if (look.mono) label.uppercase() else label.replaceFirstChar { it.uppercase() }, maxLines = 1,
            style = if (look.mono) T.eyebrow(look, if (strong) p.fg.c() else p.muted.c(), 0.85f) else T.sans(11.5f, if (strong) p.fg.c() else p.muted.c(), FontWeight.Medium),
        )
    }
}
