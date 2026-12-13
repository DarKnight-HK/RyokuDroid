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

class MainActivity : FlutterActivity() {
    private lateinit var channel: MethodChannel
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
                "previewLock" -> { (application as RyokuApp).showLock(); result.success(true) }
                else -> result.notImplemented()
            }
        }
    }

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
        (application as RyokuApp).restoreLock()
    }

    // Home pressed while already home: close the launcher sheet.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (::channel.isInitialized) channel.invokeMethod("home", null)
    }
}
