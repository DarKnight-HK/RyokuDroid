package dev.hex.strata.ui

import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.hex.strata.Cfg
import dev.hex.strata.ClockStyle
import dev.hex.strata.ClockTint
import dev.hex.strata.DateFmt
import dev.hex.strata.Pal
import dev.hex.strata.Parallax
import dev.hex.strata.R as Res
import dev.hex.strata.Store
import dev.hex.strata.Sys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Line box trimmed to the ink: a clock's digits use ~0.75 em of a 1.3 em line,
 * and without this its frame and spacing carry a quarter of empty space.
 */
private val tight = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both)

private fun TextStyle.ink(h: Float = 1f) = copy(lineHeight = h.em, lineHeightStyle = tight)

/** The big clock in one of its styles, with its date line, shrunk to fit the width. */
@Composable
fun BigClock(
    style: ClockStyle,
    scale: Float = 1f,
    date: Boolean = true,
    opts: Map<String, Any>? = null,
    lum: Double? = null,
    dateLum: Double? = null,
) {
    val cfg by Store.cfg.collectAsState()
    val now by Sys.now.collectAsState()
    val base = cfg.pal
    // glass is made of the wallpaper and reads on any ground; ink faces and dates turn dark over a bright one
    val p = base.inkFor(lum)
    val pd = base.inkFor(dateLum ?: lum)
    val f = cfg.dateFmt
    val look = LocalLook.current
    val dateText = if (!date || f == DateFmt.none || style == ClockStyle.minimal) null else Sys.formatDate(now, f)
    ShrinkToWidth {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (dateText != null && style == ClockStyle.glass) {
                Text(
                    if (f == DateFmt.kanji) dateText else Sys.shortDate(now),
                    style = T.sans(21f * scale, pd.fg.c().copy(alpha = 0.95f), FontWeight.SemiBold)
                        .copy(shadow = Shadow(pd.bg.c().copy(alpha = 0.45f), blurRadius = 12f)).ink(),
                )
                Spacer(Modifier.height((12 * scale).dp))
            }
            Face(style, if (style == ClockStyle.glass) base else p, now, cfg, scale, opts)
            if (dateText != null && style != ClockStyle.glass) {
                Spacer(Modifier.height((12 * scale).dp))
                Text(
                    dateText,
                    style = (if (f == DateFmt.kanji) T.jp(18f * scale, pd.fg.c()) else T.eyebrow(look, pd.fg.c(), 1.3f * scale))
                        .copy(shadow = Shadow(pd.bg.c().copy(alpha = 0.7f), blurRadius = 10f)).ink(1.2f),
                )
            }
        }
    }
}

/** Lays the child out at its natural size and scales it down to fit the width offered. */
@Composable
private fun ShrinkToWidth(content: @Composable () -> Unit) {
    Layout(content) { ms, c ->
        val pl = ms.first().measure(Constraints())
        // a clock that has to shrink keeps a margin; edge to edge reads as cut off
        val room = if (c.hasBoundedWidth) (c.maxWidth - 28.dp.roundToPx()).coerceAtLeast(c.maxWidth / 2) else Int.MAX_VALUE
        val k = if (pl.width > room) room.toFloat() / pl.width else 1f
        layout((pl.width * k).toInt(), (pl.height * k).toInt()) {
            pl.placeWithLayer(0, 0) {
                scaleX = k; scaleY = k
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
            }
        }
    }
}

