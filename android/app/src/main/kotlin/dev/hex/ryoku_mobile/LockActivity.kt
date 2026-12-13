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
        override fun onReceive(c: Context, i: Intent) = finish()
    }

    override fun getCachedEngineId() = RyokuApp.LOCK
    override fun shouldDestroyEngineWithHost() = false

    override fun onCreate(savedInstanceState: Bundle?) {
        setShowWhenLocked(true)
        super.onCreate(savedInstanceState)
        // engine is pre-warmed: drop the system splash so the lock is instant
        if (android.os.Build.VERSION.SDK_INT >= 31) splashScreen.setOnExitAnimationListener { it.remove() }
        overridePendingTransition(0, 0)
        registerReceiver(present, IntentFilter(Intent.ACTION_USER_PRESENT))
    }

    override fun onDestroy() {
        unregisterReceiver(present)
        super.onDestroy()
    }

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
        channel?.invokeMethod("shown", null)
    }

    private fun unlock() {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!km.isKeyguardLocked) return finish()
        // secure keyguard: hand off to the system PIN/fingerprint, then leave
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = finish()
        })
    }

    @Deprecated("lock swallows back")
    override fun onBackPressed() {}
}
