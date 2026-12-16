package dev.hex.strata.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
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
    val shape: Shape = when (c.iconShape) {
        IconShape.circle, IconShape.system -> CircleShape
        IconShape.squircle -> Squircle
        IconShape.rounded -> RoundedCornerShape(percent = 24)
        IconShape.square -> RoundedCornerShape(percent = 6)
    }
    val m = modifier.size(s)

    // the user's own picture beats everything else
    val own = c.iconImage(app.pkg)?.let { remember(it) { runCatching { BitmapFactory.decodeFile(it)?.asImageBitmap() }.getOrNull() } }
    if (own != null) {
        Image(own, app.label, m.clip(shape), contentScale = ContentScale.Crop)
        return
    }
    val ink = c.iconInk(p).c()
    // themed: the app's one-colour glyph on a tonal plate, as Android 13 draws it
    if (c.iconStyle == IconStyle.themed && app.mono != null) {
        val plate = ink.copy(alpha = 0.24f).compositeOver(p.fg.c().copy(alpha = 0.08f).compositeOver(p.bg.c()))
        Image(
            app.mono.asImageBitmap(), app.label, m.clip(shape).background(plate),
            colorFilter = ColorFilter.tint(lerp(ink, Color.White, 0.2f), BlendMode.SrcIn),
        )
        return
    }
    val filter = when (c.iconStyle) {
        IconStyle.original -> null
        IconStyle.grey -> ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
        else -> tint(p, ink, if (c.iconTint <= 0) 1f else c.iconTint.toFloat())
    }
    when {
        c.iconShape == IconShape.system -> Image(app.icon.asImageBitmap(), app.label, m, colorFilter = filter)
        app.full != null -> Image(app.full.asImageBitmap(), app.label, m.clip(shape), colorFilter = filter)
        // a legacy icon has no layers to cut: it sits on a plate in the shape
        else -> Box(m.clip(shape).background(Color(0xFFF4F4F4)).padding(s * 0.16f)) {
            Image(app.icon.asImageBitmap(), app.label, Modifier.fillMaxSize(), colorFilter = filter)
        }
    }
}

/** A continuous-corner square, like the system's squircle mask. */
private val Squircle = GenericShape { sz, _ ->
    val w = sz.width
    val h = sz.height
    val k = 0.04f // control points near the corners: squarer than a circle, rounder than a rect
    moveTo(w / 2, 0f)
    cubicTo(w * (1 - k), 0f, w, h * k, w, h / 2)
    cubicTo(w, h * (1 - k), w * (1 - k), h, w / 2, h)
    cubicTo(w * k, h, 0f, h * (1 - k), 0f, h / 2)
    cubicTo(0f, h * k, w * k, 0f, w / 2, 0f)
    close()
}

/** Greyscale luminance scaled into the ink's hue, lifted toward fg so whites stay paper-coloured. */
private fun tint(p: dev.hex.strata.Pal, ink: Color, s: Float): ColorFilter {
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
    return ColorFilter.colorMatrix(ColorMatrix(m))
}