@Composable
private fun Face(style: ClockStyle, p: Pal, n: LocalDateTime, cfg: Cfg, scale: Float, opts: Map<String, Any>?) {
    // 12h hours carry no leading zero; stacked keeps two digits so its block stays square
    val h = if (cfg.hour24) n.hour else (n.hour % 12).let { if (it == 0) 12 else it }
    val hh = if (cfg.hour24 || style == ClockStyle.stacked || style == ClockStyle.side || style == ClockStyle.frost || style == ClockStyle.duo || style == ClockStyle.glass) h.toString().padStart(2, '0') else "$h"
    val mm = n.minute.toString().padStart(2, '0')
    val glow = if (cfg.clockGlow) Shadow(p.primary.c().copy(alpha = 0.35f), blurRadius = 28f) else null
    val (main, accent) = when (cfg.clockTint) {
        ClockTint.auto -> p.fg to p.primary
        ClockTint.light -> p.fg to p.fg
        ClockTint.accent -> p.primary to p.primary
        ClockTint.gold -> p.gold to p.gold
    }.let { (tone(opts, style, 0, p) ?: it.first.c()) to (tone(opts, style, 1, p) ?: it.second.c()) }
    fun big(c: Color, sz: Float) =
        T.digits(sz * scale, c, FontWeight.Bold, -sz * scale / 22).copy(shadow = glow).ink(0.95f)

    when (style) {
        ClockStyle.stacked -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row {
                Text(hh, style = big(main, 132f))
                Text(
                    "${Sys.weekdayJp[n.dayOfWeek.value - 1]}\n曜",
                    style = T.jp(30f * scale, p.primary.c()).copy(lineHeight = 1.1.em),
                    modifier = Modifier.padding(start = (8 * scale).dp),
                )
            }
            // the mono face's line box carries half an em of air under the hours: pull the minutes up into it
            val pull = with(LocalDensity.current) { (132f * scale * 0.42f).sp.toPx() }.toInt()
            Text(mm, style = big(accent, 132f), modifier = Modifier.layout { m, c ->
                val pl = m.measure(c)
                layout(pl.width, (pl.height - pull).coerceAtLeast(0)) { pl.place(0, -pull) }
            })
        }
        ClockStyle.inline -> Row {
            Text(hh, style = big(main, 92f))
            Text(":", style = big(accent, 92f))
            Text(mm, style = big(main, 92f))
        }
        ClockStyle.bubble -> {
            // heavy digits that just touch; the minutes tuck up into the hours and shade them
            val fill = lerp(main, accent, 0.25f)
            val sz = 170f * scale
            val st = TextStyle(fontFamily = Fonts.bubble, fontSize = sz.sp, color = fill, letterSpacing = (-0.09).em).ink(0.78f)
            Box(contentAlignment = Alignment.TopCenter) {
                Text(hh, style = st)
                Text(
                    mm,
                    style = st.copy(shadow = Shadow(p.bg.c().copy(alpha = 0.5f), Offset(-sz * 0.03f, -sz * 0.03f), sz * 0.1f)),
                    modifier = Modifier.padding(top = (sz * 0.7f).dp),
                )
            }
        }
        ClockStyle.outline -> Text(
            "$hh:$mm",
            style = TextStyle(
                fontFamily = Fonts.bubble, fontSize = (100 * scale).sp, color = main,
                letterSpacing = (5 * scale).sp, // outlines must not run into each other or the colon
                drawStyle = Stroke(width = 2.4f * scale * LocalDensity.current.density),
            ).ink(),
            modifier = Modifier.padding((1.5f * scale).dp),
        )
        ClockStyle.analog -> Dial(n, main, accent, p.muted.c(), if (cfg.clockGlow) p.bg.c() else null, Modifier.size((200 * scale).dp))
        ClockStyle.glass -> GlassTime(n, hh, mm, 190f * scale, main, p.bg.c(), cfg.clockGlow, GlassLook.of(opts), cfg)
        // ColorOS's tall faces: a condensed cut drawn far taller than it is set, so the digits stand like
        // columns. Frost is milky glass, clear at the top and thinning so the wall shows through; duo is
        // solid, dark hours over light minutes
        ClockStyle.frost -> TallDigits(hh + mm, 130f * scale, frost(main, 0.85f, 0.45f), stretch = 1.8f)
        ClockStyle.duo -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // hours in the darkest ink the palette has, minutes in its lightest: two tones that hold on any colour
            val dark = tone(opts, style, 0, p) ?: lerp(p.bg.c(), Color.Black, 0.55f)
            val light = tone(opts, style, 1, p) ?: if (main.luminance() < 0.5f) Color.White else main
            TallDigits(hh, 150f * scale, Brush.verticalGradient(listOf(dark, dark)))
            Spacer(Modifier.height((10 * scale).dp))
            TallDigits(mm, 150f * scale, Brush.verticalGradient(listOf(light, light)))
        }
        ClockStyle.side -> Row(verticalAlignment = Alignment.Top) {
            // one column of digits, read top to bottom, the weekday running down beside it
            val st = TextStyle(fontFamily = Fonts.tall, fontSize = (58 * scale).sp, fontWeight = FontWeight.Bold).copy(shadow = glow).ink(0.82f)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // one four-line text: the line height sets the spacing, not each line's tall font box;
                // the minutes take the second tone
                val minute = if (accent == main) main.copy(alpha = 0.6f) else accent
                Text(
                    androidx.compose.ui.text.buildAnnotatedString {
                        append("${hh[0]}\n${hh[1]}\n")
                        pushStyle(androidx.compose.ui.text.SpanStyle(color = minute)); append("${mm[0]}\n${mm[1]}"); pop()
                    },
                    style = st.copy(color = main, lineHeight = 0.88.em, textAlign = TextAlign.Center),
                )
            }
            Spacer(Modifier.width((10 * scale).dp))
            Text(
                n.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault()).uppercase().toList().joinToString("\n"),
                style = T.sans(12f * scale, main.copy(alpha = 0.85f), FontWeight.Bold).copy(lineHeight = 1.1.em, textAlign = TextAlign.Center, shadow = Shadow(p.bg.c().copy(alpha = 0.5f), blurRadius = 8f)),
                modifier = Modifier.padding(top = (6 * scale).dp),
            )
        }
        ClockStyle.orbit -> Orbit(n, main, accent, p.muted.c(), Modifier.size((210 * scale).dp))
        ClockStyle.minimal -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$hh:$mm", style = T.digits(56f * scale, tone(opts, style, 0, p) ?: p.fg.c(), FontWeight.Normal, 6f * scale).ink())
            Spacer(Modifier.height((12 * scale).dp))
            Eyebrow(Sys.formatDate(n, if (cfg.dateFmt == DateFmt.none) DateFmt.short else cfg.dateFmt), s = scale)
        }
    }
}

