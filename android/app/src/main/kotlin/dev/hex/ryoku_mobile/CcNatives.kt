package dev.hex.ryoku_mobile

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

/** Control-center calls: shared by home, the CC overlay and the CC activity fallback. */
object CcNatives {
    fun handle(c: Context, ch: MethodChannel, call: MethodCall, result: MethodChannel.Result): Boolean {
        when (call.method) {
            // ------------------------------------------------ control center
            "ccWatch" -> {
                NotifService.onChange = if (call.argument<Boolean>("on") == true) {
                    { Natives.main.post { ch.invokeMethod("cc", null) } }
                } else null
                result.success(true)
            }
            "notifAccess" -> {
                val on = NotificationManagerCompatLite.enabled(c)
                // granted but not bound (e.g. after an update): ask the system to bind again
                if (on && NotifService.instance == null) {
                    android.service.notification.NotificationListenerService.requestRebind(
                        android.content.ComponentName(c, NotifService::class.java)
                    )
                }
                result.success(on)
            }
            "requestNotifAccess" -> {
                Natives.start(c, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); result.success(true)
            }
            "notifs" -> Natives.io.execute {
                val l = NotifService.list()
                val m = NotifService.media()
                val dbg = "conn=${NotifService.instance != null} ${NotifService.lastError}"
                // the system's "show sensitive content on lock screen" choice, honoured by the Ryoku lock
                val priv = Settings.Secure.getInt(c.contentResolver, "lock_screen_allow_private_notifications", 1) == 1
                Natives.main.post { result.success(mapOf("list" to l, "media" to m, "dnd" to NotifService.dndOn(), "dbg" to dbg, "priv" to priv)) }
            }
            "notifOpen" -> result.success(NotifService.open(call.argument<String>("key")!!))
            "notifAction" -> Natives.io.execute {
                val ok = NotifService.action(call.argument<String>("key")!!, call.argument<Int>("i")!!, call.argument<String>("reply"))
                Natives.main.post { result.success(ok) }
            }
            "notifSnooze" -> { NotifService.snooze(call.argument<String>("key")!!, call.argument<Int>("min") ?: 60); result.success(true) }
            "notifSettings" -> {
                Natives.start(c, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, call.argument<String>("pkg")))
                result.success(true)
            }
            "notifDismiss" -> { NotifService.dismiss(call.argument<String>("key")!!); result.success(true) }
            "notifClear" -> { NotifService.dismissAll(); result.success(true) }
            "media" -> { NotifService.mediaAction(call.argument<String>("a")!!); result.success(true) }
            "dnd" -> { NotifService.dnd(call.argument<Boolean>("on") == true); result.success(true) }
            "torch" -> result.success(Torch.set(c, call.argument<Boolean>("on") == true))
            "brightness" -> {
                val cr = c.contentResolver
                val auto = call.argument<Boolean>("auto")
                val v = call.argument<Double>("v")
                val can = Settings.System.canWrite(c)
                if (auto == null && v == null) {
                    val cur = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128)
                    val mode = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
                    result.success(mapOf("v" to cur / 255.0, "can" to can,
                        "auto" to (mode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)))
                } else if (can) {
                    if (auto != null) Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE,
                        if (auto) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                    // in auto mode the value is the starting point the sensor adapts from, like the stock slider
                    if (v != null) Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, (v * 255).toInt().coerceIn(1, 255))
                    result.success(true)
                } else {
                    Natives.start(c, Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$c.packageName")))
                    result.success(false)
                }
            }
            "panel" -> {
                val action = when (call.argument<String>("p")) {
                    "wifi" -> Settings.Panel.ACTION_WIFI
                    "internet" -> Settings.Panel.ACTION_INTERNET_CONNECTIVITY
                    "volume" -> Settings.Panel.ACTION_VOLUME
                    "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                    "display" -> Settings.ACTION_DISPLAY_SETTINGS
                    "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
                    "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                    "hotspot" -> "android.settings.TETHER_SETTINGS"
                    "cast" -> Settings.ACTION_CAST_SETTINGS
                    "music" -> "com.google.android.googlequicksearchbox.MUSIC_SEARCH"
                    else -> Settings.ACTION_SETTINGS
                }
                try { Natives.start(c, Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {
                    Natives.start(c, Intent(Settings.ACTION_SETTINGS))
                }
                result.success(true)
            }
            else -> return false
        }
        return true
    }
}

/**
 * The torch as the camera service reports it. The home panel and the panel over
 * apps run in separate engines, and the torch can also be switched elsewhere:
 * neither may keep its own idea of whether it is on.
 */
object Torch {
    private var id: String? = null
    @Volatile private var lit = false
    private var watching = false

    private fun init(c: Context): String? {
        if (watching) return id
        val cm = c.getSystemService(android.hardware.camera2.CameraManager::class.java)
        id = try {
            cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (_: Exception) { null }
        cm.registerTorchCallback(object : android.hardware.camera2.CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cam: String, enabled: Boolean) { if (cam == id) lit = enabled }
            override fun onTorchModeUnavailable(cam: String) { if (cam == id) lit = false }
        }, Natives.main)
        watching = true
        return id
    }

    /** Registering reports the current state at once, on the main thread. */
    fun on(c: Context): Boolean { init(c.applicationContext); return lit }

    fun set(c: Context, on: Boolean): Boolean {
        val i = init(c.applicationContext) ?: return false
        return try {
            c.getSystemService(android.hardware.camera2.CameraManager::class.java).setTorchMode(i, on)
            lit = on
            true
        } catch (_: Exception) { false }
    }
}
