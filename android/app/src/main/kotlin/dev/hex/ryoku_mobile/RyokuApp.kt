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
import io.flutter.plugin.common.MethodChannel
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
        Torch.on(this) // start watching now: the first callback lands a moment later
    }

    /** Re-arm from the persisted Flutter prefs (key flutter.cfg). */
    fun restoreLock() {
        val raw = getSharedPreferences("FlutterSharedPreferences", MODE_PRIVATE).getString("flutter.cfg", null)
        val on = try { raw != null && JSONObject(raw).optBoolean("lock") } catch (_: Exception) { false }
        setLock(on)
    }

    /** The Ryoku lock is armed. */
    val lockOn get() = screenOff != null

    fun setLock(on: Boolean) {
        if (on && screenOff == null) {
            warmLockEngine()
            screenOff = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    when (i.action) {
                        Intent.ACTION_SCREEN_OFF -> showLock()
                        // fingerprint/face unlocked the keyguard under the overlay
                        Intent.ACTION_USER_PRESENT -> { LockOverlay.hide(this@RyokuApp); LockOverlay.openPending() }
                        // woke inside the lock grace period: keyguard never locked
                        Intent.ACTION_SCREEN_ON -> {
                            val km = getSystemService(android.app.KeyguardManager::class.java)
                            if (!km.isKeyguardLocked) LockOverlay.hide(this@RyokuApp)
                        }
                    }
                }
            }
            registerReceiver(screenOff, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            })
        } else if (!on && screenOff != null) {
            unregisterReceiver(screenOff)
            screenOff = null
            LockOverlay.hide(this)
            lockChannel = null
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
        // one channel for the lock engine whichever host shows it (overlay or activity)
        lockChannel = MethodChannel(engine.dartExecutor.binaryMessenger, "ryoku/native").apply {
            setMethodCallHandler { call, result ->
                // Locked, the lock engine is a stranger's screen: it gets an allowlist,
                // enforced here and not left to the Dart side to remember.
                if (lockedNow() && !lockMayCall(call)) return@setMethodCallHandler result.error("locked", call.method, null)
                if (Natives.handle(lockActivity ?: this@RyokuApp, call, result)) return@setMethodCallHandler
                if (call.method in LOCK_CC && CcNatives.handle(this@RyokuApp, this, call, result)) return@setMethodCallHandler
                when (call.method) {
                    // the engine finished starting: was it raised before it could hear "shown"?
                    "lockReady" -> result.success(LockOverlay.showing || lockActivity != null)
                    // a notification tapped on the lock: unlock first, then open it
                    "unlockOpen" -> {
                        LockOverlay.pendingOpen = call.argument<String>("key")
                        if (LockOverlay.showing) LockOverlay.unlock(this@RyokuApp) else lockActivity?.unlock()
                        result.success(true)
                    }
                    "unlock" -> {
                        if (LockOverlay.showing) LockOverlay.unlock(this@RyokuApp) else lockActivity?.unlock()
                        result.success(true)
                    }
                    else -> result.notImplemented()
                }
            }
        }
        return engine
    }

    private fun lockedNow() =
        getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked || LockOverlay.showing

    /**
     * What the lock screen (and its quick panel) may do before the owner has
     * unlocked: read the clock, battery, signal and (privacy-filtered)
     * notifications, and flip the torch, rotation, night light, do not disturb
     * and brightness. Nothing that opens a screen, starts an app, changes the
     * network (a thief switching off data or turning on airplane mode takes the
     * phone off Find My Device) or acts on a notification.
     */
    private fun lockMayCall(call: io.flutter.plugin.common.MethodCall): Boolean = when (call.method) {
        "battery", "net", "cell", "nextAlarm", "gestureExclude", "wallsDir", "states",
        "notifAccess", "notifs", "unlock", "unlockOpen", "lockReady",
        "torch", "rotate", "dnd" -> true
        // night light without the secure-settings grant would fall back to the stock tile
        "night" -> checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        // reading is fine; writing only if already allowed (else it opens a settings screen)
        "brightness" -> (call.argument<Any>("v") == null && call.argument<Any>("auto") == null) ||
            android.provider.Settings.System.canWrite(this)
        // the only accessibility action allowed is putting the screen to sleep
        "sys" -> call.argument<String>("a") == "lock"
        else -> false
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
        ccChannel = MethodChannel(engine.dartExecutor.binaryMessenger, "ryoku/native").apply {
            setMethodCallHandler { call, result ->
                val bar = BarService.instance
                // anything that opens a screen or the stock shade: get out of its way
                // first, or it would open hidden under the overlay
                if (call.method in LEAVES) bar?.closeCc()
                if (call.method == "ccFocus") { bar?.ccFocus(call.argument<Boolean>("on") == true); return@setMethodCallHandler result.success(true) }
                if (call.method == "ccDone") { bar?.closeCc(); return@setMethodCallHandler result.success(true) }
                if (Natives.handle(this@RyokuApp, call, result)) return@setMethodCallHandler
                if (CcNatives.handle(this@RyokuApp, this, call, result)) return@setMethodCallHandler
                result.notImplemented()
            }
        }
        return engine
    }

    fun showLock(preview: Boolean = false) {
        val e = warmLockEngine()
        // preferred: over the keyguard, so its fingerprint/face stay live
        val bar = BarService.instance
        if (!preview && bar != null) return LockOverlay.show(bar, e)
        startActivity(Intent(this, LockActivity::class.java).putExtra("preview", preview).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
        ))
    }

    companion object {
        const val LOCK = "lock"; const val CC = "cc"
        var lockChannel: MethodChannel? = null
        var ccChannel: MethodChannel? = null
        /** Control-center calls the lock engine is routed to (still gated by [lockMayCall]). */
        private val LOCK_CC = setOf("notifs", "notifAccess", "torch", "dnd", "brightness")
        private val LEAVES = setOf("launch", "info", "panel", "notifOpen", "notifSettings", "requestNotifAccess", "shade", "sys", "barSettings")
        var lockActivity: LockActivity? = null
        fun lockEngine(): FlutterEngine? = FlutterEngineCache.getInstance().get(LOCK)
    }
}