/**
 * Bauhaus dial: the twelve numerals set in a plain sans round a fine minute
 * track, slim baton hands, and a seconds hand with a counterweight that steps
 * once a second while the screen is lit.
 */
@Composable
private fun Dial(n: LocalDateTime, main: Color, accent: Color, muted: Color, shade: Color?, modifier: Modifier) {
    val sec = rememberSeconds()
    val measurer = rememberTextMeasurer()
    // a plain holder, not state: filled during draw, where a state write would ask for another frame
    val numerals = remember { arrayOfNulls<Pair<Pair<Float, Color>, List<androidx.compose.ui.text.TextLayoutResult>>>(1) }
    Canvas(modifier.graphicsLayer()) {
        val o = center
        val r = size.minDimension / 2
        val dp = density
        drawCircle((shade ?: Color.Black).copy(alpha = if (shade != null) 0.4f else 0.22f), r, o)
        fun dir(a: Double) = Offset(sin(a).toFloat(), -cos(a).toFloat())
        for (i in 0 until 60) {
            val d = dir(i * PI / 30)
            val five = i % 5 == 0
            drawLine(if (five) main else muted.copy(alpha = 0.7f), o + d * (r - (if (five) 9 else 5) * dp), o + d * (r - 2 * dp), (if (five) 2f else 1f) * dp)
        }
        // numerals laid out once per size and colour: the seconds hand redraws this every second
        val fs = r * 0.16f / (dp * fontScale)
        val nums = numerals[0]?.takeIf { it.first == fs to main }?.second
            ?: List(12) { measurer.measure("${it + 1}", T.sans(1f, main, FontWeight.Medium).copy(fontSize = fs.sp)) }.also { numerals[0] = (fs to main) to it }
        for (h in 1..12) {
            val t = nums[h - 1]
            val c = o + dir(h * PI / 6) * (r * 0.76f)
            drawText(t, topLeft = c - Offset(t.size.width / 2f, t.size.height / 2f))
        }
        fun hand(a: Double, len: Float, tail: Float, w: Float, col: Color) {
            val d = dir(a)
            drawLine(col, o - d * tail, o + d * len, w * dp, StrokeCap.Butt)
        }
        hand((n.hour % 12 + n.minute / 60.0) * PI / 6, r * 0.5f, r * 0.08f, 6f, main)
        hand(n.minute * PI / 30, r * 0.8f, r * 0.08f, 4f, main)
        val sa = sec.longValue / 1000 * PI / 30
        hand(sa, r * 0.86f, r * 0.2f, 1.6f, accent)
        drawCircle(accent, 4.5f * dp, o - dir(sa) * (r * 0.2f))
        drawCircle(accent, 3.5f * dp, o)
    }
}

