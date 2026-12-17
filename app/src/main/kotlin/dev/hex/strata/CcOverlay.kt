package dev.hex.strata

import androidx.compose.ui.graphics.drawscope.clipRect
import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import dev.hex.strata.ui.ControlCenter
import dev.hex.strata.ui.StrataTheme
import dev.hex.strata.ui.c
import dev.hex.strata.ui.noRippleClick
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * The control center over other apps: drawn in an accessibility overlay, so it
 * sits above the app *and* the stock shade. The window is parked between uses
 * so the next pull opens on the finger's first frame. The bar drives it.
 */
object CcOverlay {
    sealed interface Ev
    data class Open(val follow: Boolean) : Ev
    data class Drag(val dy: Float) : Ev
    data class End(val v: Float) : Ev
    data object Close : Ev

    private val events = Channel<Ev>(Channel.UNLIMITED)
    private val host = ComposeOverlay("StrataCc", transparent = true, focusable = false, keep = true, onBack = { send(Close) })
    val showing get() = host.showing

    fun send(e: Ev) { events.trySend(e) }

    fun open(svc: Context, follow: Boolean): Boolean {
        primed = false
        host.show(svc) { StrataTheme { Panel() } }
        if (!host.showing) return false
        send(Open(follow))
        // focus (for back) is taken once it's all the way open: taken on the first frame, the app
        // under it lost focus mid-pull and the system bars animated back over it, re-laying out
        // that whole window on every frame of the pull
        return true
    }

    fun focus(c: Context, on: Boolean) = host.focus(c, on)

    /** The service is going: the parked window goes with it, so a new service builds a new one. */
    fun destroy(c: Context) { primed = false; host.destroy(c); Parallax.hold("cc", false) }

    /**
     * A finger came down on the bar: wake the parked window now, closed (it draws nothing at 0), so the
     * system's window update is done before the finger has moved and the pull's first frame doesn't wait
     * on it. [cancel] parks it again when the touch ends without opening anything.
     */
    private var primed = false
    fun prime(svc: Context) {
        if (host.showing) return
        host.show(svc) { StrataTheme { Panel() } }
        primed = host.showing
    }
    fun cancel(svc: Context) {
        if (!primed) return
        primed = false
        if (host.showing) host.hide(svc)
    }

    /** Instantly, no animation: an app or the stock shade is opening. */
    fun hide(c: Context) {
        if (!host.showing) return
        primed = false
        host.hide(c)
        Parallax.hold("cc", false)
        BarService.instance?.closed()
    }

    @Composable
    private fun Panel() {
        val cfg by Store.cfg.collectAsState()
        val p = cfg.pal
        val a = remember { Animatable(0f) }
        val scope = rememberCoroutineScope()
        val haptic = LocalHapticFeedback.current
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val h = constraints.maxHeight.toFloat()
            fun to(t: Float, v: Float = 0f) = scope.launch {
                a.animateTo(t, spring(Spring.DampingRatioNoBouncy, 520f), v / h)
                if (t == 0f) BarService.instance?.let { hide(it) }
            }
            fun close() = to(0f)
            // home's tilt redraws under a panel that covers it whole: held while it's all the way down
            LaunchedEffect(Unit) {
                androidx.compose.runtime.snapshotFlow { a.value >= 1f }.collect { full ->
                    Parallax.hold("cc", full)
                    if (full) BarService.instance?.let { focus(it, true) } // back must reach the panel, not the app under it
                }
            }
            LaunchedEffect(Unit) {
                for (e in events) when (e) {
                    is Open -> { a.snapTo(0f); if (!e.follow) to(1f) }
                    is Drag -> a.snapTo((a.value + e.dy * 1.4f / h).coerceIn(0f, 1f))
                    is End -> if (e.v > 300 || (e.v >= -300 && a.value > 0.3f)) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); to(1f, e.v) } else close()
                    Close -> close()
                }
            }
            // opaque early, so the stock shade collapsing underneath never shows through
            // the blurred wallpaper with its tint baked in, like home's own panel; plain ground until it loads
            val backdrop by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, cfg.blur, cfg.pal.bg, cfg.bundled) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { backdrop(cfg.blur, cfg.bundled, cfg.pal.bg) }
            }
            // a frosted sheet riding with the panel's edge: the app shows below it until it's all the way
            // down, and each pixel is filled once instead of a fill, a picture and a fade over the screen
            val bgc = p.bg.c()
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize().noRippleClick { close() }) {
                val edge = size.height * a.value
                if (edge <= 0f) return@Canvas
                clipRect(bottom = edge) {
                    val img = backdrop
                    if (img == null) drawRect(bgc)
                    else {
                        // cover-crop, like ContentScale.Crop
                        val k = maxOf(size.width / img.width, size.height / img.height)
                        val w = img.width * k; val hh = img.height * k
                        drawImage(img, dstOffset = androidx.compose.ui.unit.IntOffset(((size.width - w) / 2).toInt(), ((size.height - hh) / 2).toInt()),
                            dstSize = androidx.compose.ui.unit.IntSize(w.toInt() + 1, hh.toInt() + 1), filterQuality = androidx.compose.ui.graphics.FilterQuality.Low)
                    }
                }
            }
            // built once and kept while the window is parked: a pull never waits for a first composition
            val open by remember { derivedStateOf { a.value > 0f } }
            Box(Modifier.fillMaxSize().graphicsLayer { translationY = -(1 - a.value) * size.height }) {
                ControlCenter(
                    onDrag = { dy -> scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { a.snapTo((a.value + dy / h).coerceIn(0f, 1f)) } },
                    // a sixth of the way, or any upward flick, puts it away
                    onDragEnd = { v -> if (v < -250 || (v <= 300 && a.value < 0.85f)) close() else to(1f, v) },
                    onClose = { close() },
                    open = open,
                )
            }
        }
    }

    private fun backdrop(path: String?, bundled: Boolean, bg: Int): androidx.compose.ui.graphics.ImageBitmap? = runCatching {
        // already blurred: a quarter-width decode upscales to the same picture for a sixteenth of the memory,
        // decoded mutable so the tint is drawn into it in place, no second full-size copy
        fun open(): java.io.InputStream? = when {
            path != null && java.io.File(path).exists() -> java.io.File(path).inputStream()
            bundled -> BarService.instance?.assets?.open("wall/blur.jpg")
            else -> null
        }
        val probe = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { android.graphics.BitmapFactory.decodeStream(it, null, probe) } ?: return null
        var sample = 1
        while (probe.outWidth / (sample * 2) >= 300) sample *= 2
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample; inMutable = true; inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888 }
        val out = open()?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) } ?: return null
        android.graphics.Canvas(out).drawColor(androidx.compose.ui.graphics.Color(bg).copy(alpha = 0.55f).toArgb())
        out.prepareToDraw()
        out.asImageBitmap()
    }.getOrNull()
}
