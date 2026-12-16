package dev.hex.strata

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 壁 — the wallpaper pipeline. The picture shows at once; palette, blurred
 * backdrop and brightness grid land next; the depth cutout (slower, may need
 * the ML model download) last. The newest apply wins.
 */
object Wall {
    private lateinit var app: Context
    private const val MAX_SIDE = 2800 // ≥ screen-cover size: the cutout must be as sharp as the wall
    private var gen = 0

    /** What the pipeline is doing right now, for a line under a settings title. */
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status

    fun init(c: Context) {
        app = c.applicationContext
        _source.value = app.getSharedPreferences("walls", 0).getString("source", null)
        refreshFrost()
    }

    /** Which collection file the current wallpaper came from (the applied copy is resized). */
    private val _source = MutableStateFlow<String?>(null)
    val source: StateFlow<String?> = _source

    /** The user's collection: walls downloaded or picked, kept between uses. */
    val dir: File get() = (app.getExternalFilesDir("walls") ?: File(app.filesDir, "walls")).apply { mkdirs() }

    /** Copy a picked image into app storage: no long-lived URI grants, fast file reads. */
    suspend fun copyIn(uri: Uri, name: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val out = File(app.filesDir, "$name-${System.currentTimeMillis()}")
            app.filesDir.listFiles { f -> f.name.startsWith("$name-") }?.forEach { it.delete() }
            app.contentResolver.openInputStream(uri)!!.use { i -> out.outputStream().use { i.copyTo(it) } }
            out.absolutePath
        }.getOrNull()
    }

    /** Full pipeline; returns an error line, or null when all went through. */
    // the work outlives the screen that asked for it: leaving the picker mustn't cancel the cutout
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    suspend fun apply(src: String): String? = work.async { applyNow(src) }.await()

    private suspend fun applyNow(src: String): String? {
        val g = ++gen
        _source.value = src
        app.getSharedPreferences("walls", 0).edit().putString("source", src).apply()
        _status.value = "applying…"
        val path = withContext(Dispatchers.IO) { fit(src) }
        if (g != gen) return null
        sysWall(path)
        val base = Store.cfg.value.copy(wall = path, subject = null, subjectRows = emptyList(), wallLum = emptyList(), wallX = 0.0, wallY = 0.0, wallZoom = 1.0)
        Store.preview(base) // on screen now; saved with the rest below
        val (pal, blur, lum) = coroutineScope {
            val pal = async { Store.resolvePal(base) }
            val blur = async(Dispatchers.IO) { blur(path) }
            val lum = async { Store.lumGrid(withContext(Dispatchers.IO) { File(path).readBytes() }) }
            Triple(pal.await(), blur.await(), lum.await())
        }
        if (g != gen) return null
        Store.set(Store.cfg.value.copy(pal = pal, blur = blur, wallLum = lum))
        return cutout(g)
    }

    /** Cut the subject out of the current wallpaper again. */
    suspend fun recut(): String? = work.async { cutout(++gen) }.await()

    private suspend fun cutout(g: Int): String? {
        val wall = Store.cfg.value.wall ?: return null.also { _status.value = null }
        _status.value = "cutting subject…"
        val r = runCatching { cut(wall) }
        if (g != gen) return null
        return r.fold(
            { (subject, rows) -> Store.set(Store.cfg.value.copy(subject = subject, subjectRows = rows, depth = true)); _status.value = null; null },
            { e -> (e.message ?: "depth cut failed").also { _status.value = it } },
        )
    }

    /** A cutout PNG the user picked: its own grid. */
    suspend fun setSubject(path: String) {
        val rows = withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = 4 })?.let { Store.coverage(it).also { _ -> it.recycle() } } }.getOrNull()
        } ?: emptyList()
        Store.set(Store.cfg.value.copy(subject = path, subjectRows = rows, depth = true))
    }

    /** Back to the bundled wallpaper. */
    suspend fun reset() {
        ++gen
        _status.value = null
        Store.set(Store.cfg.value.copy(wall = null, subject = null, blur = null, subjectRows = emptyList(), wallLum = emptyList(), wallX = 0.0, wallY = 0.0, wallZoom = 1.0), recolor = true)
        Store.migrateLum()
        Store.migrateDepth()
    }

    /** The system wallpaper shows behind recents and app transitions: keep it the same picture. */
    private fun sysWall(path: String) = Thread {
        runCatching {
            java.io.FileInputStream(path).use {
                android.app.WallpaperManager.getInstance(app).setStream(it, null, true,
                    android.app.WallpaperManager.FLAG_SYSTEM or android.app.WallpaperManager.FLAG_LOCK)
            }
        }
    }.start()

    /** Huge pictures scaled down to just cover the screen (with overscan), so every decode stays cheap. */
    private fun fit(path: String): String = runCatching {
        val m = app.resources.displayMetrics
        val sw = minOf(m.widthPixels, m.heightPixels) * 1.12f
        val sh = maxOf(m.widthPixels, m.heightPixels) * 1.12f
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, b)
        val cover = maxOf(sw / b.outWidth, sh / b.outHeight)
        if (b.outWidth <= 0 || cover >= 0.8f) return path
        var sample = 1
        while (b.outWidth / (sample * 2) >= sw && b.outHeight / (sample * 2) >= sh) sample *= 2
        val src = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
        val k = maxOf(sw / src.width, sh / src.height)
        val out = Bitmap.createScaledBitmap(src, (src.width * k).toInt(), (src.height * k).toInt(), true)
        clean("fit-")
        val f = File(app.filesDir, "fit-${System.currentTimeMillis()}.jpg")
        f.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 94, it) }
        if (out !== src) out.recycle()
        src.recycle()
        f.absolutePath
    }.getOrDefault(path)

    /**
     * Pre-blurred copy for panel backdrops: down to 135px, a three-pass box blur
     * (close to a Gaussian), then bilinear up to 540px. Stretching a 34px copy
     * instead left a crease at every source pixel, a faint grid through the frost.
     */
    private fun blur(path: String): String? = runCatching {
        val src = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = 4 })
        val w = 135
        val h = (135f * src.height / src.width).toInt().coerceAtLeast(1)
        val mid = Bitmap.createScaledBitmap(src, w, h, true).copy(Bitmap.Config.ARGB_8888, true)
        val px = IntArray(w * h).also { mid.getPixels(it, 0, w, 0, 0, w, h) }
        repeat(3) { boxBlur(px, w, h, 5) }
        mid.setPixels(px, 0, w, 0, 0, w, h)
        val big = Bitmap.createScaledBitmap(mid, 540, (540f * h / w).toInt(), true)
        clean("blur-"); clean("frost-")
        val out = File(app.filesDir, "frost-${System.currentTimeMillis()}.jpg")
        out.outputStream().use { big.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        listOf(src, mid, big).distinct().forEach { it.recycle() }
        out.absolutePath
    }.getOrNull()

    /** One horizontal and one vertical running-sum box blur of radius [r], in place; edges clamp. */
    private fun boxBlur(px: IntArray, w: Int, h: Int, r: Int) {
        val tmp = IntArray(px.size)
        fun pass(from: IntArray, to: IntArray, len: Int, lines: Int, step: Int, stride: Int) {
            val n = 2 * r + 1
            for (l in 0 until lines) {
                val base = l * stride
                var sr = 0; var sg = 0; var sb = 0
                for (i in -r..r) { val c = from[base + i.coerceIn(0, len - 1) * step]; sr += c shr 16 and 255; sg += c shr 8 and 255; sb += c and 255 }
                for (i in 0 until len) {
                    to[base + i * step] = (0xFF shl 24) or ((sr / n) shl 16) or ((sg / n) shl 8) or (sb / n)
                    val a = from[base + (i - r).coerceIn(0, len - 1) * step]
                    val b = from[base + (i + r + 1).coerceIn(0, len - 1) * step]
                    sr += (b shr 16 and 255) - (a shr 16 and 255); sg += (b shr 8 and 255) - (a shr 8 and 255); sb += (b and 255) - (a and 255)
                }
            }
        }
        pass(px, tmp, w, h, 1, w) // rows
        pass(tmp, px, h, w, w, 1) // columns
    }

    /** A frost made the old way (named blur-…) is remade once, off the main thread. */
    private fun refreshFrost() {
        val c = Store.cfg.value
        val wall = c.wall ?: return
        if (c.blur == null || !File(c.blur).name.startsWith("blur-") || !File(wall).exists()) return
        work.launch(Dispatchers.IO) {
            val b = blur(wall) ?: return@launch
            withContext(Dispatchers.Main) { if (Store.cfg.value.wall == wall) Store.set(Store.cfg.value.copy(blur = b)) }
        }
    }

    /** Older generated files, keeping recent ones an apply still in flight may use. */
    private fun clean(prefix: String) {
        val old = System.currentTimeMillis() - 120_000
        app.filesDir.listFiles { f -> f.name.startsWith(prefix) && f.lastModified() < old }?.forEach { it.delete() }
    }

    /** ML Kit subject segmentation, on device. The model may still be downloading: retry for a minute. */
    private suspend fun cut(wallPath: String): Pair<String, List<Double>> {
        val seg = SubjectSegmentation.getClient(SubjectSegmenterOptions.Builder().enableForegroundBitmap().build())
        try {
            runCatching { ModuleInstall.getClient(app).installModules(ModuleInstallRequest.newBuilder().addApi(seg).build()).await() }
                .onFailure { throw Exception("model download failed: ${it.message}") }
            val bmp = withContext(Dispatchers.IO) { decode(wallPath) } ?: throw Exception("cannot read image")
            var attempt = 0
            while (true) {
                try {
                    val fg = seg.process(InputImage.fromBitmap(bmp, 0)).await().foregroundBitmap
                        ?: throw Exception("no subject found in this wallpaper")
                    return withContext(Dispatchers.IO) {
                        app.filesDir.listFiles { f -> f.name.startsWith("subject-") }?.forEach { it.delete() }
                        val out = File(app.filesDir, "subject-${System.currentTimeMillis()}.png")
                        out.outputStream().use { fg.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        val rows = Store.coverage(fg)
                        fg.recycle(); bmp.recycle()
                        out.absolutePath to rows
                    }
                } catch (e: MlKitException) {
                    if (e.errorCode != MlKitException.UNAVAILABLE || ++attempt >= 20) {
                        bmp.recycle()
                        throw Exception(if (e.errorCode == MlKitException.UNAVAILABLE) "model still downloading, try again in a minute" else e.message)
                    }
                    delay(3000)
                }
            }
        } finally {
            seg.close()
        }
    }

    /**
     * A picture for one app's icon: centre square, 256 px, saved once, so the
     * drawer never decodes a whole photo per icon.
     */
    suspend fun iconFrom(uri: Uri, pkg: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = app.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            var sample = 1
            while (minOf(o.outWidth, o.outHeight) / (sample * 2) >= 256) sample *= 2
            val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })!!
            val side = minOf(b.width, b.height)
            val sq = Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
            val out = Bitmap.createScaledBitmap(sq, 256, 256, true)
            val dir = File(app.filesDir, "icons").apply { mkdirs() }
            dir.listFiles { f -> f.name.startsWith("$pkg-") }?.forEach { it.delete() }
            // a fresh name each time: AppIcon remembers its decode by path
            val f = File(dir, "$pkg-${System.currentTimeMillis()}.png")
            f.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
            f.absolutePath
        }.getOrNull()
    }

    private fun decode(path: String): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val b = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val side = maxOf(b.width, b.height)
        if (side <= MAX_SIDE) return b
        val k = MAX_SIDE.toFloat() / side
        return Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true).also { if (it !== b) b.recycle() }
    }
}
