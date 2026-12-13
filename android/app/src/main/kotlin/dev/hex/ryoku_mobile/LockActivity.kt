package dev.hex.ryoku_mobile

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class LockActivity : FlutterActivity() {
    private var channel: MethodChannel? = null

    // Fingerprint/face unlocks the keyguard underneath us; USER_PRESENT is the
    // signal, so the lock leaves at the same moment with no extra swipe.
    private val present = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = leave()
    }

    /** Exit with no animation: an animated exit would reveal the stock keyguard. */
    private fun leave() {
        if (isFinishing) return
        window.setWindowAnimations(0)
        finish()
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION") overridePendingTransition(0, 0)
        }
    }

    override fun getCachedEngineId() = RyokuApp.LOCK
    override fun shouldDestroyEngineWithHost() = false

    override fun onCreate(savedInstanceState: Bundle?) {
        setShowWhenLocked(true)
        super.onCreate(savedInstanceState)
        Natives.edgeToEdge(window)
        // engine is pre-warmed: drop the system splash so the lock is instant
        if (android.os.Build.VERSION.SDK_INT >= 31) splashScreen.setOnExitAnimationListener { it.remove() }
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
        window.setWindowAnimations(0)
        registerReceiver(present, IntentFilter(Intent.ACTION_USER_PRESENT))
    }

    override fun onDestroy() {
        unregisterReceiver(present)
        super.onDestroy()
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i) }

    override fun configureFlutterEngine(engine: FlutterEngine) {
        super.configureFlutterEngine(engine)
        channel = MethodChannel(engine.dartExecutor.binaryMessenger, "ryoku/native").apply {
            setMethodCallHandler { call, result ->
                if (Natives.handle(this@LockActivity, call, result)) return@setMethodCallHandler
                when (call.method) {
                    "unlock" -> { unlock(); result.success(true) }
                    else -> result.notImplemented()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Natives.edgeToEdge(window)
        // fingerprint already unlocked before we got a frame: never draw
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!km.isKeyguardLocked && !intent.getBooleanExtra("preview", false)) return leave()
        channel?.invokeMethod("shown", null)
    }

    private fun unlock() {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!km.isKeyguardLocked) return leave()
        // secure keyguard: hand off to the system PIN/fingerprint, then leave
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = leave()
            // back pressed on the PIN pad: bring the ryoku lock back instead of a faded shell
            override fun onDismissCancelled() { channel?.invokeMethod("reset", null) }
            override fun onDismissError() { channel?.invokeMethod("reset", null) }
        })
    }

    @Deprecated("lock swallows back")
    override fun onBackPressed() {}
}
