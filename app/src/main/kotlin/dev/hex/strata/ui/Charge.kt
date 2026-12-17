package dev.hex.strata.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.hex.strata.ChargeAnim
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** How long one plug-in plays, enter to gone. */
const val CHARGE_MS = 3400L

/**
 * The charger-in moment. [loop] replays it forever (the settings preview); otherwise it plays
 * once: fades in, the level fills up to where the battery is, holds, fades out, then [done].
 */
@Composable
fun ChargeFx(style: ChargeAnim, level: Int, watts: Int, loop: Boolean = false, done: () -> Unit = {}) {
    val p = LocalPal.current
    val look = LocalLook.current
    val enter = remember { Animatable(0f) }
    val fill = remember { Animatable(0f) }
    // a running clock for the parts that move all the time (waves, bubbles, the comet)
    var time by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val t0 = withFrameNanos { it }
        while (true) withFrameNanos { time = (it - t0) / 1e9f }
    }
    LaunchedEffect(style, loop) {
        do {
            enter.snapTo(0f); fill.snapTo(0f)
            launch { enter.animateTo(1f, tween(420, easing = LinearOutSlowInEasing)) }
            fill.animateTo(1f, tween(1300, 120, FastOutSlowInEasing))
            kotlinx.coroutines.delay(CHARGE_MS - 1420 - 480)
            enter.animateTo(0f, tween(480, easing = FastOutSlowInEasing))
            if (loop) kotlinx.coroutines.delay(500)
        } while (loop)
        done()
    }
    val a = p.primary.c()
    val hi = androidx.compose.ui.graphics.lerp(a, Color.White, 0.55f)
    val lv = level.coerceIn(0, 100)
    val shown = (lv * fill.value).toInt()
    val sub = if (watts >= 15) "fast charging · ${watts}W" else "charging"
    val e = enter.value

    Box(Modifier.fillMaxSize()) {
        if (style != ChargeAnim.edge) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f * e)))
        when (style) {
            ChargeAnim.edge -> {
                Canvas(Modifier.fillMaxSize().alpha(e)) { edge(a, hi, lv / 100f * fill.value, time) }
                Row(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp)
                        .graphicsLayer { translationY = (1 - e) * 40.dp.toPx(); alpha = e }
                        .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("󱐋", style = T.digits(16f, a))
                    Spacer(Modifier.width(8.dp))
                    Text("$shown%", style = T.mono(look, 16f, Color.White, FontWeight.Bold))
                    Spacer(Modifier.width(10.dp))
                    Text(sub, style = T.sans(12f, Color.White.copy(alpha = 0.7f)))
                }
            }
            else -> {
                Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = e; scaleX = 0.86f + 0.14f * e; scaleY = scaleX }) {
                    val c = Offset(size.width / 2, size.height * 0.44f)
                    val r = 92.dp.toPx()
                    when (style) {
                        ChargeAnim.ring -> ring(c, r, a, hi, lv / 100f * fill.value, time)
                        ChargeAnim.bubbles -> bubbles(c, r, a, hi, time, e)
                        else -> liquid(c, r, a, hi, lv / 100f * fill.value, time)
                    }
                }
                Column(
                    Modifier.fillMaxSize().alpha(e),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Spacer(Modifier.fillMaxHeight(0.44f).offset(y = (-30).dp))
                    val sh = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.6f), blurRadius = 12f)
                    Text("$shown", style = T.mono(look, 52f, Color.White, FontWeight.Bold, -1f).copy(shadow = sh))
                    Text(sub, Modifier.padding(top = 4.dp), style = T.sans(13f, Color.White.copy(alpha = 0.85f)).copy(shadow = sh))
                }
            }
        }
    }
}

