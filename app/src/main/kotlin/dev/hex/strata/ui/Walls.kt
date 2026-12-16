package dev.hex.strata.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.hex.strata.Frac
import dev.hex.strata.Pal
import dev.hex.strata.Store
import dev.hex.strata.Wall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Thumbnails decoded at thumbnail size only, files or URLs, kept while browsing. */
internal object Thumbs {
    val cache = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    suspend fun load(src: String): ImageBitmap? = cache.get(src) ?: withContext(Dispatchers.IO) {
        runCatching {
            val bytes = if (src.startsWith("http")) get(src) else File(src).readBytes()
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            var s = 1
            while (o.outWidth / (s * 2) >= 240) s *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })?.asImageBitmap()
        }.getOrNull()?.also { cache.put(src, it) }
    }
}

private fun get(url: String): ByteArray {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 8000
    c.readTimeout = 15000
    c.setRequestProperty("User-Agent", "Strata launcher")
    try {
        if (c.responseCode != 200) throw Exception("http ${c.responseCode}")
        return c.inputStream.use { it.readBytes() }
    } finally { c.disconnect() }
}

@Composable
private fun Thumb(src: String, selected: Boolean, p: Pal, have: Boolean = false, onLong: (() -> Unit)? = null, onTap: () -> Unit) {
    var img by remember(src) { mutableStateOf(Thumbs.cache.get(src)) }
    LaunchedEffect(src) { if (img == null) img = Thumbs.load(src) }
    Box(
        Modifier.aspectRatio(0.5f).clip(RoundedCornerShape(14.dp))
            .border(if (selected) 2.dp else 1.dp, if (selected) p.primary.c() else p.muted.c().copy(alpha = 0.2f), RoundedCornerShape(14.dp))
            .background(p.muted.c().copy(alpha = 0.1f))
            .pointerInput(onLong) { detectTapGestures(onLongPress = onLong?.let { l -> { l() } }, onTap = { onTap() }) },
    ) {
        img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (have || selected) Text(
            if (selected) T.k(LocalLook.current, "使用中", "in use") else "✓",
            Modifier.align(Alignment.TopEnd).padding(6.dp).background(p.bg.c().copy(alpha = 0.75f), RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
            style = T.mono(LocalLook.current, 10f, p.primary.c()),
        )
    }
}

private data class Hit(val id: String, val thumb: String, val full: String, val res: String) {
    val ext get() = full.substringAfterLast('.', "jpg").let { ".$it" }
}

/** 壁 — wallpaper picker: your own collection plus wallhaven search. */
@Composable
fun WallsScreen(close: () -> Unit) {
    val c by Store.cfg.collectAsState()
    val source by Wall.source.collectAsState()
    val src = source ?: Store.cfg.value.wall
    val p = c.pal
    var doomed by remember { mutableStateOf<File?>(null) }
    val look = LocalLook.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val pager = rememberPagerState { 2 }
    var busy by remember { mutableStateOf<String?>(null) }
    var mine by remember { mutableStateOf(listOf<File>()) }
    fun reload() = scope.launch {
        mine = withContext(Dispatchers.IO) {
            val saved = Wall.dir.listFiles { f -> f.name.matches(Regex("(?i).*\\.(jpe?g|png|webp)$")) }?.sortedByDescending { it.lastModified() } ?: emptyList()
            // the one in use always shows first, wherever it came from (a picked file, an import)
            val cur = src?.let(::File)?.takeIf { it.exists() && saved.none { s -> s.path == it.path } }
            listOfNotNull(cur) + saved
        }
    }
    LaunchedEffect(Unit) { reload() }

    fun apply(path: String) = scope.launch {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        busy = "palette · backdrop · cutout…"
        val err = Wall.apply(path)
        busy = err?.let { "depth: $it" }
        if (err == null) close()
    }
    fun download(h: Hit) = scope.launch {
        busy = "downloading ${h.res}…"
        val out = File(Wall.dir, "wh-${h.id}${h.ext}")
        val ok = withContext(Dispatchers.IO) { runCatching { if (!out.exists()) out.writeBytes(get(h.full)) }.isSuccess }
        if (!ok) { busy = "download failed"; return@launch }
        reload()
        apply(out.absolutePath)
    }

    Column(Modifier.fillMaxSize().background(p.bg.c()).statusBarsPadding().navigationBarsPadding().padding(14.dp, 10.dp, 14.dp, 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Icon(
                androidx.compose.material.icons.Icons.AutoMirrored.Rounded.ArrowBack, "Back",
                Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape).noRippleClick { close() }.padding(12.dp),
                tint = p.fg.c(),
            )
            if (look.kanji) { Mark("壁", p.primary.c(), 24f); Spacer(Modifier.width(12.dp)) }
            Text("WALLPAPERS", style = T.eyebrow(look, p.muted.c(), 1.2f))
            Spacer(Modifier.weight(1f))
            for ((i, name) in listOf("MINE", "WALLHAVEN").withIndex()) {
                val on = pager.currentPage == i
                Text(
                    name,
                    Modifier.padding(start = 6.dp).clip(RoundedCornerShape(T.radius(look) - 2.dp))
                        .background(p.primary.c().copy(alpha = if (on) T.selectedFill else 0.04f))
                        .border(1.dp, if (on) p.primary.c() else p.muted.c().copy(alpha = 0.3f), RoundedCornerShape(T.radius(look) - 2.dp))
                        .noRippleClick { scope.launch { pager.animateScrollToPage(i) } }.padding(horizontal = 10.dp, vertical = 7.dp),
                    style = T.eyebrow(look, if (on) p.fg.c() else p.muted.c(), 0.9f),
                )
            }
        }
        busy?.let { b ->
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!b.contains("failed") && !b.startsWith("depth")) CircularProgressIndicator(Modifier.padding(end = 10.dp).size(12.dp), color = p.primary.c(), strokeWidth = 1.5.dp)
                Text(b, style = T.mono(look, 11f, p.primary.c()))
            }
        }
        Spacer(Modifier.height(12.dp))
        HorizontalPager(pager, Modifier.weight(1f)) { page ->
            if (page == 0) {
                if (mine.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("no wallpapers yet · search wallhaven →", style = T.mono(look, 12f, p.muted.c()))
                } else LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(mine, key = { it.path }) { f ->
                        Box {
                            Thumb(f.path, f.path == src, p, onLong = { if (f.parentFile == Wall.dir) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); doomed = f } }) { if (doomed == f) doomed = null else apply(f.path) }
                            if (doomed == f) Text(
                                "DELETE",
                                Modifier.align(Alignment.Center).clip(RoundedCornerShape(10.dp)).background(p.urgent.c()).noRippleClick {
                                    f.delete(); Thumbs.cache.remove(f.path); doomed = null; reload()
                                }.padding(horizontal = 14.dp, vertical = 9.dp),
                                style = T.eyebrow(look, p.bg.c(), 0.9f),
                            )
                        }
                    }
                }
            } else Wallhaven(p, mine.map { it.name.substringBeforeLast('.') }.toSet()) { download(it) }
        }
    }
}

