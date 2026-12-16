package dev.hex.strata

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.pow

/**
 * The one settings store. Home, lock and bar all run in this process now, so
 * they share [cfg] directly: no reloads between engines, no stale copies.
 */
object Store {
    private lateinit var app: Context
    private val p: SharedPreferences by lazy { app.getSharedPreferences("strata", Context.MODE_PRIVATE) }

    private val _cfg = MutableStateFlow(Cfg())
    val cfg: StateFlow<Cfg> = _cfg

    /** Call once from Application.onCreate: settings are read before anything draws. */
    fun init(ctx: Context) {
        app = ctx.applicationContext
        importFlutter()
        p.getString("cfg", null)?.let { raw ->
            runCatching { _cfg.value = Cfg.fromJson(JSONObject(raw)) }
        }
    }

    /**
     * Once, on the first start after replacing the Flutter app (same app id, so
     * its files are still here): carry its settings, lists and vault across.
     */
    private fun importFlutter() {
        if (p.getBoolean("imported", false)) return
        val f = app.getSharedPreferences("FlutterSharedPreferences", 0)
        val e = p.edit().putBoolean("imported", true)
        if (p.getString("cfg", null) == null) {
            for (k in listOf("cfg", "ws", "freq", "vault")) f.getString("flutter.$k", null)?.let { e.putString(k, it) }
            for (k in listOf("hidden", "pinned", "recent", "ccTiles")) flutterList(f.getString("flutter.$k", null))?.let { e.putString(k, JSONArray(it).toString()) }
            // its setup page was already seen
            if (f.contains("flutter.cfg")) e.putBoolean("setupSeen", true)
        }
        e.commit()
    }

    /** shared_preferences string lists: a marker, then JSON (new) or a serialized Java list (old). */
    internal fun flutterList(raw: String?): List<String>? {
        if (raw == null) return null
        val mark = "VGhpcyBpcyB0aGUgcHJlZml4IGZvciBhIGxpc3Qu"
        if (!raw.startsWith(mark)) return null
        val rest = raw.removePrefix(mark)
        return runCatching {
            if (rest.startsWith("!")) JSONArray(rest.substring(1)).let { a -> (0 until a.length()).map { a.getString(it) } }
            else java.io.ObjectInputStream(android.util.Base64.decode(rest, 0).inputStream()).use { (it.readObject() as List<*>).map { x -> x.toString() } }
        }.getOrNull()
    }

    suspend fun set(c: Cfg, recolor: Boolean = false) {
        _cfg.value = c
        save()
        if (recolor) {
            // the palette lands on whatever is current by then, so a toggle flipped meanwhile isn't undone
            val pal = resolvePal(c)
            _cfg.value = _cfg.value.copy(pal = pal)
            save()
        }
    }

    // writes are coalesced: a slider dragged or a field typed into saves once it settles, off the main thread
    private val io = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    private var pending: kotlinx.coroutines.Job? = null
    private fun save() {
        pending?.cancel()
        pending = io.launch { kotlinx.coroutines.delay(300); write() }
    }
    private fun write() { p.edit().putString("cfg", _cfg.value.toJson().toString()).apply() }

    /** Write now (leaving a screen, going to the background). */
    fun flush() { if (pending?.isActive == true) { pending?.cancel(); write() } }

    /** Show a value while a slider moves, without writing it: [set] saves on release. */
    fun preview(c: Cfg) { _cfg.value = c }

    /** Change settings in place from UI code. */
    suspend fun update(recolor: Boolean = false, f: (Cfg) -> Cfg) = set(f(_cfg.value), recolor)

    /** A one-time tip: true the first [times] times it is asked for, then never. */
    fun tip(key: String, times: Int = 3): Boolean {
        val n = p.getInt("tip.$key", 0)
        if (n >= times) return false
        p.edit().putInt("tip.$key", n + 1).apply()
        return true
    }

    // ---- wallpaper ----

    private fun wallBytes(c: Cfg): ByteArray =
        if (c.wall == null) app.assets.open("wall/wall.jpg").use { it.readBytes() } else File(c.wall).readBytes()

    suspend fun resolvePal(c: Cfg): Pal = when (c.colorMode) {
        ColorMode.ryoku -> Pal.ryoku
        ColorMode.custom -> Pal.fromSeed(c.seed)
        ColorMode.wallpaper -> withContext(Dispatchers.Default) { Pal.fromSeed(seedFromImage(wallBytes(c))) }
    }