/** ColorOS-like: a track, an arc sweeping to the level, a glowing comet at its head, a breathing halo. */
private fun DrawScope.ring(c: Offset, r: Float, a: Color, hi: Color, f: Float, t: Float) {
    val sw = 7.dp.toPx()
    val breathe = 0.5f + 0.5f * sin(t * 2.4f)
    drawCircle(Brush.radialGradient(listOf(a.copy(alpha = 0.28f + 0.12f * breathe), Color.Transparent), c, r * 1.9f), r * 1.9f, c)
    drawCircle(Color.White.copy(alpha = 0.10f), r, c, style = Stroke(sw))
    val sweep = 360f * f.coerceAtLeast(0.01f)
    rotate(-90f, c) {
        drawArc(
            Brush.sweepGradient(listOf(a.copy(alpha = 0.3f), a, hi), c),
            0f, sweep, false, Offset(c.x - r, c.y - r), Size(r * 2, r * 2), style = Stroke(sw, cap = StrokeCap.Round),
        )
    }
    val ang = (sweep - 90f) * PI.toFloat() / 180f
    val head = Offset(c.x + r * cos(ang), c.y + r * sin(ang))
    drawCircle(Brush.radialGradient(listOf(hi, a.copy(alpha = 0f)), head, sw * 2.6f), sw * 2.6f, head)
    drawCircle(Color.White, sw * 0.45f, head)
    // a faint orbit of sparks riding the ring
    for (i in 0 until 10) {
        val q = (t * 0.35f + i / 10f) % 1f
        val an = q * 2 * PI.toFloat()
        val rr = r + sw * 2.2f + 4.dp.toPx() * sin(t * 3 + i)
        drawCircle(hi.copy(alpha = 0.55f * sin(q * PI.toFloat())), 1.6.dp.toPx(), Offset(c.x + rr * cos(an), c.y + rr * sin(an)))
    }
}

/** HyperOS-like: bubbles rise from the bottom of the screen and merge into a glowing ring. */
private fun DrawScope.bubbles(c: Offset, r: Float, a: Color, hi: Color, t: Float, e: Float) {
    val base = Offset(c.x, size.height + 20.dp.toPx())
    for (i in 0 until 22) {
        val seed = i * 0.6180339f % 1f
        val speed = 0.32f + 0.25f * ((i * 0.37f) % 1f)
        val q = (t * speed + seed) % 1f
        val ease = q * q * (3 - 2 * q)
        val sx = base.x + (seed - 0.5f) * 140.dp.toPx() * (1 - ease)
        val y = base.y + (c.y + r - base.y) * ease
        val x = sx + sin(t * 2.2f + i) * 10.dp.toPx() * (1 - ease)
        val br = (5f + 9f * ((i * 0.53f) % 1f)).dp.toPx() * (1 - 0.6f * ease)
        val al = (if (q > 0.85f) (1 - q) / 0.15f else 1f) * 0.85f
        drawCircle(Brush.radialGradient(listOf(hi.copy(alpha = al), a.copy(alpha = al * 0.4f)), Offset(x - br * 0.3f, y - br * 0.3f), br * 1.3f), br, Offset(x, y))
    }
    val sw = 6.dp.toPx()
    drawCircle(Brush.radialGradient(listOf(a.copy(alpha = 0.35f), Color.Transparent), c, r * 1.7f), r * 1.7f, c)
    rotate(t * 90f, c) {
        drawCircle(Brush.sweepGradient(listOf(a.copy(alpha = 0.2f), hi, a, a.copy(alpha = 0.2f)), c), r, c, style = Stroke(sw))
    }
    // the ring wobbles where the bubbles land
    val wob = Path()
    for (k in 0..64) {
        val an = k / 64f * 2 * PI.toFloat()
        val rr = r - sw * 1.6f + 3.dp.toPx() * sin(an * 5 + t * 4) * e
        val pt = Offset(c.x + rr * cos(an), c.y + rr * sin(an))
        if (k == 0) wob.moveTo(pt.x, pt.y) else wob.lineTo(pt.x, pt.y)
    }
    wob.close()
    drawPath(wob, a.copy(alpha = 0.18f))
}

