package dev.hex.strata.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import dev.hex.strata.Cfg
import dev.hex.strata.Parallax
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** Where an image comes from: a file, or a bundled asset. */
private data class Src(val file: String?, val asset: String?)

private fun open(ctx: Context, s: Src) =
    if (s.file != null) File(s.file).inputStream() else ctx.assets.open(s.asset!!)

/**
 * Decode at about the size it is drawn, never at the file's: a 4K wallpaper
 * would otherwise hold 33 MB of texture. [w]×[h] is the screen area it covers.
 */
private fun decode(ctx: Context, s: Src, w: Int, h: Int): ImageBitmap? = runCatching {
    val probe = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open(ctx, s).use { BitmapFactory.decodeStream(it, null, probe) }
    // cover fit: the side that limits is the one that fills
    val k = maxOf(w.toFloat() / probe.outWidth, h.toFloat() / probe.outHeight)
    // largest power-of-two step that still decodes at least the drawn size
    val need = k // drawn px per source px
    var sample = 1
    while (need * sample * 2 <= 1f) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
    open(ctx, s).use { BitmapFactory.decodeStream(it, null, opts) }?.asImageBitmap()
}.getOrNull()

@Composable
private fun rememberImage(s: Src?, w: Int, h: Int): State<ImageBitmap?> {
    val ctx = LocalContext.current
    return produceState<ImageBitmap?>(null, s, w, h) {
        value = if (s == null || w == 0) null else withContext(Dispatchers.IO) { decode(ctx, s, w, h) }
    }
}

private fun wallSrc(c: Cfg) = if (c.wall == null) Src(null, "wall/wall.jpg") else Src(c.wall, null)

private fun subjectSrc(c: Cfg): Src? = when {
    c.subject != null && File(c.subject).exists() -> Src(c.subject, null)
    c.bundled -> Src(null, "wall/subject.png")
    else -> null
}

private fun blurSrc(c: Cfg): Src = when {
    c.blur != null && File(c.blur).exists() -> Src(c.blur, null)
    c.bundled -> Src(null, "wall/blur.jpg")
    else -> wallSrc(c)
}

/** Cover fit at (wallX, wallY), then scaled by [k] about the centre. Wall, cutout and blur share it, so they line up. */
private fun DrawScope.cover(img: ImageBitmap, c: Cfg, k: Float, q: FilterQuality = FilterQuality.Low) {
    val sw = size.width
    val sh = size.height
    val aspect = img.width.toFloat() / img.height
    val dh = if (sw / sh > aspect) sw / aspect else sh
    val dw = dh * aspect
    val x = (sw - dw) * (c.wallX.toFloat() + 1) / 2
    val y = (sh - dh) * (c.wallY.toFloat() + 1) / 2
    // scale about the centre
    val l = sw / 2 + (x - sw / 2) * k
    val t = sh / 2 + (y - sh / 2) * k
    drawImage(
        img,
        dstOffset = IntOffset(l.roundToInt(), t.roundToInt()),
        dstSize = IntSize((dw * k).roundToInt(), (dh * k).roundToInt()),
        filterQuality = q,
    )
}

/**
 * wallpaper → [middle] → subject cutout, with parallax between them.
 * [veil] 0..1 crossfades to the pre-blurred copy: it looks like a blur but
 * costs one small texture instead of a live filter. [drift] is the extra
 * sideways slide while the workspaces move, in px.
 */
@Composable
fun DepthScene(
    cfg: Cfg,
    modifier: Modifier = Modifier,
    veil: () -> Float = { 0f },
    drift: () -> Float = { 0f },
    depth: Boolean = true,
    middleInFront: Boolean = false,
    middle: (@Composable () -> Unit)? = null,
) {
    BoxWithConstraints(modifier.fillMaxSize().background(cfg.pal.bg.c())) {
        val d = LocalDensity.current
        val wPx = constraints.maxWidth
        val hPx = constraints.maxHeight
        val strength = cfg.parallax.toFloat()
        val wDp = wPx / d.density
        // overscan from the worst case: tilt (22 dp × strength) plus workspace drift, with slack
        val over = 1 + 2 * (22 * strength + 0.025f * wDp + 6) / wDp
        val k = over * cfg.wallZoom.toFloat()
        val dw = (wPx * k).roundToInt()
        val dh = (hPx * k).roundToInt()

        val wall by rememberImage(wallSrc(cfg), dw, dh)
        val subj by rememberImage(if (depth && cfg.depth) subjectSrc(cfg) else null, dw, dh)
        val blur by rememberImage(blurSrc(cfg), wPx / 8, hPx / 8)
        val tilt by Parallax.tilt.collectAsState()

        // a tilt frame only moves layers: state is read in the layer block, never in composition
        fun Modifier.moving(units: Float) = graphicsLayer {
            translationX = (tilt.x * units * strength) * density + drift()
            translationY = tilt.y * units * 0.7f * strength * density
        }

        Canvas(Modifier.fillMaxSize().moving(22f)) { wall?.let { cover(it, cfg, k, FilterQuality.Medium) } }
        if (middle != null && !middleInFront) Box(Modifier.fillMaxSize().moving(-14f)) { middle() }
        subj?.let { s -> Canvas(Modifier.fillMaxSize().moving(22f)) { cover(s, cfg, k) } }
        if (middle != null && middleInFront) Box(Modifier.fillMaxSize().moving(-14f)) { middle() }
        Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = veil(); translationX = drift() }) {
            if (veil() <= 0f) return@Canvas
            blur?.let { cover(it, cfg, k, FilterQuality.Medium) }
            drawRect(cfg.pal.bg.c().copy(alpha = 0.55f))
        }
    }
}

