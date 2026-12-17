package dev.hex.strata.ui

import androidx.compose.ui.composed
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import android.graphics.BitmapFactory
import dev.hex.strata.IconShape
import dev.hex.strata.IconStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.hex.strata.App
import dev.hex.strata.Store

/** Ryoku card: dim translucent fill, hairline border, and a 1px lit line along the top. */
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    alpha: Float = 0.62f,
    padding: PaddingValues = PaddingValues(12.dp),
    content: @Composable () -> Unit,
) {
    val p = LocalPal.current
    val r = T.radius(LocalLook.current)
    val shape = RoundedCornerShape(r)
    Box(
        modifier
            .background(p.bg.c().copy(alpha = alpha), shape)
            .border(1.dp, p.muted.c().copy(alpha = 0.22f), shape)
            .drawWithContent {
                drawContent()
                val inset = r.toPx()
                drawLine(p.fg.c().copy(alpha = 0.10f), Offset(inset, 0.5f), Offset(size.width - inset, 0.5f), 1f)
            }
            .padding(padding),
    ) { content() }
}

/** Minimal battery: outline cell with a proportional fill, tinted by state. */
@Composable
fun BatteryGlyph(level: Int, charging: Boolean, pal: dev.hex.strata.Pal) {
    val c = (if (level <= 15 && !charging) pal.urgent else if (charging) pal.primary else pal.fg).c()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(20.dp, 10.dp)
                .border(1.dp, c.copy(alpha = 0.7f), RoundedCornerShape(2.5.dp))
                .padding(1.5.dp),
        ) {
            Box(
                Modifier.fillMaxHeight().fillMaxWidth((level / 100f).coerceIn(0.05f, 1f))
                    .background(c, RoundedCornerShape(1.dp)),
            )
        }
        Box(Modifier.size(1.5.dp, 4.dp).background(c.copy(alpha = 0.7f)))
        if (charging) Text("󱐋", style = T.digits(10f, c), modifier = Modifier.padding(start = 3.dp))
    }
}

/**
 * An app's icon as the user set it up: its shape, colours, size, or a
 * picture of their own. [size] is the slot before the icon-size knob.
 */
@Composable
fun AppIcon(app: App, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val c = Store.cfg.collectAsState().value
    val p = LocalPal.current
    val s = size * c.iconScale.toFloat()
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { s.roundToPx() }.coerceAtLeast(1)
    // one bitmap per icon look, shape and tint baked in: scrolling draws plain images, no clips or filters
    val art = remember(app, px, c.iconShape, c.iconStyle, c.iconColor, c.iconTint, c.iconImage(app.pkg), p) { IconArt.get(app, c, p, px) }
    Image(art, app.label, modifier.size(s))
}