private const val CLEAN = "-ecchi -lingerie -bikini -swimwear -underwear -panties -nude -cleavage -sexy -stockings -feet -thighs -ass -breasts"

/** wallhaven.cc search: safe-for-work only, portrait, at least screen size. */
@Composable
private fun Wallhaven(p: Pal, have: Set<String>, pick: (Hit) -> Unit) {
    val look = LocalLook.current
    val scope = rememberCoroutineScope()
    val hits = remember { mutableStateListOf<Hit>() }
    var q by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("toplist") }
    var page by remember { mutableIntStateOf(1) }
    var loading by remember { mutableStateOf(false) }
    var end by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val grid = rememberLazyGridState()

    fun more() {
        if (loading || end) return
        loading = true
        scope.launch {
            // SFW only; wallhaven's SFW still lets suggestive art through, so those tags are excluded too
            val params = mapOf(
                "q" to "$q $CLEAN".trim(), "categories" to "110", "purity" to "100", "ratios" to "portrait",
                "atleast" to "1080x2160", "sorting" to if (q.isNotEmpty() && sort == "toplist") "relevance" else sort, "page" to "$page",
            ).entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
            runCatching {
                val body = withContext(Dispatchers.IO) { String(get("https://wallhaven.cc/api/v1/search?$params")) }
                val data = JSONObject(body).getJSONArray("data")
                if (data.length() == 0) end = true
                for (i in 0 until data.length()) {
                    val d = data.getJSONObject(i)
                    if (d.optString("purity") == "sfw" && hits.none { it.id == d.getString("id") }) hits += Hit(d.getString("id"), d.getJSONObject("thumbs").getString("small"), d.getString("path"), d.optString("resolution"))
                }
                page++
            }.onFailure { error = it.message }
            loading = false
        }
    }
    fun search() { hits.clear(); page = 1; end = false; error = null; scope.launch { grid.scrollToItem(0) }; more() }
    LaunchedEffect(Unit) { more() }
    LaunchedEffect(grid) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { if (it > hits.size - 9) more() }
    }

    Column {
        Row(
            Modifier.fillMaxWidth().background(p.bg.c().copy(alpha = 0.62f), RoundedCornerShape(T.radius(look)))
                .border(1.dp, p.muted.c().copy(alpha = 0.25f), RoundedCornerShape(T.radius(look))).padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Mark("探", p.primary.c(), 14f)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                if (q.isEmpty()) Text("search wallhaven…", style = T.mono(look, 13f, p.muted.c()))
                BasicTextField(
                    q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, textStyle = T.mono(look, 13f, p.fg.c()), cursorBrush = SolidColor(p.primary.c()),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { search() }),
                )
            }
        }
        Row(Modifier.padding(top = 8.dp)) {
            for ((k, name) in listOf("toplist" to "TOP", "hot" to "HOT", "random" to "RANDOM", "date_added" to "LATEST")) {
                val on = sort == k
                Text(
                    name,
                    Modifier.padding(end = 6.dp).clip(RoundedCornerShape(T.radius(look) - 2.dp))
                        .background(p.primary.c().copy(alpha = if (on) T.selectedFill else 0.04f))
                        .border(1.dp, if (on) p.primary.c() else p.muted.c().copy(alpha = 0.3f), RoundedCornerShape(T.radius(look) - 2.dp))
                        .noRippleClick { if (!on) { sort = k; search() } }.padding(horizontal = 10.dp, vertical = 6.dp),
                    style = T.eyebrow(look, if (on) p.fg.c() else p.muted.c(), 0.85f),
                )
            }
        }
        error?.let { Text("wallhaven: $it", Modifier.padding(top = 8.dp), style = T.mono(look, 11f, p.urgent.c())) }
        Spacer(Modifier.height(10.dp))
        LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), state = grid, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(hits, key = { it.id }) { h -> Thumb(h.thumb, false, p, have = "wh-${h.id}" in have) { pick(h) } }
        }
    }
}