/** OriginOS-like: a glass sphere filling with liquid to the level, two waves sliding over each other. */
private fun DrawScope.liquid(c: Offset, r: Float, a: Color, hi: Color, f: Float, t: Float) {
    drawCircle(Brush.radialGradient(listOf(a.copy(alpha = 0.32f), Color.Transparent), c, r * 1.8f), r * 1.8f, c)
    val ball = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }
    drawCircle(Color.White.copy(alpha = 0.06f), r, c)
    val top = c.y + r - 2 * r * f.coerceIn(0.04f, 1f)
    clipPath(ball) {
        fun wave(phase: Float, amp: Float, k: Float, col: Brush) {
            val w = Path()
            w.moveTo(c.x - r, c.y + r)
            var x = c.x - r
            while (x <= c.x + r + 1) {
                w.lineTo(x, top + amp * sin((x - c.x) / r * k + phase))
                x += 4f
            }
            w.lineTo(c.x + r, c.y + r); w.close()
            drawPath(w, col)
        }
        wave(t * 2.6f + 1.4f, 7.dp.toPx(), 2.6f, Brush.verticalGradient(listOf(a.copy(alpha = 0.45f), a.copy(alpha = 0.25f)), top, c.y + r))
        // deep, so the white number reads on it
        val deep = androidx.compose.ui.graphics.lerp(a, Color.Black, 0.45f)
        wave(-t * 2.0f, 5.dp.toPx(), 3.4f, Brush.verticalGradient(listOf(a, deep), top, c.y + r))
        // fine bubbles rising inside the liquid
        for (i in 0 until 9) {
            val q = (t * (0.25f + 0.07f * i) + i * 0.31f) % 1f
            val y = c.y + r - (c.y + r - top) * q
            val x = c.x + (((i * 0.71f) % 1f) - 0.5f) * r * 1.3f + sin(t * 3 + i) * 4.dp.toPx()
            drawCircle(Color.White.copy(alpha = 0.35f * (1 - q)), (1.5f + i % 3).dp.toPx(), Offset(x, y))
        }
    }
    drawCircle(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.5f), Color.White.copy(alpha = 0.05f)), Offset(c.x - r, c.y - r), Offset(c.x + r, c.y + r)), r, c, style = Stroke(1.5.dp.toPx()))
    // the glass highlight
    drawArc(Color.White.copy(alpha = 0.22f), 200f, 50f, false, Offset(c.x - r * 0.8f, c.y - r * 0.8f), Size(r * 1.6f, r * 1.6f), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
}

/** Light runs up both edges to the level, a bright head chasing it again and again. */
private fun DrawScope.edge(a: Color, hi: Color, f: Float, t: Float) {
    val h = size.height
    val w = 3.dp.toPx()
    val reach = h * f.coerceIn(0.05f, 1f)
    val glow = Brush.verticalGradient(listOf(Color.Transparent, a.copy(alpha = 0.9f), hi), h - reach, h)
    for (x in floatArrayOf(0f, size.width - w)) {
        drawRect(glow, Offset(x, h - reach), Size(w, reach))
        drawRect(Brush.horizontalGradient(listOf(a.copy(alpha = 0.35f), Color.Transparent), if (x == 0f) 0f else size.width, if (x == 0f) 24.dp.toPx() else size.width - 24.dp.toPx()), Offset(if (x == 0f) 0f else size.width - 24.dp.toPx(), h - reach), Size(24.dp.toPx(), reach))
        val q = (t * 0.7f) % 1f
        val y = h - reach * q
        drawCircle(Brush.radialGradient(listOf(Color.White, hi.copy(alpha = 0f)), Offset(x + w / 2, y), 14.dp.toPx()), 14.dp.toPx(), Offset(x + w / 2, y))
    }
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, a.copy(alpha = 0.28f)), h - 120.dp.toPx(), h), Offset(0f, h - 120.dp.toPx()), Size(size.width, 120.dp.toPx()))
}
