package dev.hex.strata

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.hypot

/**
 * Phone tilt for the depth layers, -1..1 on each axis.
 *
 * Game rate (50 Hz) while the phone moves; lying still for ~1.5 s it drops to
 * 5 Hz until picked up again. Readers apply it in a graphics layer, so a tilt
 * re-offsets textures and never recomposes or redraws anything.
 */
object Parallax {
    private val _tilt = MutableStateFlow(Offset.Zero)
    val tilt: StateFlow<Offset> = _tilt

    private var sm: SensorManager? = null
    private var users = 0 // screens showing the scene right now (home, the lock)
    private val holds = mutableSetOf<Any>() // things covering the scene right now
    private var registered = false
    private var fast = true
    private var still = 0
    private var last = Offset.Zero
    private var smooth = Offset.Zero

    @Synchronized fun start(ctx: Context) {
        sm = sm ?: ctx.getSystemService(SensorManager::class.java)
        users++
        apply()
    }

    @Synchronized fun stop() {
        if (users > 0) users--
        apply()
    }

    /** A page or panel covering the whole scene: no sensor until it is gone. */
    @Synchronized fun hold(who: Any, covered: Boolean) {
        if (if (covered) holds.add(who) else holds.remove(who)) apply()
    }

    /** Strength changed in settings. */
    @Synchronized fun apply() {
        val run = users > 0 && holds.isEmpty() && Store.cfg.value.parallax > 0
        if (!run) unregister() else listen(fast = true)
    }

    @Synchronized private fun unregister() {
        if (registered) sm?.unregisterListener(listener)
        registered = false
    }

    @Synchronized private fun listen(fast: Boolean) {
        if (registered && this.fast == fast) return
        unregister()
        this.fast = fast
        still = 0
        val s = sm ?: return
        val acc = s.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        registered = s.registerListener(listener, acc, if (fast) SensorManager.SENSOR_DELAY_GAME else SensorManager.SENSOR_DELAY_NORMAL, sensorH)
    }

    // samples arrive on their own thread: 50 a second must not queue behind a frame on the main one
    private val sensorH by lazy { android.os.Handler(android.os.HandlerThread("strata-tilt").apply { start() }.looper) }

    private val listener = object : SensorEventListener {
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        override fun onSensorChanged(e: SensorEvent) {
            val raw = Offset((-e.values[0] / 4).coerceIn(-1f, 1f), ((e.values[1] - 6) / 4).coerceIn(-1f, 1f))
            // against where it came to rest: noise jitters sample to sample but never drifts this far
            val moved = hypot(raw.x - last.x, raw.y - last.y) > 0.05f
            if (moved) last = raw
            if (!fast) {
                if (moved) listen(fast = true)
                return
            }
            still = if (moved) 0 else still + 1
            if (still > 75) {
                listen(fast = false)
                return
            }
            smooth = lerp(smooth, raw, 0.45f)
            val cur = _tilt.value
            val next = lerp(cur, smooth, 0.25f)
            val px = 22 * Store.cfg.value.parallax
            if (hypot(next.x - cur.x, next.y - cur.y) * px < 0.33) return
            _tilt.value = next
        }
    }

    private fun lerp(a: Offset, b: Offset, t: Float) = Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
}
