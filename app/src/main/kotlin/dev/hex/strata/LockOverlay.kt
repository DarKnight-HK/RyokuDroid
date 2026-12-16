package dev.hex.strata

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import dev.hex.strata.ui.LockHost
import dev.hex.strata.ui.LockScreen
import dev.hex.strata.ui.LockSignal
import dev.hex.strata.ui.StrataTheme

/**
 * The lock drawn as an accessibility overlay *above* the keyguard instead of
 * an activity that occludes it.
 *
 * Why: SystemUI stops listening for fingerprint (and face) while the keyguard
 * is occluded and the screen is on, so a showWhenLocked activity left the
 * sensor dead. Over an overlay the keyguard stays the real one underneath and
 * keeps every biometric live; USER_PRESENT takes the overlay down the instant
 * it unlocks.
 *
 * It is raised at screen off, so its first frame is drawn before the panel
 * lights up.
 */
object LockOverlay : LockHost {
    private val host = ComposeOverlay("StrataLock", transparent = false, focusable = false)
    private val main = Handler(Looper.getMainLooper())
    private lateinit var app: Context
    val showing get() = host.showing

    /** Clock, sensors and notifications run only while the lock is up and lit. */
    private var awake = false

    /** What the user asked for on the lock that needs it unlocked first: open a notification, press a guarded action. */
    var pendingOpen: (() -> Unit)? = null

    fun show(svc: Context) {
        app = svc.applicationContext
        if (host.show(svc) { StrataTheme { LockScreen(this) } }) LockSignal.reset++
        // raised at screen off, or still up when the screen went off on it
        if (svc.getSystemService(PowerManager::class.java).isInteractive) wake() else rest(true)
    }

    /** Screen on with the lock up: start the clock, tilt and notifications. */
    /** When the screen last came on: the taps that woke it (double tap to wake) must not put it back to sleep. */
    @Volatile var wokeAt = 0L

    fun wake() {
        if (!showing || awake) return
        awake = true
        dev.hex.strata.ui.LockSignal.woke++
        wokeAt = System.currentTimeMillis()
        Sys.start(app)
        Parallax.start(app)
        Notifs.watch(true)
    }

    /** Screen off: stop them, and never wake to an open panel. */
    fun rest(reset: Boolean = false) {
        if (reset) LockSignal.reset++
        if (!awake) return
        awake = false
        Sys.stop()
        Parallax.stop()
        Notifs.watch(false)
    }

    fun hide(ctx: Context) {
        rest()
        host.focus(ctx, false)
        host.hide(ctx)
    }

    fun openPending() {
        val k = pendingOpen ?: return
        pendingOpen = null
        main.postDelayed(k, 150) // after the keyguard has gone
    }

    /** Swipe up finished on the overlay. */
    override fun unlock() {
        val km = app.getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked) { hide(app); openPending(); return }
        // PIN/pattern (or a swipe keyguard): the system bouncer has to come up,
        // and only a visible activity may ask for it. The overlay stays until
        // the bouncer is on screen, then gets out of its way.
        app.startActivity(
            Intent(app, UnlockActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS,
            ),
        )
    }

    override fun unlockThen(run: () -> Unit) {
        pendingOpen = run
        unlock()
    }

    /** The reply field needs the keyboard; the lock is otherwise never focusable. */
    override fun focus(on: Boolean) = host.focus(app, on)

    override fun sleep() { if (System.currentTimeMillis() - wokeAt > 1500) BarService.instance?.action("lock") }
    override fun close() {}
    override fun preview() {}
    override fun walls() {}
}

/** Invisible, exists only to raise the system bouncer for the overlay lock. */
class UnlockActivity : Activity() {
    private var asked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        window.setWindowAnimations(0)
    }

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

    /** Back on the PIN pad: the Strata lock comes straight back, reset. */
    private fun back() {
        LockOverlay.pendingOpen = null
        quit()
        BarService.instance?.let { LockOverlay.show(it) }
        LockSignal.reset++
    }

    private fun quit() {
        finish()
        overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
    }
}