/** Renders and keeps app icons in their final look. */
object IconArt {
    fun trim() = cache.evictAll()
    private val cache = object : android.util.LruCache<String, androidx.compose.ui.graphics.ImageBitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: androidx.compose.ui.graphics.ImageBitmap) = value.width * value.height * 4
    }

    fun get(app: App, c: dev.hex.strata.Cfg, p: dev.hex.strata.Pal, px: Int): androidx.compose.ui.graphics.ImageBitmap {
        val own = c.iconImage(app.pkg)
        val key = "${app.pkg}|${app.icon.generationId}|$px|${c.iconShape}|${c.iconStyle}|${c.iconColor}|${c.iconTint}|$own|${p.primary}|${p.fg}|${p.bg}|${p.gold}"
        cache.get(key)?.let { return it }
        return render(app, c, p, px, own).asImageBitmap().also { cache.put(key, it) }
    }

    private fun shapePath(shape: IconShape, n: Float): android.graphics.Path = android.graphics.Path().apply {
        when (shape) {
            IconShape.circle, IconShape.system -> addCircle(n / 2, n / 2, n / 2, android.graphics.Path.Direction.CW)
            IconShape.rounded -> addRoundRect(0f, 0f, n, n, n * 0.24f, n * 0.24f, android.graphics.Path.Direction.CW)
            IconShape.square -> addRoundRect(0f, 0f, n, n, n * 0.06f, n * 0.06f, android.graphics.Path.Direction.CW)
            // superellipse |x|^5 + |y|^5 = 1: the continuous-corner squircle
            IconShape.squircle -> {
                val r = n / 2
                for (i in 0..96) {
                    val t = i / 96.0 * 2 * Math.PI
                    val cs = Math.cos(t); val sn = Math.sin(t)
                    val x = r + r * Math.signum(cs) * Math.pow(Math.abs(cs), 0.4)
                    val y = r + r * Math.signum(sn) * Math.pow(Math.abs(sn), 0.4)
                    if (i == 0) moveTo(x.toFloat(), y.toFloat()) else lineTo(x.toFloat(), y.toFloat())
                }
                close()
            }
        }
    }

    private fun filter(c: dev.hex.strata.Cfg, p: dev.hex.strata.Pal, ink: Color): android.graphics.ColorFilter? = when (c.iconStyle) {
        IconStyle.original -> null
        IconStyle.grey -> android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0f) })
        else -> android.graphics.ColorMatrixColorFilter(tintMatrix(p, ink, if (c.iconTint <= 0) 1f else c.iconTint.toFloat()))
    }

    private fun render(app: App, c: dev.hex.strata.Cfg, p: dev.hex.strata.Pal, px: Int, own: String?): android.graphics.Bitmap {
        val out = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(out)
        val n = px.toFloat()
        val dst = android.graphics.RectF(0f, 0f, n, n)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
        val shape = if (c.iconShape == IconShape.system) IconShape.circle else c.iconShape
        // the mask: an anti-aliased shape, then the art drawn into it (Canvas clipPath would leave jagged edges)
        fun mask() = cv.drawPath(shapePath(shape, n), paint)
        fun into(b: android.graphics.Bitmap, r: android.graphics.RectF = dst, f: android.graphics.ColorFilter? = null, mode: android.graphics.PorterDuff.Mode = android.graphics.PorterDuff.Mode.SRC_IN) {
            val pp = android.graphics.Paint(paint).apply { xfermode = android.graphics.PorterDuffXfermode(mode); colorFilter = f }
            cv.drawBitmap(b, null, r, pp)
        }
        fun fill(col: Int) = cv.drawPaint(android.graphics.Paint(paint).apply { color = col; xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN) })

        // the user's own picture beats everything else
        if (own != null) {
            val pic = runCatching {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(own, o)
                var k = 1
                while (minOf(o.outWidth, o.outHeight) / (k * 2) >= px) k *= 2
                BitmapFactory.decodeFile(own, BitmapFactory.Options().apply { inSampleSize = k })
            }.getOrNull()
            if (pic != null) {
                val side = minOf(pic.width, pic.height)
                mask()
                cv.drawBitmap(pic, android.graphics.Rect((pic.width - side) / 2, (pic.height - side) / 2, (pic.width + side) / 2, (pic.height + side) / 2), dst,
                    android.graphics.Paint(paint).apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN) })
                return out
            }
        }
        val ink = Color(c.iconInk(p))
        // themed: the app's one-colour glyph on a tonal plate, as Android 13 draws it
        if (c.iconStyle == IconStyle.themed && app.mono != null) {
            val plate = ink.copy(alpha = 0.24f).compositeOver(p.fg.c().copy(alpha = 0.08f).compositeOver(p.bg.c()))
            mask(); fill(plate.toArgbInt())
            into(app.mono, f = android.graphics.PorterDuffColorFilter(lerp(ink, Color.White, 0.2f).toArgbInt(), android.graphics.PorterDuff.Mode.SRC_IN), mode = android.graphics.PorterDuff.Mode.SRC_ATOP)
            return out
        }
        val f = filter(c, p, ink)
        when {
            c.iconShape == IconShape.system -> cv.drawBitmap(app.icon, null, dst, android.graphics.Paint(paint).apply { colorFilter = f })
            app.full != null -> { mask(); into(app.full, f = f) }
            // a legacy icon has no layers to cut: it sits on a plate in the shape
            else -> {
                mask(); fill(0xFFF4F4F4.toInt())
                val i = n * 0.16f
                into(app.icon, android.graphics.RectF(i, i, n - i, n - i), f, android.graphics.PorterDuff.Mode.SRC_ATOP)
            }
        }
        return out
    }
}

