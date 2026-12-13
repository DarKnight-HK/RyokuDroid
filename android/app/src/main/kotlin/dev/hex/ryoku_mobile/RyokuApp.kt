package dev.hex.ryoku_mobile

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import io.flutter.FlutterInjector
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.embedding.engine.FlutterEngineCache
import io.flutter.embedding.engine.FlutterEngineGroup
import io.flutter.embedding.engine.dart.DartExecutor
import org.json.JSONObject

class RyokuApp : Application() {
    lateinit var group: FlutterEngineGroup
    private var screenOff: BroadcastReceiver? = null

    override fun onCreate() {
        super.onCreate()
        group = FlutterEngineGroup(this)
        // app list goes stale only when packages change
        registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = Natives.invalidateApps()
        }, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        })
        restoreLock()
    }

    /** Re-arm from the persisted Flutter prefs (key flutter.cfg). */
    fun restoreLock() {
        val raw = getSharedPreferences("FlutterSharedPreferences", MODE_PRIVATE).getString("flutter.cfg", null)
        val on = try { raw != null && JSONObject(raw).optBoolean("lock") } catch (_: Exception) { false }
        setLock(on)
    }

    fun setLock(on: Boolean) {
        if (on && screenOff == null) {
            warmLockEngine()
            screenOff = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) = showLock()
            }
            registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        } else if (!on && screenOff != null) {
            unregisterReceiver(screenOff)
            screenOff = null
            FlutterEngineCache.getInstance().get(LOCK)?.destroy()
            FlutterEngineCache.getInstance().remove(LOCK)
        }
    }

    /** A spawned engine shares the home engine's isolate group snapshot: few MB, instant first frame. */
    private fun warmLockEngine(): FlutterEngine {
        FlutterEngineCache.getInstance().get(LOCK)?.let { return it }
        val loader = FlutterInjector.instance().flutterLoader()
        loader.startInitialization(this)
        loader.ensureInitializationComplete(this, null)
        val entry = DartExecutor.DartEntrypoint(loader.findAppBundlePath(), "lockMain")
        val engine = group.createAndRunEngine(FlutterEngineGroup.Options(this).setDartEntrypoint(entry))
        FlutterEngineCache.getInstance().put(LOCK, engine)
        return engine
    }

    /** Engine for the control center pulled down over other apps. */
    fun warmCcEngine(): FlutterEngine {
        FlutterEngineCache.getInstance().get(CC)?.let { return it }
        val loader = FlutterInjector.instance().flutterLoader()
        loader.startInitialization(this)
        loader.ensureInitializationComplete(this, null)
        val entry = DartExecutor.DartEntrypoint(loader.findAppBundlePath(), "ccMain")
        val engine = group.createAndRunEngine(FlutterEngineGroup.Options(this).setDartEntrypoint(entry))
        FlutterEngineCache.getInstance().put(CC, engine)
        return engine
    }

    fun showLock(preview: Boolean = false) {
        warmLockEngine()
        startActivity(Intent(this, LockActivity::class.java).putExtra("preview", preview).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
        ))
    }

    companion object { const val LOCK = "lock"; const val CC = "cc" }
}
