package dev.hex.strata.ui

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asAndroidBitmap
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.geometry.Offset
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

/** A cutout cropped to its opaque pixels; [l],[t],[r],[b] are where that crop sat, as fractions of the full image. */
private class Trimmed(val img: ImageBitmap, val fw: Int, val fh: Int, val l: Float, val t: Float, val r: Float, val b: Float)

private fun trim(img: ImageBitmap): Trimmed {
    val bm = img.asAndroidBitmap()
    val w = bm.width; val h = bm.height
    val px = IntArray(w * h).also { bm.getPixels(it, 0, w, 0, 0, w, h) }
    var x0 = w; var y0 = h; var x1 = -1; var y1 = -1
    for (y in 0 until h) { val row = y * w; for (x in 0 until w) if (px[row + x] ushr 24 > 8) { if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y } }
    if (x1 < 0) return Trimmed(img, w, h, 0f, 0f, 1f, 1f)
    val cut = android.graphics.Bitmap.createBitmap(bm, x0, y0, x1 - x0 + 1, y1 - y0 + 1).also { it.prepareToDraw() }
    return Trimmed(cut.asImageBitmap(), w, h, x0.toFloat() / w, y0.toFloat() / h, (x1 + 1f) / w, (y1 + 1f) / h)
}

/** [cover], but only the trimmed part, placed where it sat in the full image. */
private fun DrawScope.coverPart(s: Trimmed, c: Cfg, k: Float) {
    val sw = size.width
    val sh = size.height
    val aspect = s.fw.toFloat() / s.fh
    val dh = if (sw / sh > aspect) sw / aspect else sh
    val dw = dh * aspect
    val x = (sw - dw) * (c.wallX.toFloat() + 1) / 2
    val y = (sh - dh) * (c.wallY.toFloat() + 1) / 2
    val l = sw / 2 + (x - sw / 2) * k
    val t = sh / 2 + (y - sh / 2) * k
    val W = dw * k; val H = dh * k
    val L = l + W * s.l; val T = t + H * s.t
    drawImage(
        s.img,
        dstOffset = IntOffset(L.roundToInt(), T.roundToInt()),
        dstSize = IntSize((W * (s.r - s.l)).roundToInt(), (H * (s.b - s.t)).roundToInt()),
        filterQuality = FilterQuality.Low,
    )
}

/** Cover fit at (wallX, wallY), then scaled by [k] about the centre. Wall, cutout and blur share it, so they line up. */
private fun DrawScope.drawCoverAlpha(img: ImageBitmap, c: Cfg, k: Float, a: Float) = cover(img, c, k, FilterQuality.Low, a)

private fun DrawScope.cover(img: ImageBitmap, c: Cfg, k: Float, q: FilterQuality = FilterQuality.Low, a: Float = 1f) {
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
        alpha = a,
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
    /**
     * Panels that slide in as sheets: x the part covered from the top, y from the bottom (0..1).
     * Given, the veil is an opaque frosted sheet riding with the panel edge and the scene is
     * clipped to the band still showing, so each pixel is filled about once, not five times.
     */
    sheets: (() -> Offset)? = null,
    depth: Boolean = true,
    middleInFront: Boolean = false,
    middle: (@Composable () -> Unit)? = null,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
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
        val subjFull by rememberImage(if (depth && cfg.depth) subjectSrc(cfg) else null, dw, dh)
        // the cutout trimmed to its subject: transparent margins would still be blended, pixel by pixel, every frame
        val subj by produceState<Trimmed?>(null, subjFull) { value = subjFull?.let { withContext(Dispatchers.Default) { trim(it) } } }
        // at the file's own 540px: a 135px texture stretched 8× showed a faint pixel grid through the frost
        val blur by rememberImage(blurSrc(cfg), wPx / 2, hPx / 2)
        // the backdrop with its tint baked in, once: one small opaque draw per frame instead of a stretched image plus a blended rect
        val bg = cfg.pal.bg
        val veilArt = androidx.compose.runtime.remember(blur, bg) {
            blur?.let { b ->
                val out = android.graphics.Bitmap.createBitmap(b.width, b.height, android.graphics.Bitmap.Config.ARGB_8888)
                val cv = android.graphics.Canvas(out)
                cv.drawBitmap(b.asAndroidBitmap(), 0f, 0f, null)
                cv.drawColor(androidx.compose.ui.graphics.Color(bg).copy(alpha = 0.55f).toArgb())
                out.prepareToDraw()
                out.asImageBitmap()
            }
        }
        val tilt by Parallax.tilt.collectAsState()

        // a tilt frame only moves layers: state is read in the layer block, never in composition
        fun Modifier.moving(units: Float) = graphicsLayer {
            // fully under the opaque backdrop (drawer or panel open): skip the layer outright
            alpha = if (veil() >= 1f) 0f else 1f
            translationX = (tilt.x * units * strength) * density + drift()
            translationY = tilt.y * units * 0.7f * strength * density
        }

        fun Modifier.band() = if (sheets == null) this else drawWithContent {
            val c = sheets()
            val t = size.height * c.x
            val b = size.height * (1 - c.y)
            if (b <= t) return@drawWithContent
            if (t <= 0f && b >= size.height) drawContent() else clipRect(top = t, bottom = b) { this@drawWithContent.drawContent() }
        }

        // the wallpaper is opaque: once it's in, the plain fill under it is skipped
        if (wall == null) Box(Modifier.fillMaxSize().background(cfg.pal.bg.c()))
        Canvas(Modifier.fillMaxSize().band().moving(22f)) { wall?.let { cover(it, cfg, k) } }
        if (middle != null && !middleInFront) Box(Modifier.fillMaxSize().band().moving(-14f)) { middle() }
        subj?.let { s -> Canvas(Modifier.fillMaxSize().band().moving(22f)) { coverPart(s, cfg, k) } }
        if (middle != null && middleInFront) Box(Modifier.fillMaxSize().band().moving(-14f)) { middle() }
        // alpha goes into the paint, not a layer: a faded layer would cost a full-screen offscreen pass every frame
        // a sheet's frost stays put: drifting it with the workspaces bared a black edge as wide as the drift
        Canvas(Modifier.fillMaxSize().graphicsLayer { translationX = if (sheets != null) 0f else drift() }) {
            val art = veilArt
            if (sheets != null) {
                if (art == null) return@Canvas
                val c = sheets()
                val t = size.height * c.x
                val b = size.height * (1 - c.y)
                if (t > 0f) clipRect(bottom = minOf(t, size.height)) { drawCoverAlpha(art, cfg, k, 1f) }
                if (b < size.height) clipRect(top = maxOf(b, t, 0f)) { drawCoverAlpha(art, cfg, k, 1f) }
                return@Canvas
            }
            val a = veil()
            if (a <= 0f) return@Canvas
            art?.let { drawCoverAlpha(it, cfg, k, a) }
        }
    }
}