    /** Brightness of the wallpaper on the 40×10 depth grid (perceptual L*), plus its aspect. */
    suspend fun lumGrid(bytes: ByteArray): List<Double> = withContext(Dispatchers.Default) {
        // decoded near the 60 px it's sampled at: a 4K wall at full size is 30+ MB for nothing
        val probe = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, probe)
        var k = 1
        while (probe.outWidth / (k * 2) >= 240) k *= 2
        val full = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = k })
        val w = 60
        val h = maxOf(1, full.height * w / full.width)
        val img = Bitmap.createScaledBitmap(full, w, h, true)
        val aspect = full.width.toDouble() / full.height
        if (img !== full) full.recycle()
        val px = IntArray(w * h).also { img.getPixels(it, 0, w, 0, 0, w, h) }
        img.recycle()
        fun lin(c: Int): Double {
            val v = c / 255.0
            return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        val out = DoubleArray(401)
        val n = IntArray(400)
        for (y in 0 until h) {
            val r = (y * 40 / h).coerceIn(0, 39)
            for (x in 0 until w) {
                val c = (x * 10 / w).coerceIn(0, 9)
                val q = px[y * w + x]
                val l = 0.2126 * lin((q shr 16) and 0xFF) + 0.7152 * lin((q shr 8) and 0xFF) + 0.0722 * lin(q and 0xFF)
                out[r * 10 + c] += if (l <= 0.008856) l * 9.033 else 1.16 * l.pow(1.0 / 3) - 0.16
                n[r * 10 + c]++
            }
        }
        for (k in 0 until 400) out[k] = if (n[k] == 0) 0.0 else out[k] / n[k]
        out[400] = aspect
        out.toList()
    }

    /** Brightness grid for a wallpaper set before it was measured. */
    suspend fun migrateLum() {
        val c = _cfg.value
        if (!c.needsLum) return
        runCatching {
            val g = lumGrid(withContext(Dispatchers.IO) { wallBytes(c) })
            if (_cfg.value.wall == c.wall) set(_cfg.value.copy(wallLum = g))
        }
    }

    /**
     * Subject coverage on the 40×10 grid (+ aspect), so the clock can tell
     * whether one of its digits would be buried. Measured once per cutout,
     * the bundled one included, then saved.
     */
    suspend fun migrateDepth() {
        val c = _cfg.value
        if (c.subjectRows.size == 401) return
        val g = withContext(Dispatchers.IO) {
            runCatching {
                val o = BitmapFactory.Options().apply { inSampleSize = 4 }
                val b = when {
                    c.subject != null && File(c.subject).exists() -> BitmapFactory.decodeFile(c.subject, o)
                    c.bundled -> app.assets.open("wall/subject.png").use { BitmapFactory.decodeStream(it, null, o) }
                    else -> null
                } ?: return@runCatching null
                coverage(b).also { b.recycle() }
            }.getOrNull()
        } ?: return
        if (_cfg.value.subject == c.subject && _cfg.value.wall == c.wall) set(_cfg.value.copy(subjectRows = g))
    }

    fun coverage(fg: Bitmap): List<Double> {
        val rows = 40
        val cols = 10
        val out = ArrayList<Double>(rows * cols + 1)
        val px = IntArray(fg.width)
        val hit = IntArray(cols)
        val tot = IntArray(cols)
        for (r in 0 until rows) {
            hit.fill(0); tot.fill(0)
            val y0 = r * fg.height / rows
            val y1 = maxOf(y0 + 1, (r + 1) * fg.height / rows)
            var y = y0
            while (y < y1) {
                fg.getPixels(px, 0, fg.width, 0, y, fg.width, 1)
                val step = maxOf(1, fg.width / 120)
                var x = 0
                while (x < fg.width) {
                    val c = (x * cols / fg.width).coerceAtMost(cols - 1)
                    if ((px[x] ushr 24) > 128) hit[c]++
                    tot[c]++
                    x += step
                }
                y += maxOf(1, (y1 - y0) / 6)
            }
            for (c in 0 until cols) out += if (tot[c] == 0) 0.0 else hit[c].toDouble() / tot[c]
        }
        out += fg.width.toDouble() / fg.height // aspect, to map the grid onto the screen
        return out
    }

    // ---- lists ----

    private fun strings(key: String): List<String>? = p.getString(key, null)?.let { raw ->
        runCatching { JSONArray(raw).let { a -> List(a.length()) { a.getString(it) } } }.getOrNull()
    }

    private fun putStrings(key: String, v: List<String>) = p.edit().putString(key, JSONArray(v).toString()).apply()

    var pins: List<String>
        get() = strings("pinned") ?: emptyList()
        set(v) = putStrings("pinned", v)

    var recents: List<String>
        get() = strings("recent") ?: emptyList()
        set(v) = putStrings("recent", v)

    var hidden: List<String>
        get() = strings("hidden") ?: emptyList()
        set(v) = putStrings("hidden", v)

    /** Control center tiles in order; null = the default set. */
    var ccTiles: List<String>?
        get() = strings("ccTiles")
        set(v) = if (v == null) p.edit().remove("ccTiles").apply() else putStrings("ccTiles", v)

    /** Workspaces after the main one: each a list of package names. */
    var workspaces: List<List<String>>
        get() = p.getString("ws", null)?.let { raw ->
            runCatching {
                val a = JSONArray(raw)
                List(a.length()) { i -> a.getJSONArray(i).let { w -> List(w.length()) { w.getString(it) } } }
            }.getOrNull()
        } ?: listOf(emptyList())
        set(v) = p.edit().putString("ws", JSONArray(v.map { JSONArray(it) }).toString()).apply()

    /** Launch counts per package, for the drawer's frequent strip. */
    var freq: Map<String, Int>
        get() = p.getString("freq", null)?.let { raw ->
            runCatching { JSONObject(raw).let { o -> o.keys().asSequence().associateWith { o.getInt(it) } } }.getOrNull()
        } ?: emptyMap()
        set(v) = p.edit().putString("freq", JSONObject(v).toString()).apply()

    // ---------------------------------------------------------- export / import

    /**
     * Everything that makes the setup yours, as one zip the user keeps wherever they like:
     * settings, dock, workspaces, launch counts, tile order, and every file the settings point
     * at (wallpaper, cutout, backdrop, app pictures). The vault and the hidden list stay out:
     * a file anyone can open must not say what is hidden or hold the secret's hash.
     */
    fun export(out: java.io.OutputStream) {
        flush()
        val o = JSONObject()
            .put("format", 1)
            .put("dir", app.filesDir.absolutePath)
        for (k in listOf("cfg", "ws", "freq", "pinned", "recent", "ccTiles")) p.getString(k, null)?.let { o.put(k, it) }
        java.util.zip.ZipOutputStream(out).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("strata.json")); z.write(o.toString().toByteArray()); z.closeEntry()
            val root = app.filesDir
            // only what the settings point at: no stale copies, no libraries' own files
            val said = listOf("cfg", "ws", "pinned", "recent", "ccTiles").mapNotNull { p.getString(it, null) }.joinToString("\n").replace("\\/", "/")
            root.walkTopDown().filter { it.isFile && said.contains(it.absolutePath) }.forEach { f ->
                z.putNextEntry(java.util.zip.ZipEntry("files/" + f.relativeTo(root).invariantSeparatorsPath))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
    }

    /** Reads a zip made by [export]; returns an error line, or null. The vault and hidden list are left as they are. */
    fun import(input: java.io.InputStream): String? = runCatching {
        val root = app.filesDir.canonicalFile
        var meta: JSONObject? = null
        java.util.zip.ZipInputStream(input).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                when {
                    e.name == "strata.json" -> meta = JSONObject(z.readBytes().decodeToString())
                    e.name.startsWith("files/") && !e.isDirectory -> {
                        // never outside our own files, whatever the zip says
                        val dest = java.io.File(root, e.name.removePrefix("files/")).canonicalFile
                        if (!dest.path.startsWith(root.path + java.io.File.separator)) continue
                        dest.parentFile?.mkdirs()
                        dest.outputStream().use { z.copyTo(it) }
                    }
                }
            }
        }
        val m = meta ?: return "not a Strata backup"
        val old = m.optString("dir")
        val e = p.edit()
        for (k in listOf("cfg", "ws", "freq", "pinned", "recent", "ccTiles")) {
            if (!m.has(k)) continue
            // file paths in the settings point into the old install's folder: move them to this one
            var v = m.getString(k)
            if (old.isNotEmpty() && old != root.path) v = v.replace(old.replace("/", "\\/"), root.path.replace("/", "\\/")).replace(old, root.path)
            e.putString(k, v)
        }
        e.commit()
        p.getString("cfg", null)?.let { raw -> _cfg.value = Cfg.fromJson(JSONObject(raw)) }
        null
    }.getOrElse { it.message ?: "import failed" }
}