/**
 * The second of the minute, in ms, stepped on the second and only while the
 * screen is lit (Sys runs only then). Read it in a draw, on its own layer, so
 * a tick redraws one canvas, not the wallpaper behind it.
 */
@Composable
private fun rememberSeconds(): MutableLongState {
    val live by Sys.live.collectAsState()
    val sec = remember { mutableLongStateOf(System.currentTimeMillis() % 60_000 / 1000 * 1000) }
    LaunchedEffect(live) {
        while (live) {
            val t = System.currentTimeMillis()
            sec.longValue = t % 60_000 / 1000 * 1000
            kotlinx.coroutines.delay(1000 - t % 1000 + 2)
        }
    }
    return sec
}

/** Milky glass for the tall faces: [top] alpha fading to [bottom]. */
private fun frost(c: Color, top: Float, bottom: Float) =
    Brush.verticalGradient(listOf(lerp(c, Color.White, 0.35f).copy(alpha = top), c.copy(alpha = bottom)))

/**
 * Condensed digits drawn [stretch] times as tall as their size, laid out at the
 * stretched height so what sits around them makes room.
 */
@Composable
private fun TallDigits(t: String, size: Float, brush: Brush, stretch: Float = 1.6f) {
    val st = TextStyle(fontFamily = Fonts.tall, fontSize = size.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.01.em, brush = brush).ink(0.82f)
    // the digits' ink inside the line box, found once per size (every digit stands the same height):
    // stretched with it, the box's empty bands would open wide gaps above and below
    val d = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val (top, bot) = remember(size, d) { inkRows(measurer.measure("0123456789", TextStyle(fontFamily = Fonts.tall, fontSize = size.sp, fontWeight = FontWeight.Bold, color = Color.White).ink(0.82f)), d) }
    Text(
        t, style = st,
        modifier = Modifier.layout { m, c ->
            val pl = m.measure(c.copy(minHeight = 0, maxHeight = Constraints.Infinity))
            val ink = (bot - top + 1).coerceAtLeast(1f)
            layout(pl.width, (ink * stretch).toInt()) {
                pl.placeWithLayer(0, (-top * stretch).toInt()) { scaleY = stretch; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f) }
            }
        },
    )
}

/**
 * Atomic face: the hour and minute ride their own rings as electrons around a
 * nucleus that reads the time; a seconds spark sweeps the outer ring.
 */
@Composable
private fun Orbit(n: LocalDateTime, main: Color, accent: Color, muted: Color, modifier: Modifier) {
    val sec = rememberSeconds()
    val measurer = rememberTextMeasurer()
    val label = "%02d:%02d".format(n.hour, n.minute)
    Canvas(modifier.graphicsLayer()) {
        val o = center
        val r = size.minDimension / 2
        val dp = density
        val rings = listOf(r * 0.48f, r * 0.72f, r * 0.96f)
        for ((i, rr) in rings.withIndex()) drawCircle(muted.copy(alpha = 0.35f - i * 0.07f), rr, o, style = Stroke(1.2f * dp))
        fun at(a: Double, rr: Float) = o + Offset(sin(a).toFloat(), -cos(a).toFloat()) * rr
        val ha = (n.hour % 12 + n.minute / 60.0) * PI / 6
        val ma = n.minute * PI / 30
        val sa = sec.longValue / 60_000.0 * 2 * PI
        // a short comet tail behind the seconds spark
        for (k in 0 until 10) drawCircle(accent.copy(alpha = 0.35f * (1 - k / 10f)), (2.2f - k * 0.15f) * dp, at(sa - k * 0.035, rings[2]))
        drawCircle(accent, 3.2f * dp, at(sa, rings[2]))
        drawCircle(accent, 7f * dp, at(ma, rings[1]))
        drawCircle(main, 9f * dp, at(ha, rings[0]))
        drawCircle(main.copy(alpha = 0.12f), r * 0.3f, o)
        val t = measurer.measure(label, T.digits(1f, main, FontWeight.Bold).copy(fontSize = (r * 0.2f / (dp * fontScale)).sp))
        drawText(t, topLeft = o - Offset(t.size.width / 2f, t.size.height / 2f))
    }
}

// ---------------------------------------------------------------- glass