/**
 * 切 — frame the wallpaper: drag to pan, pinch to zoom. The live preview is
 * the real scene, so the cutout and the clock are seen exactly as they'll be.
 */
@Composable
fun CropScreen(close: () -> Unit) {
    val c0 = remember { Store.cfg.value }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val p = c0.pal
    val look = LocalLook.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var x by remember { mutableDoubleStateOf(c0.wallX) }
    var y by remember { mutableDoubleStateOf(c0.wallY) }
    var zoom by remember { mutableDoubleStateOf(c0.wallZoom) }
    // the picture's size, so a drag moves it 1:1 with the finger
    val img = remember {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching {
            if (c0.wall != null) BitmapFactory.decodeFile(c0.wall, o)
            else ctx.assets.open("wall/wall.jpg").use { BitmapFactory.decodeStream(it, null, o) }
        }
        if (o.outWidth > 0) o.outWidth.toFloat() to o.outHeight.toFloat() else null
    }
    // parallax off while framing: the picture must hold still under the finger
    val preview = c0.copy(wallX = x, wallY = y, wallZoom = zoom, parallax = 0.0)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val sw = constraints.maxWidth.toFloat()
        val sh = constraints.maxHeight.toFloat()
        // alignment runs -1..1 across the part that hangs off screen: one px of drag is 2/overflow
        fun per(screen: Float, side: Float, cover: Float): Float { val over = side * cover - screen; return if (over < 1) 0f else 2 / over }
        Box(
            Modifier.fillMaxSize().pointerInput(sw, sh, img) {
                detectTransformGestures { _, pan, k, _ ->
                    zoom = (zoom * k).coerceIn(1.0, 3.0)
                    val (iw, ih) = img ?: (sw to sh)
                    val cover = maxOf(sw / iw, sh / ih) * zoom.toFloat()
                    // finger right → show more of the left
                    x = (x - pan.x * per(sw, iw, cover)).coerceIn(-1.0, 1.0)
                    y = (y - pan.y * per(sh, ih, cover)).coerceIn(-1.0, 1.0)
                }
            },
        ) {
            DepthScene(preview, middleInFront = clockBuried(preview, sw, sh, androidx.compose.ui.platform.LocalDensity.current.density, null), middle = { Box(Modifier.fillMaxSize()) { PlacedAt(c0.placeOf("clock", true)!!) { BigClock(c0.clockStyle, c0.clockScale.toFloat(), date = true, opts = c0.styles(true)["clock"]) } } })
        }
        Text(
            "drag to move · pinch to zoom · ${"%.1f".format(zoom)}×",
            Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 10.dp)
                .background(p.bg.c().copy(alpha = 0.7f), RoundedCornerShape(T.radius(look))).padding(horizontal = 12.dp, vertical = 6.dp),
            style = T.mono(look, 11f, p.fg.c()),
        )
        Row(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp).fillMaxWidth()
                .background(p.bg.c().copy(alpha = 0.8f), RoundedCornerShape(T.radius(look))).padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            EditTool("戻", "reset", p) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); x = 0.0; y = 0.0; zoom = 1.0 }
            EditTool("消", "cancel", p, onTap = close)
            EditTool("完", "done", p, strong = true) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                scope.launch { Store.set(Store.cfg.value.copy(wallX = x, wallY = y, wallZoom = zoom)); close() }
            }
        }
    }
}
