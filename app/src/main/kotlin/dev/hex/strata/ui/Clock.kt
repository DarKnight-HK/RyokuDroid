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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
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
    val hh = if (cfg.hour24 || style == ClockStyle.stacked) h.toString().padStart(2, '0') else "$h"
    val mm = n.minute.toString().padStart(2, '0')
    val glow = if (cfg.clockGlow) Shadow(p.primary.c().copy(alpha = 0.35f), blurRadius = 28f) else null
    val (main, accent) = when (cfg.clockTint) {
        ClockTint.auto -> p.fg to p.primary
        ClockTint.light -> p.fg to p.fg
        ClockTint.accent -> p.primary to p.primary
        ClockTint.gold -> p.gold to p.gold
    }.let { it.first.c() to it.second.c() }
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
            Spacer(Modifier.height((14 * scale).dp))
            Text(mm, style = big(accent, 132f))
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
        ClockStyle.words -> {
            val (a, b) = words(n)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(a, style = T.digits(30f * scale, accent, FontWeight.Bold).copy(shadow = glow, textAlign = TextAlign.Center).ink(1.1f))
                Spacer(Modifier.height((6 * scale).dp))
                Text(b, style = T.digits(54f * scale, main, FontWeight.Bold, -1f).copy(shadow = glow, textAlign = TextAlign.Center).ink(1.05f))
            }
        }
        ClockStyle.kanji -> Row {
            Text(kanji(n.hour) + "時", style = T.jp(64f * scale, main).copy(shadow = glow, lineHeight = 1.05.em))
            Spacer(Modifier.width((10 * scale).dp))
            Text(kanji(n.minute) + "分", style = T.jp(40f * scale, accent).copy(shadow = glow), modifier = Modifier.padding(top = (90 * scale).dp))
        }
        ClockStyle.glass -> GlassTime(n, hh, mm, 190f * scale, main, p.bg.c(), cfg.clockGlow, GlassLook.of(opts), cfg)
        ClockStyle.minimal -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$hh:$mm", style = T.digits(56f * scale, p.fg.c(), FontWeight.Normal, 6f * scale).ink())
            Spacer(Modifier.height((12 * scale).dp))
            Eyebrow(Sys.formatDate(n, if (cfg.dateFmt == DateFmt.none) DateFmt.short else cfg.dateFmt), s = scale)
        }
    }
}

@Composable
private fun Dial(n: LocalDateTime, main: Color, accent: Color, muted: Color, shade: Color?, modifier: Modifier) {
    Canvas(modifier) {
        val o = center
        val r = size.width / 2
        val dp = density
        if (shade != null) drawCircle(shade.copy(alpha = 0.35f), r, o)
        for (i in 0 until 12) {
            val a = i * PI / 6
            val major = i % 3 == 0
            val d = Offset(sin(a).toFloat(), -cos(a).toFloat())
            drawLine(if (major) accent else muted, o + d * (r - (if (major) 18 else 10) * dp), o + d * (r - 4 * dp), (if (major) 4 else 2) * dp, StrokeCap.Round)
        }
        fun hand(a: Double, len: Float, w: Float, col: Color) =
            drawLine(col, o, o + Offset(sin(a).toFloat(), -cos(a).toFloat()) * len, w * dp, StrokeCap.Round)
        hand((n.hour % 12 + n.minute / 60.0) * PI / 6, r * 0.5f, 9f, main)
        hand(n.minute * PI / 30, r * 0.78f, 5f, accent)
        drawCircle(accent, 6 * dp, o)
    }
}

private val ones = listOf("〇", "一", "二", "三", "四", "五", "六", "七", "八", "九")

/** 0..59 in kanji numerals, written top to bottom (23 → 二十三). */
private fun kanji(v: Int): String {
    val t = v / 10
    val o = v % 10
    val tens = if (t == 0) "" else if (t == 1) "十" else ones[t] + "十"
    return (tens + if (o == 0 && t > 0) "" else ones[o]).toList().joinToString("\n")
}

private val num = listOf("twelve", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven")

/** "quarter past" / "ten" style: the phrase, then the hour word. */
private fun words(n: LocalDateTime): Pair<String, String> {
    val m = Math.round(n.minute / 5.0).toInt() * 5 % 60
    val h = (n.hour + if (n.minute >= 33) 1 else 0) % 12
    fun w(m: Int) = when (m) { 5 -> "five"; 10 -> "ten"; 20 -> "twenty"; 25 -> "twenty-five"; else -> "$m" }
    val phrase = when {
        m == 0 -> "o'clock"
        m == 15 -> "quarter past"
        m == 30 -> "half past"
        m == 45 -> "quarter to"
        m < 30 -> "${w(m)} past"
        else -> "${w(60 - m)} to"
    }
    return if (m == 0) "it is" to "${num[h]}\n$phrase" else phrase to num[h]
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

    var shadow: ImageBitmap? = null
    val blur = size * 0.07f * d.density
    val pad = blur * 2
    if (glow) {
        val sw = (w + 2 * pad).toInt(); val sh = (h + 2 * pad).toInt()
        shadow = ImageBitmap(sw, sh)
        paint(shadow, androidx.compose.ui.geometry.Size(sw.toFloat(), sh.toFloat())) {
            translate(pad, pad) { drawText(t, color = Color.Transparent, shadow = Shadow(shade.copy(alpha = 0.28f), Offset(0f, size * 0.015f * d.density), blur)) }
        }
    }
    // without the wallpaper yet, the glass still reads: a faint body in the mask's place
    return GlyphArt(mask, face, shadow, pad)
}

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

/** A small decode of the wallpaper for glass to show through: already soft, one tiny texture. */
@Composable
private fun wallSample(cfg: Cfg): ImageBitmap? {
    val ctx = LocalContext.current
    val img by produceState<ImageBitmap?>(null, cfg.wall) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val o = BitmapFactory.Options().apply { inSampleSize = 8 }
                (if (cfg.wall == null) ctx.assets.open("wall/wall.jpg") else File(cfg.wall).inputStream())
                    .use { BitmapFactory.decodeStream(it, null, o) }?.asImageBitmap()
            }.getOrNull()
        }
    }
    return img
}

