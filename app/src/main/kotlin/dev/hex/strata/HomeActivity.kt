package dev.hex.strata

import android.app.ActivityOptions
import android.content.Intent
import android.os.Bundle
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.geometry.Rect
import dev.hex.strata.ui.Home
import dev.hex.strata.ui.HomeHost
import dev.hex.strata.ui.HomeKey
import dev.hex.strata.ui.StrataTheme
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class HomeActivity : ComponentActivity(), HomeHost {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        // ryoku draws its own status bar; gesture navigation stays live
        window.insetsController?.let {
            it.hide(WindowInsets.Type.statusBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        // back on home goes nowhere: it closes what is open
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = HomeKey.handler()
        })
        // home paints every pixel itself: a window background under it would be one more full-screen fill per frame
        window.setBackgroundDrawable(null)
        setContent { StrataTheme { Home(this) } }
        if (savedInstanceState == null && !getSharedPreferences("strata", 0).getBoolean("setupSeen", false))
            startActivity(Intent(this, SettingsActivity::class.java).putExtra("firstRun", true))
        // grids measured once per wallpaper: brightness for ink, coverage for depth
        lifecycleScope.launch { Store.migrateLum(); Store.migrateDepth() }
    }

    // home pressed while home is in front
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // debug builds: raise the overlay lock without the screen going off (adb testing)
        // debug builds: set the lock clock face and raise the lock, to screenshot each face
        intent.getStringExtra("debugClock")?.takeIf { BuildConfig.HOOKS }?.let { name ->
            ClockStyle.entries.firstOrNull { it.name == name }?.let { s -> kotlinx.coroutines.runBlocking { Store.set(Store.cfg.value.copy(lockClockStyle = s)) } }
            BarService.instance?.let { LockOverlay.show(it) }
            return
        }
        if (intent.getBooleanExtra("debugLive", false) && BuildConfig.HOOKS) Notifs.debugLive()
        // debug builds: what the control center's SIM lines are made of, to logcat
        if (intent.getBooleanExtra("debugNet", false) && BuildConfig.HOOKS) Thread { android.util.Log.i("strata", "net ${Cell.sims(this)}") }.start()
        if (intent.getBooleanExtra("debugLock", false) && BuildConfig.HOOKS) {
            BarService.instance?.let { LockOverlay.show(it) }
            return
        }
        intent.getStringExtra("debugSettings")?.takeIf { BuildConfig.HOOKS }?.let {
            val i = Intent(this, SettingsActivity::class.java)
            if (it in setOf("walls", "crop", "setup")) i.putExtra("sub", it) else i.putExtra("page", it.ifEmpty { null })
            startActivity(i)
            return
        }
        if (Intent.ACTION_MAIN == intent.action) HomeKey.handler()
    }

    override fun onResume() { super.onResume(); front = this }
    override fun onPause() { super.onPause(); if (front === this) front = null }

    /** The stock shade was pulled over home and put away: home shows its own panel. */
    fun pullCc() = HomeKey.cc()

    override fun onStart() {
        super.onStart()
        Sys.start(this)
        Parallax.start(this)
    }

    override fun onStop() {
        super.onStop()
        Store.flush()
        Sys.stop()
        Parallax.stop() // no sensor, no timers while another app is up
    }

    /** The system's own app-open motion: the window grows out of the tapped icon. */
    override fun vault() = startActivity(Intent(this, VaultActivity::class.java))

    override fun launch(app: App, from: Rect?) {
        val i = packageManager.getLaunchIntentForPackage(app.pkg) ?: return
        val opts = from?.let {
            ActivityOptions.makeClipRevealAnimation(
                window.decorView, it.left.toInt(), it.top.toInt(),
                it.width.toInt().coerceAtLeast(1), it.height.toInt().coerceAtLeast(1),
            ).toBundle()
        }
        startActivity(i, opts)
    }

    companion object {
        /** Home while it is in front: the bar hands its panel pulls to it. */
        @Volatile var front: HomeActivity? = null
    }

    /** Screen off: only the bar's accessibility service may do it. */
    override fun lock() { BarService.instance?.action("lock") }

    override fun editLock() = LockActivity.open(this, edit = true)

    override fun settings(sub: String?) = startActivity(android.content.Intent(this, SettingsActivity::class.java).putExtra("sub", sub).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
}