/** Top and bottom of the glyph's ink inside its line box, in px. */
private fun inkRows(t: androidx.compose.ui.text.TextLayoutResult, d: androidx.compose.ui.unit.Density): Pair<Float, Float> {
    val w = t.size.width.coerceAtLeast(1); val h = t.size.height.coerceAtLeast(1)
    val b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ALPHA_8)
    androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(d, androidx.compose.ui.unit.LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(b.asImageBitmap()), androidx.compose.ui.geometry.Size(w.toFloat(), h.toFloat())) { drawText(t, color = Color.White) }
    val a = ByteArray(w * h); b.copyPixelsToBuffer(java.nio.ByteBuffer.wrap(a)); b.recycle()
    fun has(y: Int): Boolean { for (x in 0 until w) if (a[y * w + x].toInt() != 0) return true; return false }
    val top = (0 until h).firstOrNull(::has) ?: 0
    val bot = (h - 1 downTo 0).firstOrNull(::has) ?: (h - 1)
    return top.toFloat() to bot.toFloat()
}

/** One glass digit, rendered: [shadow] under, wallpaper through [mask], [face] (frost and rim) over. */
private class GlyphArt(val mask: android.graphics.Bitmap, val face: ImageBitmap, val shadow: ImageBitmap?, val pad: Float) {
    val lens = HashMap<ImageBitmap, android.graphics.BitmapShader>(2)
}

private fun glyphArt(t: androidx.compose.ui.text.TextLayoutResult, d: androidx.compose.ui.unit.Density, main: Color, shade: Color, glow: Boolean, look: GlassLook, size: Float, rim: Float): GlyphArt {
    val w = t.size.width.coerceAtLeast(1); val h = t.size.height.coerceAtLeast(1)
    val sz = androidx.compose.ui.geometry.Size(w.toFloat(), h.toFloat())
    fun paint(b: ImageBitmap, s: androidx.compose.ui.geometry.Size, block: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) =
        androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(d, androidx.compose.ui.unit.LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(b), s, block)
    val frost = 1 - look.clear
    fun grad(a: Color, b: Color) = Brush.verticalGradient(listOf(a, b), 0f, h.toFloat())

    val mask = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ALPHA_8)
    paint(mask.asImageBitmap(), sz) { drawText(t, color = Color.White) }

    val face = ImageBitmap(w, h)
    paint(face, sz) {
        if (look.glass) {
            // frost: a milky haze, thicker at the top where light enters
            drawText(t, brush = grad(
                lerp(Color.White, main, 0.25f).copy(alpha = 0.12f + 0.55f * frost),
                lerp(Color.White, main, 0.45f).copy(alpha = 0.06f + 0.35f * frost),
            ), drawStyle = Fill)
        } else drawText(t, brush = grad(lerp(main, Color.White, 0.72f), lerp(main, Color.White, 0.5f)), drawStyle = Fill)
        // the rim: lit from above, a glint low down
        drawText(t, brush = Brush.verticalGradient(
            0f to Color.White.copy(alpha = if (look.glass) 0.95f else 0.6f),
            0.55f to Color.White.copy(alpha = if (look.glass) 0.28f else 0.1f),
            1f to Color.White.copy(alpha = if (look.glass) 0.7f else 0.35f),
            startY = 0f, endY = h.toFloat(),
        ), drawStyle = Stroke(rim))
    }

    if (!glow) return GlyphArt(mask, face, null, 0f)
    // the shadow baked into the face, so a frame draws two full-glyph passes, not three.
    // Under glass the lens covers the glyph, so only the shadow outside it can show: cut the inside out
    // first, then the face goes over the lens exactly as it did before.
    val blur = size * 0.07f * d.density
    val pad = blur * 2
    val sw = (w + 2 * pad).toInt(); val sh = (h + 2 * pad).toInt()
    val over = ImageBitmap(sw, sh)
    paint(over, androidx.compose.ui.geometry.Size(sw.toFloat(), sh.toFloat())) {
        translate(pad, pad) {
            drawText(t, color = Color.Transparent, shadow = Shadow(shade.copy(alpha = 0.28f), Offset(0f, size * 0.015f * d.density), blur))
            if (look.glass) drawText(t, color = Color.Black, blendMode = androidx.compose.ui.graphics.BlendMode.DstOut)
            drawImage(face)
        }
    }
    return GlyphArt(mask, over, null, pad)
}