/**
 * Tall glass numerals over the wallpaper. Each digit rolls on its own when
 * it changes. The wallpaper seen through the glass follows the tilt by
 * redrawing only: the tilt is read in the draw block, never in composition.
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
    val dot = size * (0.045f + look.weight / 700f * 0.05f)
    val frost = 1 - look.clear
    val rim = max(1f, size * 0.0075f) * d.density
    // tabular cells: the clock keeps one width all day, so it never shuffles sideways
    // on a minute change, and the depth check (is it behind her?) doesn't flip with it
    val zero = remember(style) { measurer.measure("0", style) }
    val ink = remember(zero) { inkRows(zero, d) }
    val cell = remember(style) { ('0'..'9').maxOf { measurer.measure(it.toString(), style).size.width } + (rim * 2).toInt() + 2 }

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
        horizontalArrangement = Arrangement.spacedBy((size * 0.025f).dp),
    ) {
        chars.forEachIndexed { i, ch ->
            // keyed from the right: minutes stay minutes when the hour gains a digit
            key(chars.size - i) {
                AnimatedContent(
                    ch,
                    modifier = Modifier.clipToBounds(),
                    transitionSpec = {
                        if (!animate) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                        else (slideInVertically(tween(760)) { it * 38 / 100 } + fadeIn(tween(500))) togetherWith
                            (slideOutVertically(tween(480)) { -it * 38 / 100 } + fadeOut(tween(480)))
                    },
                    label = "digit",
                ) { c ->
                    if (c == ':') {
                        // same box as a digit, dots set against the digits' real ink, not a guess at it
                        Canvas(Modifier.size((dot * 2.4f).dp, with(d) { zero.size.height.toDp() })) {
                            val r = dot * density / 2
                            for (y in listOf(0.3f, 0.75f)) {
                                val o = Offset(this.size.width / 2, ink.first + (ink.second - ink.first) * y)
                                // squashed: the clock is stretched 1.3× tall, so they land round
                                drawOval(main.copy(alpha = if (look.glass) 0.55f else 0.9f), Offset(o.x - r, o.y - r / 1.3f), androidx.compose.ui.geometry.Size(2 * r, 2 * r / 1.3f))
                            }
                        }
                    } else {
                        var origin by remember { mutableStateOf(Offset.Zero) }
                        val layoutRes = remember(c, style) { measurer.measure(c.toString(), style) }
                        val dx = (cell - layoutRes.size.width) / 2f
                        // the digit is drawn once, into bitmaps; a frame is three bitmap draws, not
                        // sixteen giant blurred paths. The lens paints the wallpaper through the alpha mask.
                        val art = remember(layoutRes, main, shade, glow, look) {
                            glyphArt(layoutRes, d, main, shade, glow, look, size, rim)
                        }
                        val paint = remember { android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG) }
                        Canvas(
                            Modifier
                                .size(with(d) { cell.toDp() }, with(d) { layoutRes.size.height.toDp() })
                                .onGloballyPositioned { origin = it.positionInWindow() + Offset(dx, 0f) },
                        ) {
                          translate(left = dx) {
                            val hgt = this.size.height
                            art.shadow?.let { drawImage(it, Offset(-art.pad, -art.pad)) }
                            val bmp = img
                            if (look.glass && bmp != null) {
                                val k0 = max(screenW / bmp.width, screenH / bmp.height)
                                val ox = (screenW - bmp.width * k0) * (cfg.wallX.toFloat() + 1) / 2
                                val oy = (screenH - bmp.height * k0) * (cfg.wallY.toFloat() + 1) / 2
                                val over = 1 + 2 * (22 * cfg.parallax.toFloat() + 0.025f * conf.screenWidthDp + 6) / conf.screenWidthDp
                                val k = over * cfg.wallZoom.toFloat()
                                val m = android.graphics.Matrix().apply {
                                    // image → screen as the wallpaper is drawn, then into this glyph, magnified like a lens
                                    postScale(k0, k0); postTranslate(ox, oy)
                                    postScale(k, k, screenW / 2, screenH / 2)
                                    postTranslate(tilt.x * 22 * cfg.parallax.toFloat() * density, tilt.y * 22 * 0.7f * cfg.parallax.toFloat() * density)
                                    postTranslate(-origin.x, -origin.y)
                                    postScale(1.08f, 1.08f, layoutRes.size.width / 2f, hgt / 2)
                                }
                                val sh = art.lens.getOrPut(bmp) { android.graphics.BitmapShader(bmp.asAndroidBitmap(), android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP) }
                                sh.setLocalMatrix(m)
                                paint.shader = sh
                                drawIntoCanvas { it.nativeCanvas.drawBitmap(art.mask, 0f, 0f, paint) }
                            }
                            drawImage(art.face)
                          }
                        }
                    }
                }
            }
        }
    }
}


