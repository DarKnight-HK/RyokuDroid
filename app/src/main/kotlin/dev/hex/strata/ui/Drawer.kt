package dev.hex.strata.ui

import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.size
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hex.strata.App
import dev.hex.strata.Cfg
import dev.hex.strata.Pal
import kotlinx.coroutines.launch

/** Drawer categories, from ApplicationInfo.category (no permission, no guessing). */
data class Cat(val name: String, val jp: String, val ids: Set<Int>)

val cats = listOf(
    Cat("all", "全", emptySet()),
    Cat("social", "話", setOf(4)),
    Cat("media", "映", setOf(1, 2, 3)),
    Cat("games", "遊", setOf(0)),
    Cat("tools", "具", setOf(5, 6, 7, 8)),
    Cat("other", "他", setOf(-1)),
)

/** Things search can run besides apps: (name, settings panel, glyph). */
private val actions = listOf(
    Triple("wifi", "internet", "󰖩"),
    Triple("bluetooth", "bluetooth", "󰂯"),
    Triple("hotspot", "hotspot", "󰀂"),
    Triple("location", "location", "󰍎"),
    Triple("sound", "volume", "󰕾"),
    Triple("display", "display", "󰃟"),
    Triple("battery", "battery", "󰁹"),
    Triple("settings", "settings", "󰒓"),
)

