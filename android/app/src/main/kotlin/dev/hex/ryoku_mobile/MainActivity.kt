package dev.hex.ryoku_mobile

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.io.File

/** Is Ryoku's notification listener enabled? */
object NotificationManagerCompatLite {
    fun enabled(a: android.content.Context): Boolean =
        Settings.Secure.getString(a.contentResolver, "enabled_notification_listeners")
            ?.contains(a.packageName) == true
}

open class MainActivity : FlutterActivity() {
    protected lateinit var channel: MethodChannel
    private var pending: MethodChannel.Result? = null
    private var pendingName = ""

    override fun configureFlutterEngine(engine: FlutterEngine) {
        super.configureFlutterEngine(engine)
        channel = MethodChannel(engine.dartExecutor.binaryMessenger, "ryoku/native")
        channel.setMethodCallHandler { call, result ->
            if (Natives.handle(this, call, result)) return@setMethodCallHandler
            when (call.method) {
                "pickImage" -> {
                    pending = result
                    pendingName = call.argument<String>("name") ?: "wall"
                    startActivityForResult(
                        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 7
                    )
                }
                "setLock" -> {
                    val on = call.argument<Boolean>("on") == true
                    (application as RyokuApp).setLock(on)
                    result.success(on && Settings.canDrawOverlays(this))
                }
                "overlayOk" -> result.success(Settings.canDrawOverlays(this))
                "requestOverlay" -> {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    result.success(true)
                }
                "cutDepth" -> Depth.cut(this, call.argument<String>("path")!!) { path, err ->
                    runOnUiThread { if (path != null) result.success(path) else result.error("depth", err, null) }
                }
                // ------------------------------------------------ control center
                "ccWatch" -> {
                    NotifService.onChange = if (call.argument<Boolean>("on") == true) {
                        { runOnUiThread { channel.invokeMethod("cc", null) } }
                    } else null
                    result.success(true)
                }
                "notifAccess" -> {
                    val on = NotificationManagerCompatLite.enabled(this)
                    // granted but not bound (e.g. after an update): ask the system to bind again
                    if (on && NotifService.instance == null) {
                        android.service.notification.NotificationListenerService.requestRebind(
                            android.content.ComponentName(this, NotifService::class.java)
                        )
                    }
                    result.success(on)
                }
                "requestNotifAccess" -> {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); result.success(true)
                }
                "notifs" -> Natives.io.execute {
                    val l = NotifService.list()
                    val m = NotifService.media()
                    val dbg = "conn=${NotifService.instance != null} ${NotifService.lastError}"
                    runOnUiThread { result.success(mapOf("list" to l, "media" to m, "dnd" to NotifService.dndOn(), "dbg" to dbg)) }
                }
                "notifOpen" -> result.success(NotifService.open(call.argument<String>("key")!!))
                "notifDismiss" -> { NotifService.dismiss(call.argument<String>("key")!!); result.success(true) }
                "notifClear" -> { NotifService.dismissAll(); result.success(true) }
                "media" -> { NotifService.mediaAction(call.argument<String>("a")!!); result.success(true) }
                "dnd" -> { NotifService.dnd(call.argument<Boolean>("on") == true); result.success(true) }
                "torch" -> {
                    val cm = getSystemService(android.hardware.camera2.CameraManager::class.java)
                    val id = cm.cameraIdList.firstOrNull {
                        cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                    }
                    try { if (id != null) cm.setTorchMode(id, call.argument<Boolean>("on") == true) } catch (_: Exception) {}
                    result.success(id != null)
                }
                "brightness" -> {
                    val v = call.argument<Double>("v")
                    if (v == null) {
                        val cur = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
                        result.success(mapOf("v" to cur / 255.0, "can" to Settings.System.canWrite(this)))
                    } else if (Settings.System.canWrite(this)) {
                        Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                        Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, (v * 255).toInt().coerceIn(1, 255))
                        result.success(true)
                    } else {
                        startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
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
                    try { startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {
                        startActivity(Intent(Settings.ACTION_SETTINGS))
                    }
                    result.success(true)
                }
                "wallsDir" -> result.success(getExternalFilesDir("walls")!!.apply { mkdirs() }.absolutePath)
                "blur" -> Natives.io.execute {
                    val out = blurWall(call.argument<String>("path")!!)
                    runOnUiThread { result.success(out) }
                }
                "fitWall" -> Natives.io.execute {
                    val out = fitWall(call.argument<String>("path")!!)
                    runOnUiThread { result.success(out) }
                }
                // the system wallpaper shows behind recents and app transitions:
                // keep it the same picture so nothing breaks the illusion
                "sysWall" -> {
                    val path = call.argument<String>("path")!!
                    Natives.slow.execute { // own thread: never holds up blur/fit
                        try {
                            java.io.FileInputStream(path).use {
                                android.app.WallpaperManager.getInstance(this).setStream(it, null, true,
                                    android.app.WallpaperManager.FLAG_SYSTEM or android.app.WallpaperManager.FLAG_LOCK)
                            }
                        } catch (_: Exception) {}
                    }
                    result.success(true)
                }
                "hash" -> Natives.io.execute {
                    val spec = javax.crypto.spec.PBEKeySpec(
                        call.argument<String>("secret")!!.toCharArray(),
                        android.util.Base64.decode(call.argument<String>("salt")!!, 0), 60000, 256)
                    val h = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
                    runOnUiThread { result.success(android.util.Base64.encodeToString(h, android.util.Base64.NO_WRAP)) }
                }
                "barOn" -> result.success(BarService.instance != null)
                "barSettings" -> {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    result.success(true)
                }
                "ccDone" -> { if (this is CcActivity) quietFinish(); result.success(true) }
                "previewLock" -> { (application as RyokuApp).showLock(preview = true); result.success(true) }
                else -> result.notImplemented()
            }
        }
    }