private fun Color.toArgbInt() = android.graphics.Color.argb((alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())

private fun tintMatrix(p: dev.hex.strata.Pal, ink: Color, s: Float): android.graphics.ColorMatrix = android.graphics.ColorMatrix(tintValues(p, ink, s))

/** Greyscale luminance scaled into the ink's hue, lifted toward fg so whites stay paper-coloured. */
private fun tintValues(p: dev.hex.strata.Pal, ink: Color, s: Float): FloatArray {
    val fg = p.fg.c()
    val bg = p.bg.c()
    fun ch(c: Color, i: Int) = when (i) { 0 -> c.red; 1 -> c.green; else -> c.blue }
    val m = FloatArray(20)
    for (i in 0..2) {
        val k = ch(ink, i) * 0.85f + ch(fg, i) * 0.25f
        val keep = FloatArray(3).also { it[i] = 1f }
        m[i * 5] = keep[0] * (1 - s) + 0.2126f * k * s
        m[i * 5 + 1] = keep[1] * (1 - s) + 0.7152f * k * s
        m[i * 5 + 2] = keep[2] * (1 - s) + 0.0722f * k * s
        m[i * 5 + 4] = ch(bg, i) * 255 * 0.15f * s
    }
    m[18] = 1f
    return m
}


/**
 * The camera cutout at the top of the screen, in window px, or null. Read off
 * the window's insets when they have arrived, else off the display itself:
 * insets read before the window is laid out carry no cutout, and a hole
 * missed then would stay missed.
 */
fun topCutout(v: android.view.View): android.graphics.Rect? {
    val fromWindow = v.rootWindowInsets?.displayCutout?.boundingRects
    val rects = fromWindow ?: runCatching {
        @Suppress("DEPRECATION")
        val disp = if (android.os.Build.VERSION.SDK_INT >= 30) v.context.display else v.context.getSystemService(android.view.WindowManager::class.java).defaultDisplay
        disp?.cutout?.boundingRects
    }.getOrNull()
    return rects?.filter { it.top < it.height() + 4 }?.minByOrNull { it.top }
}

/**
 * The top of the screen to keep clear: the status bar, or where it is hidden
 * (the lock, the control center over it) the camera cutout, so nothing is laid
 * under the hole or jammed against the edge.
 */
val safeTopInsets: androidx.compose.foundation.layout.WindowInsets
    @androidx.compose.runtime.Composable get() = androidx.compose.foundation.layout.WindowInsets.statusBars
        .union(androidx.compose.foundation.layout.WindowInsets.displayCutout)
        .only(androidx.compose.foundation.layout.WindowInsetsSides.Top)

fun androidx.compose.ui.Modifier.safeTopPadding() = this.then(androidx.compose.ui.Modifier.composed { windowInsetsPadding(safeTopInsets) })

/**
 * A font glyph centred on its ink, not its text box: icon fonts set glyphs off their
 * advance and line box, so a Text in a circle lands visibly off-centre.
 */
@Composable
fun InkGlyph(glyph: String, color: androidx.compose.ui.graphics.Color, size: Dp, modifier: Modifier = Modifier) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val face = remember { ctx.resources.getFont(dev.hex.strata.R.font.mono_regular) }
    val paint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = face } }
    val bounds = remember { android.graphics.Rect() }
    androidx.compose.foundation.Canvas(modifier.size(size)) {
        paint.textSize = this.size.height
        paint.color = color.toArgb()
        paint.getTextBounds(glyph, 0, glyph.length, bounds)
        val x = this.size.width / 2 - bounds.exactCenterX()
        val y = this.size.height / 2 - bounds.exactCenterY()
        drawContext.canvas.nativeCanvas.drawText(glyph, x, y, paint)
    }
}