/** Open a system settings panel by short name. */
fun openPanel(ctx: android.content.Context, name: String) {
    val action = when (name) {
        "wifi" -> Settings.Panel.ACTION_WIFI
        "internet" -> Settings.Panel.ACTION_INTERNET_CONNECTIVITY
        "volume" -> Settings.Panel.ACTION_VOLUME
        "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
        "display" -> Settings.ACTION_DISPLAY_SETTINGS
        "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
        "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
        "hotspot" -> "android.settings.TETHER_SETTINGS"
        else -> Settings.ACTION_SETTINGS
    }
    runCatching { ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { ctx.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Prefix beats substring beats a fuzzy in-order match; 0 = no match. */
fun score(text: String, q: String): Int {
    val t = text.lowercase()
    if (t.startsWith(q)) return 1000 - t.length
    val idx = t.indexOf(q)
    if (idx >= 0) return 700 - idx + if (idx > 0 && t[idx - 1] == ' ') 50 else 0
    var ti = 0
    var s = 0
    for (c in q) {
        val f = t.indexOf(c, ti)
        if (f < 0) return 0
        s += 10 - (f - ti).coerceIn(0, 9)
        ti = f + 1
    }
    return s
}

private fun letterOf(a: App): String {
    val c = a.label.firstOrNull()?.uppercaseChar() ?: '#'
    return if (c in 'A'..'Z') c.toString() else "#"
}

private const val ROW_H = 58

/**
 * The ryoku drawer: category pages swiped sideways, a frequent strip, rows
 * or a grid, an A–Z strip the thumb slides along, and search at the bottom
 * that also runs system actions.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Drawer(
    apps: List<App>,
    frequent: List<App>,
    cfg: Cfg,
    modifier: Modifier,
    launch: (App, Rect?) -> Unit,
    menu: (App) -> Unit,
    onHeaderDrag: (Float) -> Unit,
    onHeaderDragEnd: (Float) -> Unit,
    open: () -> Boolean = { true },
) {
    val p = cfg.pal
    val look = LocalLook.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var q by remember { mutableStateOf("") }
    var scrub by remember { mutableStateOf<String?>(null) }
    // per-category lists, worked out once per app list rather than on every recomposition
    val byCat = remember(apps) { cats.indices.map { i -> if (i == 0) apps else apps.filter { it.category in cats[i].ids } } }
    fun inCat(i: Int) = byCat[i]
    // tabs off: one page, every app
    val vis = (0 until if (cfg.drawerTabs) cats.size else 1).filter { it == 0 || inCat(it).isNotEmpty() }
    val pager = rememberPagerState { vis.size }
    // one list position per category, made up front so the A–Z strip always has one to drive
    val lists = cats.indices.map { rememberLazyListState() }
    val cat = vis.getOrElse(pager.currentPage) { 0 }
    val needle = q.trim().lowercase()
    val searching = needle.isNotEmpty()
    // parked, not destroyed: each open starts fresh, at the top of All with no search
    // read in a flow, not as a parameter: opening must not recompose the drawer in its first frame
    LaunchedEffect(Unit) {
        snapshotFlow { open() }.collectLatest { o ->
            if (!o) {
                q = ""; scrub = null; focus.clearFocus()
                pager.scrollToPage(0)
                lists.forEach { it.scrollToItem(0) }
            }
        }
    }

    // home hides the status bar, so its inset reads zero there: pad by the bar's height regardless
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    val bar = androidx.compose.foundation.layout.WindowInsets.statusBarsIgnoringVisibility
    Column(modifier.fillMaxSize().windowInsetsPadding(bar).padding(top = 6.dp).imePadding().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 14.dp)) {
        // header and tabs: dragging here closes
        Column(
            Modifier.fillMaxWidth().pointerInput(Unit) {
                // a flick down closes, not just a drag past halfway
                val vt = androidx.compose.ui.input.pointer.util.VelocityTracker()
                detectVerticalDragGestures(
                    onDragStart = { vt.resetTracking() },
                    onDragEnd = { onHeaderDragEnd(vt.calculateVelocity().y) },
                    onDragCancel = { onHeaderDragEnd(0f) }, // settles by position: never parked half-way
                ) { ch, dy -> vt.addPosition(ch.uptimeMillis, ch.position); onHeaderDrag(dy) }
            }.padding(bottom = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(36.dp, 3.dp).background(p.muted.c().copy(alpha = 0.5f)))
            Spacer(Modifier.height(12.dp))
            if (searching) Row(Modifier.fillMaxWidth()) { Eyebrow("search · $needle") }
            else if (cfg.drawerTabs) {
                val chips = rememberLazyListState()
                LaunchedEffect(pager.currentPage) { chips.animateScrollToItem((pager.currentPage - 1).coerceAtLeast(0)) }
                LazyRow(Modifier.fillMaxWidth().height(34.dp), state = chips) {
                    items(vis.size) { k ->
                        val i = vis[k]
                        val on = cat == i
                        Row(
                            Modifier.padding(end = 6.dp).fillMaxHeight()
                                .background(p.primary.c().copy(alpha = if (on) T.selectedFill else 0.04f), RoundedCornerShape(T.radius(look) - 2.dp))
                                .border(1.dp, if (on) p.primary.c() else p.muted.c().copy(alpha = 0.25f), RoundedCornerShape(T.radius(look) - 2.dp))
                                .noRippleClick { scope.launch { pager.animateScrollToPage(k) } }
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Mark(cats[i].jp, if (on) p.primary.c() else p.muted.c(), 12f)
                            Spacer(Modifier.width(7.dp))
                            Text(T.label(look, cats[i].name), style = T.caption(look, if (on) p.fg.c() else p.muted.c(), 0.95f))
                        }
                    }
                }
            }
        }

        Box(Modifier.weight(1f)) {
            if (searching) Results(apps, needle, p, launch, menu) { a -> openPanel(ctx, a); q = ""; focus.clearFocus() }
            else HorizontalPager(pager, Modifier.fillMaxSize(), key = { vis[it] }, flingBehavior = androidx.compose.foundation.pager.PagerDefaults.flingBehavior(pager, snapPositionalThreshold = 0.2f)) { k ->
                val i = vis[k]
                val list = inCat(i)
                val state = lists[i]
                Page(list, if (i == 0 && cfg.drawerFrequent) frequent else emptyList(), cfg, p, state, launch, menu)
            }
            // big letter while scrubbing
            scrub?.let { l ->
                Panel(Modifier.align(Alignment.Center), alpha = 0.85f, padding = PaddingValues(horizontal = 26.dp, vertical = 14.dp)) {
                    Text(l, style = T.mono(look, 44f, p.primary.c(), FontWeight.Bold))
                }
            }
        }

        if (!searching && cfg.drawerLetters) {
            val list = inCat(cat)
            val letters = list.map(::letterOf).distinct()
            val state: LazyListState? = lists[cat]
            val freqRow = if (cat == 0 && cfg.drawerFrequent && frequent.isNotEmpty()) 1 else 0
            if (letters.size >= 2 && state != null) LetterStrip(letters, scrub, p) { l ->
                scrub = l
                if (l != null) {
                    val idx = list.indexOfFirst { letterOf(it) == l }
                    val row = if (cfg.drawerGrid) idx / cfg.drawerColumns.coerceIn(3, 6) else idx
                    if (idx >= 0) scope.launch { state.scrollToItem(row + freqRow) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Search(q, p, { q = it }) {
            val best = apps.maxByOrNull { score(it.label, needle) }?.takeIf { score(it.label, needle) > 0 }
            if (best != null) launch(best, null)
            else actions.firstOrNull { it.first.startsWith(needle) }?.let { openPanel(ctx, it.second) }
                // nothing installed or built in by that name: Go means "find it"
                ?: if (needle.isNotEmpty()) runCatching {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://search?q=" + android.net.Uri.encode(needle) + "&c=apps")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else null
        }
    }
}

@Composable
private fun Page(list: List<App>, frequent: List<App>, cfg: Cfg, p: Pal, state: LazyListState, launch: (App, Rect?) -> Unit, menu: (App) -> Unit) {
    val cols = cfg.drawerColumns.coerceIn(3, 6)
    // a grid is laid out as rows of [cols], all one height, so the A–Z strip can jump straight to a letter
    val rows = if (cfg.drawerGrid) list.chunked(cols) else emptyList()
    LazyColumn(Modifier.fillMaxSize(), state = state) {
        if (frequent.isNotEmpty()) item("freq") { Frequent(frequent, p, launch, menu) }
        if (cfg.drawerGrid) items(rows.size) { r ->
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                for (j in 0 until cols) Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    rows[r].getOrNull(j)?.let { a ->
                        Cell(a, launch, menu) { Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            AppIcon(a, 52.dp)
                            if (cfg.drawerLabels) Text(
                                a.label, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                                style = T.mono(LocalLook.current, 11f, p.fg.c().copy(alpha = 0.9f)),
                                modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
                            )
                        } }
                    }
                }
            }
        } else items(list, key = { it.pkg }) { a -> AppRow(a, p, false, launch, menu) }
    }
}

/** Tap launches (growing out of where it sits), long press opens the menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Cell(a: App, launch: (App, Rect?) -> Unit, menu: (App) -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    // where it sits is only wanted on the tap: keep the layout handle, not a state written every scroll frame
    val at = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    val src = remember { MutableInteractionSource() }
    // the finger's down shows at once: a slight sink, read at draw time so a press never recomposes the list
    val pressed by src.collectIsPressedAsState()
    val sink by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.93f else 1f, androidx.compose.animation.core.spring(stiffness = 1400f), label = "press")
    Box(
        modifier
            .onPlaced { at[0] = it }
            .graphicsLayer { scaleX = sink; scaleY = sink }
            .combinedClickable(src, null, onLongClick = { menu(a) }) {
                launch(a, at[0]?.takeIf { it.isAttached }?.boundsInWindow())
            },
    ) { content() }
}

@Composable
private fun Frequent(apps: List<App>, p: Pal, launch: (App, Rect?) -> Unit, menu: (App) -> Unit) {
    val look = LocalLook.current
    Panel(Modifier.padding(bottom = 10.dp), alpha = 0.45f, padding = PaddingValues(start = 6.dp, end = 6.dp, top = 10.dp, bottom = 6.dp)) {
        Column {
            Text(T.k(look, "FREQUENT · 常用", "FREQUENT"), style = T.eyebrow(look, p.muted.c()), modifier = Modifier.padding(start = 8.dp, bottom = 8.dp))
            Row {
                for (a in apps.take(5)) Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Cell(a, launch, menu) { Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        AppIcon(a, 40.dp)
                        Text(a.label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = T.mono(look, 10f, p.fg.c().copy(alpha = 0.85f)), modifier = Modifier.padding(top = 4.dp))
                    } }
                }
                repeat(5 - apps.size.coerceAtMost(5)) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun AppRow(a: App, p: Pal, cursor: Boolean, launch: (App, Rect?) -> Unit, menu: (App) -> Unit) {
    val look = LocalLook.current
    val tag = cats.drop(1).firstOrNull { a.category in it.ids }
    Cell(a, launch, menu) {
        Row(
            Modifier.fillMaxWidth().height(ROW_H.dp)
                .background(p.primary.c().copy(alpha = if (cursor) T.selectedFill else 0f), RoundedCornerShape(T.radius(look) - 2.dp))
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(2.dp, 22.dp).background(if (cursor) p.primary.c() else Color.Transparent))
            Spacer(Modifier.width(8.dp))
            AppIcon(a, 34.dp)
            Spacer(Modifier.width(14.dp))
            Text(a.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = T.mono(look, 13.5f, p.fg.c().copy(alpha = 0.92f)))
            if (tag != null && look.kanji) Text(tag.jp, style = T.jp(12f, p.muted.c().copy(alpha = 0.7f)))
            Spacer(Modifier.width(6.dp))
        }
    }
}

@Composable
private fun Results(apps: List<App>, q: String, p: Pal, launch: (App, Rect?) -> Unit, menu: (App) -> Unit, act: (String) -> Unit) {
    val look = LocalLook.current
    val found = remember(apps, q) { apps.map { it to score(it.label, q) }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first } }
    val acts = actions.filter { it.first.startsWith(q) }
    val ctx = LocalContext.current
    LazyColumn(Modifier.fillMaxSize()) {
        items(found.size) { i -> AppRow(found[i], p, i == 0, launch, menu) }
        items(acts) { a ->
            Row(Modifier.fillMaxWidth().height(ROW_H.dp).noRippleClick { act(a.second) }, verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) { Text(a.third, style = T.digits(20f, p.primary.c())) }
                Spacer(Modifier.width(10.dp))
                Text(a.first, Modifier.weight(1f), style = T.mono(look, 15f, p.fg.c()))
                Text("ACTION", style = T.eyebrow(look, p.muted.c(), 0.85f))
                Spacer(Modifier.width(8.dp))
            }
        }
        // nothing installed by that name: offer to go and find it, not a dead end
        if (found.isEmpty()) {
            item {
                if (acts.isEmpty()) Text("no app called \"$q\"", Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 8.dp), textAlign = TextAlign.Center, style = T.mono(look, 12f, p.muted.c()))
            }
            for ((label, uri, glyph) in listOf(
                Triple("Find \"$q\" in Play Store", "market://search?q=" + android.net.Uri.encode(q) + "&c=apps", "󰓜"),
                Triple("Search the web for \"$q\"", "https://www.google.com/search?q=" + android.net.Uri.encode(q), "󰖟"),
            )) item(label) {
                Row(
                    Modifier.fillMaxWidth().height(ROW_H.dp).noRippleClick {
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) { Text(glyph, style = T.digits(20f, p.primary.c())) }
                    Spacer(Modifier.width(10.dp))
                    Text(label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = T.mono(look, 14f, p.fg.c()))
                }
            }
        }
    }
}

/** A–Z along the bottom edge: the thumb slides sideways, the list follows. */
@Composable
private fun LetterStrip(letters: List<String>, scrub: String?, p: Pal, onScrub: (String?) -> Unit) {
    val look = LocalLook.current
    val haptic = LocalHapticFeedback.current
    var width by remember { mutableStateOf(1) }
    fun at(x: Float) {
        val l = letters[(x / width * letters.size).toInt().coerceIn(0, letters.size - 1)]
        if (l != scrub) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onScrub(l) }
    }
    val scope = rememberCoroutineScope()
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).height(38.dp)
            .onGloballyPositioned { width = it.size.width.coerceAtLeast(1) }
            .background(p.bg.c().copy(alpha = 0.45f), RoundedCornerShape(T.radius(look)))
            .border(1.dp, p.muted.c().copy(alpha = 0.18f), RoundedCornerShape(T.radius(look)))
            .pointerInput(letters) {
                detectTapGestures(onPress = { o ->
                    at(o.x)
                    tryAwaitRelease()
                    scope.launch { kotlinx.coroutines.delay(250); onScrub(null) }
                })
            }
            .pointerInput(letters) {
                detectHorizontalDragGestures(onDragEnd = { onScrub(null) }, onDragCancel = { onScrub(null) }) { ch, _ -> at(ch.position.x) }
            },
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (l in letters) Text(l, style = T.mono(look, if (l == scrub) 14f else 10f, if (l == scrub) p.primary.c() else p.muted.c(), FontWeight.Bold))
    }
}

@Composable
private fun Search(q: String, p: Pal, onChange: (String) -> Unit, onGo: () -> Unit) {
    val look = LocalLook.current
    // controlled by the drawer's query, so a reset there (closing the drawer) clears the field too
    val text = q
    Panel(padding = PaddingValues(horizontal = 14.dp, vertical = 2.dp)) {
        Row(Modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("›", style = T.mono(look, 20f, p.primary.c(), FontWeight.Bold))
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                if (text.isEmpty()) Text("apps, wifi, settings…", style = T.mono(look, 14f, p.muted.c().copy(alpha = 0.6f)))
                BasicTextField(
                    text, { onChange(it) },
                    singleLine = true,
                    textStyle = T.mono(look, 15f, p.fg.c()),
                    cursorBrush = SolidColor(p.primary.c()),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { onGo() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (text.isNotEmpty()) Box(
                // a full 48dp target, not just the glyph
                Modifier.size(48.dp).semantics { contentDescription = "Clear search"; role = Role.Button }.noRippleClick { onChange("") },
                contentAlignment = Alignment.Center,
            ) { Text("✕", style = T.mono(look, 14f, p.muted.c())) }
            else Mark("検索", p.muted.c(), 12f)
        }
    }
}