    /**
     * Wallpaper sized to cover the screen (plus parallax overscan) and no more:
     * big sources are scaled down once with a proper filter, small ones are kept
     * as they are. The engine then decodes it 1:1, never stretching a thumbnail.
     */
    private fun fitWall(path: String): String = try {
        val m = resources.displayMetrics
        val sw = minOf(m.widthPixels, m.heightPixels) * 1.12f
        val sh = maxOf(m.widthPixels, m.heightPixels) * 1.12f
        val b = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(path, b)
        val cover = maxOf(sw / b.outWidth, sh / b.outHeight) // scale that just covers
        if (b.outWidth <= 0 || cover >= 0.8f) path else {
            var sample = 1
            // power-of-two decode that still stays above cover size
            while (b.outWidth / (sample * 2) >= sw && b.outHeight / (sample * 2) >= sh) sample *= 2
            val src = android.graphics.BitmapFactory.decodeFile(path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
            val k = maxOf(sw / src.width, sh / src.height)
            val out = android.graphics.Bitmap.createScaledBitmap(src, (src.width * k).toInt(), (src.height * k).toInt(), true)
            // keep recent ones: an apply still in flight may be using them
            val old = System.currentTimeMillis() - 120_000
            filesDir.listFiles { f -> f.name.startsWith("fit-") && f.lastModified() < old }?.forEach { it.delete() }
            val f = File(filesDir, "fit-${System.currentTimeMillis()}.jpg")
            f.outputStream().use { out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 94, it) }
            if (out !== src) out.recycle()
            src.recycle()
            f.absolutePath
        }
    } catch (_: Exception) { path }

    /** Pre-blurred copy of the wallpaper: down to 1/16, bilinear back up to 540px. */
    private fun blurWall(path: String): String? = try {
        val o = android.graphics.BitmapFactory.Options().apply { inSampleSize = 8 }
        val src = android.graphics.BitmapFactory.decodeFile(path, o)
        val tiny = android.graphics.Bitmap.createScaledBitmap(src, 34, (34f * src.height / src.width).toInt().coerceAtLeast(1), true)
        val mid = android.graphics.Bitmap.createScaledBitmap(tiny, 135, (135f * src.height / src.width).toInt(), true)
        val big = android.graphics.Bitmap.createScaledBitmap(mid, 540, (540f * src.height / src.width).toInt(), true)
        val old = System.currentTimeMillis() - 120_000
        filesDir.listFiles { f -> f.name.startsWith("blur-") && f.lastModified() < old }?.forEach { it.delete() }
        val out = File(filesDir, "blur-${System.currentTimeMillis()}.jpg")
        out.outputStream().use { big.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) }
        listOf(src, tiny, mid, big).distinct().forEach { it.recycle() }
        out.absolutePath
    } catch (_: Exception) { null }

    @Deprecated("startActivityForResult is fine for a single picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 7) return
        val r = pending ?: return
        pending = null
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null) return r.success(null)
        Natives.io.execute {
            try {
                // copy into app storage: no long-lived URI grants, fast file reads
                val out = File(filesDir, "$pendingName-${System.currentTimeMillis()}")
                filesDir.listFiles { f -> f.name.startsWith("$pendingName-") }?.forEach { it.delete() }
                contentResolver.openInputStream(uri)!!.use { i -> out.outputStream().use { i.copyTo(it) } }
                runOnUiThread { r.success(out.absolutePath) }
            } catch (e: Exception) {
                runOnUiThread { r.error("copy", e.message, null) }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Natives.edgeToEdge(window)
        (application as RyokuApp).restoreLock()
    }

    override fun onResume() {
        super.onResume()
        Natives.edgeToEdge(window) // other apps may have changed the bars
    }

    // Home pressed while already home: close the launcher sheet.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!::channel.isInitialized || this is CcActivity) return
        val hide = intent.getStringArrayExtra("hide")
        if (hide != null) channel.invokeMethod("hide", hide.toList()) else channel.invokeMethod("home", null)
    }
}
