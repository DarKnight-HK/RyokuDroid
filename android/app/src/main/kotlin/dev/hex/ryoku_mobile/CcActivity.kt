package dev.hex.ryoku_mobile

import android.content.Intent
import android.os.Bundle
import io.flutter.embedding.android.FlutterActivityLaunchConfigs.BackgroundMode

/**
 * The Ryoku control center over any app: a transparent activity on a cached
 * engine, opened by pulling down on the BarService overlay.
 */
class CcActivity : MainActivity() {
    override fun getCachedEngineId() = RyokuApp.CC
    override fun shouldDestroyEngineWithHost() = false
    override fun getBackgroundMode() = BackgroundMode.transparent

    override fun onCreate(savedInstanceState: Bundle?) {
        (application as RyokuApp).warmCcEngine()
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 31) splashScreen.setOnExitAnimationListener { it.remove() }
        window.setWindowAnimations(0)
    }

    override fun onResume() {
        super.onResume()
        BarService.ccOpen = true
        channel.invokeMethod("ccOpen", null)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onPause() {
        super.onPause()
        BarService.ccOpen = false
    }

    override fun onStop() {
        super.onStop()
        if (!isFinishing) quietFinish() // launched something or went home: never linger
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() = channel.invokeMethod("ccClose", null)

    fun quietFinish() {
        if (isFinishing) return
        finish()
        if (android.os.Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        else @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}
