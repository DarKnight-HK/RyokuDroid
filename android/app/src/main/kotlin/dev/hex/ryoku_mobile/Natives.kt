package dev.hex.ryoku_mobile

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.BatteryManager
import android.provider.Settings
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/** Calls shared by the home and lock engines. */
object Natives {
    val io = Executors.newSingleThreadExecutor()
    val slow = Executors.newSingleThreadExecutor()
    private var appCache: List<Map<String, Any>>? = null
    @Volatile var appsVersion = 1  // bumps on install/remove/update

    /**
     * Draw under both bars, nav bar fully transparent (no scrim strip), status
     * bar hidden. Gesture navigation itself is untouched, so system gestures
     * work on the first swipe.
     */
    fun edgeToEdge(w: android.view.Window) {
        w.setDecorFitsSystemWindows(false)
        @Suppress("DEPRECATION")
        w.navigationBarColor = android.graphics.Color.TRANSPARENT
        @Suppress("DEPRECATION")
        w.statusBarColor = android.graphics.Color.TRANSPARENT
        w.isNavigationBarContrastEnforced = false
        // some vendor builds (XOS) only skip their black gesture-bar backdrop with this legacy flag
        @Suppress("DEPRECATION")
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
        w.isStatusBarContrastEnforced = false
        w.attributes = w.attributes.apply {
            layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        w.insetsController?.let {
            it.hide(android.view.WindowInsets.Type.statusBars())
            it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    /**
     * The system's own app-open motion: the window grows out of the tapped
     * icon (x, y, w, h in logical px from Flutter), exactly like the stock
     * launcher. Without bounds the default transition is used.
     */
    private fun launchOptions(a: Context, call: MethodCall): android.os.Bundle? {
        val r = call.argument<List<Double>>("rect") ?: return null
        val d = a.resources.displayMetrics.density
        val (x, y, w, h) = r.map { (it * d).toInt() }
        val v = (a as? Activity)?.window?.decorView ?: return null
        return android.app.ActivityOptions.makeClipRevealAnimation(v, x, y, w.coerceAtLeast(1), h.coerceAtLeast(1)).toBundle()
    }

    fun invalidateApps() { appCache = null; appsVersion++ }

    val main = android.os.Handler(android.os.Looper.getMainLooper())

    /** Start from any context: services and the lock overlay need a new task. */
    /** Mobile data for the SIM that carries it. The plain "mobile_data" setting is
     *  stale on dual-SIM phones: the live one is per subscription. */
    private fun dataOn(a: Context): Boolean = try {
        val sub = android.telephony.SubscriptionManager.getDefaultDataSubscriptionId()
        val tm = a.getSystemService(android.telephony.TelephonyManager::class.java).let {
            if (sub != android.telephony.SubscriptionManager.INVALID_SUBSCRIPTION_ID) it.createForSubscriptionId(sub) else it
        }
        @Suppress("MissingPermission") tm.isDataEnabled
    } catch (_: Exception) {
        val sub = android.telephony.SubscriptionManager.getDefaultDataSubscriptionId()
        Settings.Global.getInt(a.contentResolver, "mobile_data$sub", Settings.Global.getInt(a.contentResolver, "mobile_data", 1)) == 1
    }

    fun start(a: Context, i: Intent, opts: android.os.Bundle? = null) {
        if (a !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        a.startActivity(i, opts)
    }

    fun handle(a: Context, call: MethodCall, result: MethodChannel.Result): Boolean {
        when (call.method) {
            "apps" -> io.execute {
                val list = appCache ?: listApps(a).also { appCache = it }
                main.post { result.success(list) }
            }
            "appsVersion" -> result.success(appsVersion)
            // edit handles near a screen edge: keep the system back swipe off them
            "gestureExclude" -> {
                val d = a.resources.displayMetrics.density
                val rects = (call.argument<List<List<Double>>>("rects") ?: emptyList()).map { r ->
                    android.graphics.Rect((r[0] * d).toInt(), (r[1] * d).toInt(), (r[2] * d).toInt(), (r[3] * d).toInt())
                }
                (a as? Activity)?.window?.decorView?.systemGestureExclusionRects = rects
                result.success(null)
            }
            "launch" -> {
                val i = a.packageManager.getLaunchIntentForPackage(call.argument<String>("pkg")!!)
                if (i != null) start(a, i, launchOptions(a, call))
                result.success(i != null)
            }
            "info" -> {
                start(a, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + call.argument<String>("pkg"))))
                result.success(true)
            }
            "battery" -> {
                val st = a.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val lvl = st?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
                val scale = st?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                val status = st?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                result.success(mapOf(
                    "level" to lvl * 100 / scale.coerceAtLeast(1),
                    "charging" to (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL),
                ))
            }
            "net" -> {
                val cm = a.getSystemService(android.net.ConnectivityManager::class.java)
                val caps = cm.getNetworkCapabilities(cm.activeNetwork)
                val air = Settings.Global.getInt(a.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
                val kind = when {
                    caps == null -> if (air) "air" else "none"
                    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
                    else -> "other"
                }
                val tm = a.getSystemService(android.telephony.TelephonyManager::class.java)
                val level = try { tm.signalStrength?.level ?: 0 } catch (_: Exception) { 0 }
                result.success(mapOf("kind" to kind, "level" to level))
            }
            "cell" -> result.success(mapOf("sims" to Cell.toMap(a), "ims" to Cell.ims.toList()))
            "sys" -> {
                val bar = BarService.instance
                bar?.action(call.argument<String>("a")!!)
                result.success(bar != null)
            }
            "nextAlarm" -> {
                val am = a.getSystemService(android.app.AlarmManager::class.java)
                result.success(am.nextAlarmClock?.triggerTime)
            }
            "states" -> {
                val cr = a.contentResolver
                val pm = a.getSystemService(android.os.PowerManager::class.java)
                val ui = a.getSystemService(android.app.UiModeManager::class.java)
                result.success(mapOf(
                    "rotate" to (Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0) == 1),
                    "night" to (Settings.Secure.getInt(cr, "night_display_activated", 0) == 1),
                    "airplane" to (Settings.Global.getInt(cr, Settings.Global.AIRPLANE_MODE_ON, 0) == 1),
                    "data" to dataOn(a),
                    "torch" to Torch.on(a),
                    "saver" to pm.isPowerSaveMode,
                    "dark" to (ui.nightMode == android.app.UiModeManager.MODE_NIGHT_YES),
                    "bar" to (BarService.instance != null),
                    "secure" to (a.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == android.content.pm.PackageManager.PERMISSION_GRANTED),
                ))
            }
            "rotate" -> result.success(try {
                Settings.System.canWrite(a) && Settings.System.putInt(a.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (call.argument<Boolean>("on") == true) 1 else 0)
            } catch (_: Exception) { false })
            "night" -> result.success(try {
                Settings.Secure.putInt(a.contentResolver, "night_display_activated", if (call.argument<Boolean>("on") == true) 1 else 0)
            } catch (_: Exception) { false })
            "shade" -> { BarService.allowShadeUntil = System.currentTimeMillis() + 15_000; expandShade(a); result.success(true) }
            else -> return false
        }
        return true
    }

    @SuppressLint("WrongConstant")
    private fun expandShade(a: Context) {
        try {
            val sb = a.getSystemService("statusbar")
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(sb)
        } catch (_: Exception) {}
    }

    private fun listApps(a: Context): List<Map<String, Any>> {
        val pm = a.packageManager
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val size = 128 // 48 dp at 3x is 144 px: 96 was visibly soft
        fun png(draw: (Canvas) -> Unit): ByteArray {
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            draw(Canvas(bmp))
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            bmp.recycle()
            return out.toByteArray()
        }
        // an adaptive icon's layers, edge to edge and unmasked: they are 1.5x the
        // visible icon, centred, so the launcher can cut any shape out of them
        fun layers(vararg ls: android.graphics.drawable.Drawable?) = png { c ->
            val pad = size / 4
            for (l in ls) { if (l == null) continue; l.setBounds(-pad, -pad, size + pad, size + pad); l.draw(c) }
        }
        return pm.queryIntentActivities(q, 0)
            .filter { it.activityInfo.packageName != a.packageName }
            .distinctBy { it.activityInfo.packageName }
            .map { ri ->
                val d = ri.loadIcon(pm)
                val icon = png { c -> d.setBounds(0, 0, size, size); d.draw(c) } // the system's own shape
                val m = mutableMapOf<String, Any>(
                    "label" to ri.loadLabel(pm).toString(),
                    "pkg" to ri.activityInfo.packageName,
                    "icon" to icon,
                    "cat" to ri.activityInfo.applicationInfo.category,
                )
                if (d is android.graphics.drawable.AdaptiveIconDrawable) {
                    m["full"] = layers(d.background, d.foreground)
                    // Android 13 themed icons: the app's own one-colour glyph
                    if (android.os.Build.VERSION.SDK_INT >= 33) d.monochrome?.let { m["mono"] = layers(it) }
                }
                m
            }
            .sortedBy { (it["label"] as String).lowercase() }
    }
}
