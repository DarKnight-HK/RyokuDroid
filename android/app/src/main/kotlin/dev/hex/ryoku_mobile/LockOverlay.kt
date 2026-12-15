package dev.hex.ryoku_mobile

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Bundle
import android.view.WindowManager
import io.flutter.embedding.android.FlutterSurfaceView
import io.flutter.embedding.android.FlutterView
import io.flutter.embedding.engine.FlutterEngine

/**
 * The lockscreen drawn as an accessibility overlay *above* the keyguard
 * instead of an activity that occludes it.
 *
 * Why: SystemUI stops listening for fingerprint (and face) while the keyguard
 * is occluded and the screen is on, so a showWhenLocked activity made the
 * sensor dead after a power press or double tap. Over an overlay the keyguard
 * stays the real, visible keyguard underneath and keeps every biometric live;
 * USER_PRESENT then takes the overlay down the instant it unlocks.
 *
 * It is attached at screen off, so the first frame is already drawn by the
 * time the panel lights up: no blank frame, no decode on wake.
 */
object LockOverlay {
    private val host = EngineOverlay("RyokuLock", transparent = false, focusable = false)
    val showing get() = host.showing

    /** Notification the user tapped on the lock, opened once unlocked. */
    @Volatile var pendingOpen: String? = null

    fun openPending() {
        val k = pendingOpen ?: return
        pendingOpen = null
        Natives.main.postDelayed({ NotifService.open(k) }, 150) // after the keyguard has gone
    }

    fun show(svc: BarService, e: FlutterEngine) {
        if (host.show(svc, e)) RyokuApp.lockChannel?.invokeMethod("shown", null)
        // Raised at screen off, or already up when the screen went off on the lock
        // itself (never hidden in between): tell it the screen sleeps, so it stops
        // its sensors and timers and shuts its quick panel. "wake" starts them again.
        if (!svc.getSystemService(android.os.PowerManager::class.java).isInteractive)
            RyokuApp.lockChannel?.invokeMethod("sleep", null)
    }

    fun hide(ctx: Context) = host.hide(ctx)

    /** Swipe up finished on the overlay. */
    fun unlock(ctx: Context) {
        val km = ctx.getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked) return hide(ctx)
        // PIN/pattern (or a swipe keyguard): the system bouncer has to come up,
        // and it can only be asked for by a visible activity. The overlay stays
        // until the bouncer is on screen, then gets out of its way.
        Natives.start(ctx, Intent(ctx, UnlockActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
        ))
    }
}

/**
 * A cached Flutter engine drawn in an accessibility overlay window: above
 * apps, the keyguard and the stock notification shade. Used by the lock and
 * the control center.
 */
class EngineOverlay(
    private val name: String,
    private val transparent: Boolean,
    private val focusable: Boolean,
    private val onBack: (() -> Unit)? = null,
    /** Park the window (invisible, untouchable) instead of removing it: the next show is instant. */
    private val keep: Boolean = false,
) {
    private var view: FlutterView? = null
    private var engine: FlutterEngine? = null
    private var parked = false
    val showing get() = view != null && !parked

    /** True when newly shown. */
    fun show(svc: android.accessibilityservice.AccessibilityService, e: FlutterEngine): Boolean {
        view?.let { v ->
            if (!parked) return false
            parked = false
            val lp = v.layoutParams as WindowManager.LayoutParams
            lp.alpha = 1f
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            try { svc.getSystemService(WindowManager::class.java).updateViewLayout(v, lp) } catch (_: Exception) {}
            e.lifecycleChannel.appIsResumed()
            return true
        }
        val wm = svc.getSystemService(WindowManager::class.java)
        val v = object : FlutterView(svc, FlutterSurfaceView(svc, transparent)) {
            override fun dispatchKeyEvent(ev: android.view.KeyEvent): Boolean {
                if (ev.keyCode == android.view.KeyEvent.KEYCODE_BACK && onBack != null) {
                    if (ev.action == android.view.KeyEvent.ACTION_UP) onBack.invoke()
                    return true
                }
                return super.dispatchKeyEvent(ev)
            }
        }
        var flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!focusable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            if (transparent) PixelFormat.TRANSLUCENT else PixelFormat.OPAQUE,
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
            windowAnimations = 0
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            title = name
        }
        try { wm.addView(v, lp) } catch (ex: Exception) { android.util.Log.w(name, "overlay refused", ex); return false }
        v.attachToFlutterEngine(e)
        e.lifecycleChannel.appIsResumed()
        view = v
        engine = e
        return true
    }

    /** Take or give back input focus (keyboard, back key) without re-adding the window. */
    fun focus(ctx: Context, on: Boolean) {
        val v = view ?: return
        if (parked) return
        val lp = v.layoutParams as WindowManager.LayoutParams
        lp.flags = if (on) lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            else lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        try { ctx.getSystemService(WindowManager::class.java).updateViewLayout(v, lp) } catch (_: Exception) {}
    }

    fun hide(ctx: Context) {
        val v = view ?: return
        if (keep) {
            if (parked) return
            parked = true
            val lp = v.layoutParams as WindowManager.LayoutParams
            lp.alpha = 0f
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            try { ctx.getSystemService(WindowManager::class.java).updateViewLayout(v, lp) } catch (_: Exception) {}
            engine?.lifecycleChannel?.appIsPaused()
            return
        }
        view = null
        engine?.lifecycleChannel?.appIsPaused()
        v.detachFromFlutterEngine()
        try { ctx.getSystemService(WindowManager::class.java).removeViewImmediate(v) } catch (_: Exception) {}
        engine = null
    }
}

/** Invisible, exists only to raise the system bouncer for the overlay lock. */
class UnlockActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        window.setWindowAnimations(0)
    }

    private var asked = false

    // Ask once our occlude transition has settled (focus): asking in onCreate
    // races it, and SystemUI cancels the bouncer for the occlusion.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || asked) return
        asked = true
        LockOverlay.hide(this) // the bouncer draws under accessibility overlays
        getSystemService(KeyguardManager::class.java).requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { quit(); LockOverlay.openPending() }
            override fun onDismissCancelled() = back()
            override fun onDismissError() = back()
        })
    }

    /** Back on the PIN pad: the Ryoku lock comes straight back, reset. */
    private fun back() {
        LockOverlay.pendingOpen = null
        quit()
        BarService.instance?.let { s -> RyokuApp.lockEngine()?.let { LockOverlay.show(s, it) } }
        RyokuApp.lockChannel?.invokeMethod("reset", null)
    }

    private fun quit() {
        finish()
        if (android.os.Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        else @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}
