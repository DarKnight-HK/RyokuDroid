package dev.hex.ryoku_mobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import android.os.Handler
import android.os.Looper
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import java.io.File

/**
 * Cuts the subject out of any wallpaper with ML Kit (on device, model comes
 * from Play services). Runs once per wallpaper; the result is a PNG the same
 * aspect as the wallpaper, so both layers line up under BoxFit.cover.
 */
object Depth {
    private const val MAX_SIDE = 2800 // ≥ screen-cover size: the cutout must be as sharp as the wall
    private val handler = Handler(Looper.getMainLooper())

    fun cut(ctx: Context, wallPath: String, done: (Map<String, Any>?, String?) -> Unit) {
        val segmenter = SubjectSegmentation.getClient(
            SubjectSegmenterOptions.Builder().enableForegroundBitmap().build()
        )
        // ask Play services for the model; first run downloads it in the background
        ModuleInstall.getClient(ctx)
            .installModules(ModuleInstallRequest.newBuilder().addApi(segmenter).build())
            .addOnFailureListener { done(null, "model download failed: ${it.message}") }
            .addOnSuccessListener {
                Natives.io.execute {
                    val bmp = decode(wallPath) ?: return@execute done(null, "cannot read image")
                    run(ctx, segmenter, bmp, 0, done)
                }
            }
    }

    /** The model may still be downloading: retry every 3 s for up to a minute. */
    private fun run(
        ctx: Context,
        segmenter: com.google.mlkit.vision.segmentation.subject.SubjectSegmenter,
        bmp: Bitmap,
        attempt: Int,
        done: (Map<String, Any>?, String?) -> Unit,
    ) {
        segmenter.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { r ->
                Natives.io.execute {
                    val fg = r.foregroundBitmap
                    if (fg == null) {
                        bmp.recycle(); segmenter.close()
                        return@execute done(null, "no subject found in this wallpaper")
                    }
                    val out = File(ctx.filesDir, "subject-${System.currentTimeMillis()}.png")
                    ctx.filesDir.listFiles { f -> f.name.startsWith("subject-") }?.forEach { it.delete() }
                    out.outputStream().use { fg.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    val rows = coverage(fg)
                    fg.recycle(); bmp.recycle(); segmenter.close()
                    done(mapOf("path" to out.absolutePath, "rows" to rows), null)
                }
            }
            .addOnFailureListener { e ->
                val waiting = e is MlKitException && e.errorCode == MlKitException.UNAVAILABLE
                if (waiting && attempt < 20) {
                    handler.postDelayed({ run(ctx, segmenter, bmp, attempt + 1, done) }, 3000)
                } else {
                    bmp.recycle(); segmenter.close()
                    done(null, if (waiting) "model still downloading, try again in a minute" else e.message)
                }
            }
    }

    /** Fraction of opaque subject pixels in each of 40 bands, over the centre 70% where the clock sits. */
    private fun coverage(fg: Bitmap): List<Double> {
        val bands = 40
        val step = maxOf(1, fg.width / 60)
        val row = IntArray(fg.width)
        return (0 until bands).map { b ->
            var hit = 0; var total = 0
            val y0 = b * fg.height / bands
            val y1 = (b + 1) * fg.height / bands
            var y = y0
            while (y < y1) {
                fg.getPixels(row, 0, fg.width, 0, y, fg.width, 1)
                var x = fg.width * 15 / 100
                while (x < fg.width * 85 / 100) { if ((row[x] ushr 24) > 128) hit++; total++; x += step }
                y += maxOf(1, (y1 - y0) / 6)
            }
            if (total == 0) 0.0 else hit.toDouble() / total
        }
    }

    private fun decode(path: String): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        var sample = 1
        // power-of-two decode only while it stays above MAX_SIDE, then an exact
        // filtered scale: never halve a 2700px wall down to 1350
        while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val b = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val side = maxOf(b.width, b.height)
        if (side <= MAX_SIDE) return b
        val k = MAX_SIDE.toFloat() / side
        return Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true).also { if (it !== b) b.recycle() }
    }
}