/** How many colours a face has to pick: duo's hours and minutes, a dial's hands and seconds, and so on. */
val ClockStyle.tones: List<String> get() = when (this) {
    ClockStyle.duo, ClockStyle.side -> listOf("Hours", "Minutes")
    ClockStyle.stacked -> listOf("Hours", "Minutes")
    ClockStyle.inline -> listOf("Digits", "Colon")
    ClockStyle.analog -> listOf("Hands", "Seconds")
    ClockStyle.orbit -> listOf("Time", "Orbits")
    else -> listOf("Digits")
}

/** The colours a tone can take: "" follows the clock's colour, the rest are palette names or #rrggbb. */
val toneChoices = listOf("", "fg", "bg", "accent", "gold", "#FFFFFF", "#111111", "#FF5A5F", "#FF9F43", "#FFD43B", "#51CF66", "#4DABF7", "#9775FA", "#F783AC")

fun toneColor(v: String, p: Pal): Color? = when {
    v == "fg" -> p.fg.c()
    v == "bg" -> lerp(p.bg.c(), Color.Black, 0.55f)
    v == "accent" -> p.primary.c()
    v == "gold" -> p.gold.c()
    v.startsWith("#") -> runCatching { Color(android.graphics.Color.parseColor(v)) }.getOrNull()
    else -> null
}

fun toneKey(style: ClockStyle, i: Int) = "tone.${style.name}.$i"

/** A face's own colour for tone [i], if one was picked for it. */
private fun tone(opts: Map<String, Any>?, style: ClockStyle, i: Int, p: Pal): Color? = (opts?.get(toneKey(style, i)) as? String)?.let { toneColor(it, p) }

/** The glass clock's own look, kept in the clock's style map. */
data class GlassLook(val glass: Boolean = true, val weight: Float = 300f, val clear: Float = 0.55f) {
    companion object {
        fun of(m: Map<String, Any>?) = GlassLook(
            glass = m?.get("glass") as? Boolean ?: true,
            weight = (m?.get("wght") as? Number)?.toFloat() ?: 300f,
            clear = (m?.get("clear") as? Number)?.toFloat() ?: 0.55f,
        )
    }
}

/** A small decode of the wallpaper for glass to show through: 260 px across, so upscaled it is already soft, like the wall seen through frosted glass. */
@Composable
private fun wallSample(cfg: Cfg): ImageBitmap? {
    val ctx = LocalContext.current
    val img by produceState<ImageBitmap?>(null, cfg.wall) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                fun open() = if (cfg.wall == null) ctx.assets.open("wall/wall.jpg") else File(cfg.wall).inputStream()
                val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                open().use { BitmapFactory.decodeStream(it, null, b) }
                var sample = 1
                while (b.outWidth / (sample * 2) >= 260) sample *= 2
                val src = open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }!!
                val out = android.graphics.Bitmap.createScaledBitmap(src, 260, (260f * src.height / src.width).toInt().coerceAtLeast(1), true)
                if (out !== src) src.recycle()
                out.prepareToDraw()
                out.asImageBitmap()
            }.getOrNull()
        }
    }
    return img
}

private fun easeOutCubic(t: Float) = 1 - (1 - t).let { it * it * it }
private fun easeIn(t: Float) = t * t * t

/** Where a glyph sits on screen and how it is scaled there (the clock is stretched and may be shrunk). */
private class Placement(val x: Float, val y: Float, val sx: Float, val sy: Float)

/**
 * Tall glass numerals over the wallpaper, drawn the way the classic lock screen does them:
 * ink-tight boxes, each digit its own width, the wallpaper lensed through the glass.
 * A changing digit rolls: the old one rises and fades out through a vertical blur while the new
 * one comes up from below, and the slot's width eases between them; unchanged digits keep still.
 * Each glyph is rendered once into bitmaps; a frame is a few bitmap draws.
 */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
@Composable
private fun GlassTime(n: LocalDateTime, hh: String, mm: String, size: Float, main: Color, shade: Color, glow: Boolean, look: GlassLook, cfg: Cfg) {
    val family = remember(look.weight) {
        FontFamily(Font(Res.font.tall, variationSettings = FontVariation.Settings(FontVariation.weight(look.weight.toInt().coerceIn(200, 700)))))
    }
    val chars = "$hh:$mm".toList()
    // a minute ticking over rolls; a jump (screen was off, time changed) doesn't
    var last by remember { mutableStateOf(n) }
    val animate = remember(n) { val d = java.time.Duration.between(last, n).seconds; d in 1..90 }
    SideEffect { last = n }

    val img = wallSample(cfg)
    val tilt by Parallax.tilt.collectAsState()
    val conf = LocalConfiguration.current
    val d = LocalDensity.current
    val screenW = conf.screenWidthDp * d.density
    val screenH = conf.screenHeightDp * d.density
    val measurer = rememberTextMeasurer()
    val style = TextStyle(fontFamily = family, fontSize = size.sp, color = Color.White).ink()
    val fs = with(d) { size.sp.toPx() }
    val rim = max(1f, size * 0.0075f) * d.density
    val dotPx = fs * (0.045f + look.weight / 700f * 0.05f)
    // the digits' ink, top to bottom: the box is exactly that tall
    val zero = remember(style) { measurer.measure("0", style) }
    val ink = remember(zero) { inkRows(zero, d) }
    val boxH = ink.second - ink.first + 1
    val trim = 0.03f * fs
    val layouts = remember(style) { HashMap<Char, androidx.compose.ui.text.TextLayoutResult>() }
    fun layoutOf(c: Char) = layouts.getOrPut(c) { measurer.measure(c.toString(), style) }
    fun widthOf(c: Char): Float = if (c == ':') dotPx * 2.4f else layoutOf(c).size.width - 2 * trim
    val arts = remember(style, main, shade, glow, look) { HashMap<Char, GlyphArt>() }
    fun artOf(c: Char) = arts.getOrPut(c) { glyphArt(layoutOf(c), d, main, shade, glow, look, size, rim) }
    val paint = remember { android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG) }

    /** One glyph in its ink box, at its place; [at] says where that place is on screen, for the lens. */
    @Composable
    fun Glyph(c: Char, modifier: Modifier) {
        if (c == ':') {
            Canvas(modifier.size(with(d) { widthOf(c).toDp() }, with(d) { boxH.toDp() })) {
                for (y in listOf(0.36f, 0.7f)) {
                    val o = Offset(this.size.width / 2, boxH * y)
                    // squashed: the clock is stretched 1.3× tall, so they land round
                    val r = dotPx / 2
                    drawOval(main.copy(alpha = if (look.glass) 0.55f else 0.9f), Offset(o.x - r, o.y - r / 1.3f), androidx.compose.ui.geometry.Size(2 * r, 2 * r / 1.3f))
                    drawOval(Color.White.copy(alpha = if (look.glass) 0.7f else 0.35f), Offset(o.x - r, o.y - r / 1.3f), androidx.compose.ui.geometry.Size(2 * r, 2 * r / 1.3f), style = Stroke(rim))
                }
            }
            return
        }
        val art = artOf(c)
        val lw = layoutOf(c).size.width
        var at by remember { mutableStateOf<Placement?>(null) }
        Canvas(
            modifier
                .size(with(d) { widthOf(c).toDp() }, with(d) { boxH.toDp() })
                .onGloballyPositioned {
                    val p0 = it.localToWindow(Offset.Zero)
                    val px = it.localToWindow(Offset(100f, 0f))
                    val py = it.localToWindow(Offset(0f, 100f))
                    at = Placement(p0.x, p0.y, (px.x - p0.x) / 100f, (py.y - p0.y) / 100f)
                },
        ) {
            val w = this.size.width
            // the glyph centred in its slot, its ink top on the box top
            val gx = (w - lw) / 2f
            val gy = -ink.first
            translate(gx, gy) {
                art.shadow?.let { drawImage(it, Offset(-art.pad, -art.pad)) }
                val bmp = img
                val pl = at
                if (look.glass && bmp != null && pl != null) {
                    val k0 = max(screenW / bmp.width, screenH / bmp.height)
                    val ox = (screenW - bmp.width * k0) * (cfg.wallX.toFloat() + 1) / 2
                    val oy = (screenH - bmp.height * k0) * (cfg.wallY.toFloat() + 1) / 2
                    val over = 1 + 2 * (22 * cfg.parallax.toFloat() + 0.025f * conf.screenWidthDp + 6) / conf.screenWidthDp
                    val k = over * cfg.wallZoom.toFloat()
                    // the glyph's centre on screen, for the lens
                    val gcx = pl.x + w / 2 * pl.sx
                    val gcy = pl.y + boxH / 2 * pl.sy
                    val m = android.graphics.Matrix().apply {
                        // image → screen exactly as the wallpaper is drawn there, tilt included
                        postScale(k0, k0); postTranslate(ox, oy)
                        postScale(k, k, screenW / 2, screenH / 2)
                        postTranslate(tilt.x * 22 * cfg.parallax.toFloat() * density, tilt.y * 22 * 0.7f * cfg.parallax.toFloat() * density)
                        // magnified a little about the glyph, like a lens
                        postScale(1.08f, 1.08f, gcx, gcy)
                        // screen → this glyph's own space: its place, its stretch, then the ink offset it's drawn at
                        postTranslate(-pl.x, -pl.y)
                        postScale(1 / pl.sx, 1 / pl.sy)
                        postTranslate(-gx, -gy)
                    }
                    val sh = art.lens.getOrPut(bmp) { android.graphics.BitmapShader(bmp.asAndroidBitmap(), android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP) }
                    sh.setLocalMatrix(m)
                    paint.shader = sh
                    drawIntoCanvas { it.nativeCanvas.drawBitmap(art.mask, 0f, 0f, paint) }
                } else if (look.glass) {
                    // wallpaper not decoded yet: a plain tint for that first frame
                    drawImage(art.mask.asImageBitmap(), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(main.copy(alpha = 0.3f)))
                }
                drawImage(art.face, Offset(-art.pad, -art.pad))
            }
        }
    }

    /** One slot of the row: rolls to its next character, its width easing over. */
    @Composable
    fun Slot(ch: Char) {
        var shown by remember { mutableStateOf(ch) }
        var old by remember { mutableStateOf<Char?>(null) }
        val t = remember { androidx.compose.animation.core.Animatable(1f) }
        LaunchedEffect(ch) {
            if (ch == shown) return@LaunchedEffect
            if (animate) {
                old = shown; shown = ch
                t.snapTo(0f)
                t.animateTo(1f, tween(760, easing = androidx.compose.animation.core.LinearEasing))
            } else { shown = ch; t.snapTo(1f) }
            old = null
        }
        val travel = boxH * 0.38f
        val dens = d.density
        Box(
            Modifier.layout { m, c ->
                val o = old
                val e = easeOutCubic(t.value)
                val w = if (o == null) widthOf(shown) else widthOf(o) + (widthOf(shown) - widthOf(o)) * e
                val pl = m.measure(androidx.compose.ui.unit.Constraints())
                layout(w.toInt(), boxH.toInt()) { pl.place(((w - pl.width) / 2).toInt(), 0) }
            },
        ) {
            val o = old
            if (o != null) Glyph(o, Modifier.graphicsLayer {
                val out = easeIn((t.value * 1.6f).coerceAtMost(1f)) // the old one leaves early
                translationY = -travel * out
                alpha = 1 - out
                val b = 12 * out * dens
                renderEffect = if (b > 0.2f) androidx.compose.ui.graphics.BlurEffect(b * 0.25f, b, TileMode.Decal) else null
            })
            Glyph(shown, if (o == null) Modifier else Modifier.graphicsLayer {
                val e = easeOutCubic(t.value)
                translationY = travel * (1 - e)
                alpha = (e * 1.15f).coerceAtMost(1f)
                val b = 12 * (1 - e) * dens
                renderEffect = if (b > 0.2f) androidx.compose.ui.graphics.BlurEffect(b * 0.25f, b, TileMode.Decal) else null
            })
        }
    }

    Row(
        Modifier.layout { m, c ->
            // taller than the font draws them: the classic lock screen proportions
            // and never wider than the room it's given: a big scale shrinks to fit instead of running off screen
            val pl = m.measure(c.copy(minWidth = 0, maxWidth = androidx.compose.ui.unit.Constraints.Infinity))
            val fit = if (c.hasBoundedWidth && pl.width > c.maxWidth) c.maxWidth / pl.width.toFloat() else 1f
            val w = (pl.width * fit).toInt()
            val h = (pl.height * 1.3f * fit).toInt()
            layout(w, h) {
                pl.placeWithLayer(0, 0) {
                    scaleX = fit; scaleY = 1.3f * fit
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                }
            }
        },
        horizontalArrangement = Arrangement.spacedBy(with(d) { (fs * 0.025f).toDp() }),
    ) {
        chars.forEachIndexed { i, ch ->
            // keyed from the right: minutes stay minutes when the hour gains a digit
            key(chars.size - i) { Slot(ch) }
        }
    }
}
