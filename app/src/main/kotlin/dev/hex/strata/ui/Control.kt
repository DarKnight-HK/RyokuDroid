package dev.hex.strata.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import android.content.Context
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import kotlin.math.roundToInt
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import dev.hex.strata.BarService
import dev.hex.strata.Notif
import dev.hex.strata.Notifs
import dev.hex.strata.Pal
import dev.hex.strata.Store
import dev.hex.strata.Sys

/** The torch as the camera service reports it: it can be switched from anywhere. */
object Torch {
    private var id: String? = null
    var lit by mutableStateOf(false)
        private set
    private var watching = false

    private fun init(c: Context): String? {
        if (watching) return id
        val cm = c.getSystemService(android.hardware.camera2.CameraManager::class.java)
        id = runCatching {
            cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        }.getOrNull()
        cm.registerTorchCallback(object : android.hardware.camera2.CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cam: String, on: Boolean) { if (cam == id) lit = on }
            override fun onTorchModeUnavailable(cam: String) { if (cam == id) lit = false }
        }, android.os.Handler(android.os.Looper.getMainLooper()))
        watching = true
        return id
    }

    fun has(c: Context) = init(c.applicationContext) != null

    fun set(c: Context, on: Boolean): Boolean {
        val i = init(c.applicationContext) ?: return false
        return runCatching { c.getSystemService(android.hardware.camera2.CameraManager::class.java).setTorchMode(i, on); lit = on; true }.getOrDefault(false)
    }
}

/** System switches the control center reads and flips. */
object Sw {
    fun start(c: Context, i: Intent) = runCatching { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

    fun panel(c: Context, name: String) {
        val action = when (name) {
            "wifi" -> Settings.Panel.ACTION_WIFI
            "internet" -> Settings.Panel.ACTION_INTERNET_CONNECTIVITY
            "volume" -> Settings.Panel.ACTION_VOLUME
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "hotspot" -> "android.settings.TETHER_SETTINGS"
            "cast" -> Settings.ACTION_CAST_SETTINGS
            "music" -> "com.google.android.googlequicksearchbox.MUSIC_SEARCH"
            "notifAccess" -> Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
            "access" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "write" -> Settings.ACTION_MANAGE_WRITE_SETTINGS
            "dndSettings" -> Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val i = Intent(action)
        if (name == "write") i.data = Uri.parse("package:${c.packageName}")
        if (!start(c, i)) start(c, Intent(Settings.ACTION_SETTINGS))
    }

    fun states(c: Context): Map<String, Boolean> {
        val cr = c.contentResolver
        return mapOf(
            "rotate" to (Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0) == 1),
            "night" to (Settings.Secure.getInt(cr, "night_display_activated", 0) == 1),
            "airplane" to (Settings.Global.getInt(cr, Settings.Global.AIRPLANE_MODE_ON, 0) == 1),
            "data" to dataOn(c),
            // readable without extra permissions; a tile that never lights hides whether the radio is on
            "wifi" to (Settings.Global.getInt(cr, "wifi_on", 0) > 0),
            "bt" to (Settings.Global.getInt(cr, Settings.Global.BLUETOOTH_ON, 0) > 0),
            "location" to runCatching { c.getSystemService(android.location.LocationManager::class.java).isLocationEnabled }.getOrDefault(false),
            "hotspot" to apOn(c),
            "saver" to c.getSystemService(android.os.PowerManager::class.java).isPowerSaveMode,
            "dark" to (c.getSystemService(android.app.UiModeManager::class.java).nightMode == android.app.UiModeManager.MODE_NIGHT_YES),
            "secure" to (c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == android.content.pm.PackageManager.PERMISSION_GRANTED),
        )
    }

    /**
     * Hotspot on: the system's sticky broadcast where it still sends one (13 = enabled,
     * 12 = enabling), else a soft-AP interface (ap0, swlan0, softap0) up with an IPv4
     * address. Neither needs a permission or a hidden API.
     */
    fun apOn(c: Context): Boolean {
        val sticky = runCatching {
            c.registerReceiver(null, android.content.IntentFilter("android.net.wifi.WIFI_AP_STATE_CHANGED"))?.getIntExtra("wifi_state", 0)
        }.getOrNull()
        if (sticky in 12..13) return true
        return runCatching {
            java.net.NetworkInterface.getNetworkInterfaces()?.asSequence()?.any { i ->
                val n = i.name
                (n.startsWith("ap") || n.startsWith("swlan") || n.startsWith("softap")) && i.isUp &&
                    i.inetAddresses.asSequence().any { it is java.net.Inet4Address }
            } == true
        }.getOrDefault(false)
    }

    private fun dataOn(c: Context): Boolean = runCatching {
        val sub = android.telephony.SubscriptionManager.getDefaultDataSubscriptionId()
        val tm = c.getSystemService(android.telephony.TelephonyManager::class.java).let {
            if (sub != android.telephony.SubscriptionManager.INVALID_SUBSCRIPTION_ID) it.createForSubscriptionId(sub) else it
        }
        @Suppress("MissingPermission") tm.isDataEnabled
    }.getOrDefault(false)

    fun rotate(c: Context, on: Boolean) = runCatching {
        Settings.System.canWrite(c) && Settings.System.putInt(c.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (on) 1 else 0)
    }.getOrDefault(false)

    fun night(c: Context, on: Boolean) = runCatching { Settings.Secure.putInt(c.contentResolver, "night_display_activated", if (on) 1 else 0) }.getOrDefault(false)
}

private val tileGlyphs = linkedMapOf(
    // the first two rows are what a compact panel shows: the everyday switches
    "wifi" to "󰖩", "data" to "󰳎", "bt" to "󰂯", "hotspot" to "󰀂", "torch" to "󰛨", "dnd" to "󰂛",
    "rotate" to "󰑵", "airplane" to "󰀝", "night" to "󰖔", "location" to "󰍎", "record" to "󰑋", "shot" to "󰹑",
    "saver" to "󰂏", "dark" to "󰔎", "sound" to "󰕾", "cast" to "󰐾", "song" to "󰝚", "settings" to "󰒓",
)

/**
 * 制御 — the control center. Pulled down from the top of home, or over any app
 * from the bar. An upward swipe anywhere on it takes it away, once a list
 * under the finger has nothing left to scroll. [focus]: the reply field wants
 * the keyboard (an overlay must ask for input focus first).
 */
@Composable
fun ControlCenter(onDrag: (Float) -> Unit, onDragEnd: (Float) -> Unit, onClose: () -> Unit, focus: (Boolean) -> Unit = {}, open: Boolean = true) {
    val cfg by Store.cfg.collectAsState()
    val p = cfg.pal
    val ctx = LocalContext.current
    val look = LocalLook.current
    val access = remember { Notifs.access(ctx) }
    // kept built while closed (no cold start on a pull), but only ticks and watches while open
    DisposableEffect(access, open) {
        if (open) {
            if (access) Notifs.watch(true)
            Sys.start(ctx) // the clock and network tick while it is open, wherever it is drawn
        }
        onDispose { if (open) { if (access) Notifs.watch(false); Sys.stop() } }
    }
    // a list pushed past its end hands the rest of the swipe to the panel
    val conn = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y < 0) { onDrag(available.y); return available }
                return Offset.Zero
            }
            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity { onDragEnd(available.y); return available }
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            .nestedScroll(conn)
            .draggable(rememberDraggableState { onDrag(it) }, Orientation.Vertical, onDragStopped = { onDragEnd(it) })
            // below the camera hole too: over the lock the status bar is hidden and its inset reads 0
            .safeTopPadding()
            .navigationBarsPadding()
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 12.dp),
    ) {
        val now by Sys.now.collectAsState()
        Row(Modifier.padding(4.dp, 4.dp, 4.dp, 12.dp), verticalAlignment = Alignment.Bottom) {
            Text(Sys.hhmm(now, cfg.hour24), style = T.mono(look, 40f, p.fg.c(), FontWeight.Bold, -1f))
            Spacer(Modifier.width(12.dp))
            Box(Modifier.padding(bottom = 6.dp)) { Eyebrow(Sys.dateLine(now)) }
            Spacer(Modifier.weight(1f))
            if (look.kanji) Text("制御", Modifier.padding(bottom = 4.dp, end = 10.dp), style = T.jp(18f, p.primary.c()))
            // the two ways out of the panel that matter most: Settings, and the power menu
            HeadButton(p, "󰒓", "Settings") { onClose(); Sw.panel(ctx, "settings") }
            Spacer(Modifier.width(10.dp))
            HeadButton(p, "󰐥", "Power menu") { onClose(); BarService.instance?.action("power") ?: Sw.panel(ctx, "access") }
        }
        Tiles(p, onClose, open)
        Spacer(Modifier.height(10.dp))
        Brightness(p, open)
        Sims(p)
        val media by Notifs.media.collectAsState()
        media?.let { Spacer(Modifier.height(10.dp)); MediaCard(p, it) }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.weight(1f)) {
            if (!access) Column(
                Modifier.align(Alignment.Center).background(p.bg.c().copy(alpha = 0.62f), RoundedCornerShape(T.radius(look)))
                    .noRippleClick { onClose(); Sw.panel(ctx, "notifAccess") }.padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Mark("通知", p.primary.c(), 24f)
                Spacer(Modifier.height(10.dp))
                Text("allow notification access\nto see notifications and media here", textAlign = TextAlign.Center, style = T.mono(look, 12f, p.fg.c()))
                Spacer(Modifier.height(12.dp))
                Text("[ GRANT ]", style = T.mono(look, 12f, p.primary.c(), FontWeight.Bold, 2f))
            } else Notifications(p, onClose, focus)
        }
        Box(Modifier.fillMaxWidth().noRippleClick(onClose).padding(top = 12.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(44.dp, 3.dp).background(p.muted.c().copy(alpha = 0.6f)))
        }
    }
}

@Composable
private fun HeadButton(p: Pal, glyph: String, label: String, on: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    Box(
        Modifier.padding(bottom = 2.dp).size(42.dp).background(p.bg.c().copy(alpha = 0.55f), CircleShape)
            .border(1.dp, p.muted.c().copy(alpha = 0.25f), CircleShape)
            .semantics { contentDescription = label; role = Role.Button }
            .noRippleClick { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); on() },
        contentAlignment = Alignment.Center,
    ) { InkGlyph(glyph, p.primary.c(), 18.dp) }
}

/**
 * One line per SIM: carrier, bars, network (2G…4G+/5G), VoLTE / VoWiFi, roaming, and which
 * carries data, crossed out while mobile data is off. Under the switches, like the stock carrier line.
 */
@Composable
private fun Sims(p: Pal) {
    val net by Sys.net.collectAsState()
    val look = LocalLook.current
    if (net.sims.isEmpty()) return
    Spacer(Modifier.height(10.dp))
    Column(
        Modifier.fillMaxWidth().background(p.bg.c().copy(alpha = 0.5f), RoundedCornerShape(T.radius(look))).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // without phone access only the default SIM's bars can be read: say so, and where to fix it
        val ctx = LocalContext.current
        if (!net.access) Text(
            "Allow phone access to see each SIM, its network and VoLTE ›",
            Modifier.noRippleClick {
                runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            },
            style = T.sans(11f, p.primary.c(), FontWeight.SemiBold),
        )
        else for (s in net.sims) Row(verticalAlignment = Alignment.CenterVertically) {
            val tag = T.eyebrow(look, p.muted.c(), 0.8f)
            Text(if (net.sims.size > 1) "SIM${s.slot + 1}" else "SIM", style = tag.copy(color = if (s.data) p.primary.c() else p.muted.c()))
            Spacer(Modifier.width(8.dp))
            Text(s.carrier.ifEmpty { "No service" }, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, style = T.mono(look, 11f, p.fg.c()))
            Spacer(Modifier.width(8.dp))
            SignalBars(s.level, p.fg.c())
            if (s.type.isNotEmpty()) Text(s.type, Modifier.padding(start = 6.dp), style = T.sans(10.5f, p.fg.c(), FontWeight.Bold))
            if (s.ims.isNotEmpty()) Text(if (s.ims == "VoWiFi") "VoWiFi" else "VoLTE", Modifier.padding(start = 6.dp).border(1.dp, p.muted.c().copy(alpha = 0.6f), RoundedCornerShape(3.dp)).padding(horizontal = 3.dp), style = T.sans(8.5f, p.fg.c().copy(alpha = 0.85f), FontWeight.Bold))
            if (s.roaming) Text("R", Modifier.padding(start = 6.dp), style = T.sans(10.5f, p.gold.c(), FontWeight.Bold))
            Spacer(Modifier.weight(1f))
            if (s.data) Text(
                if (s.dataOn) "⇅ data" else "data off",
                Modifier.padding(start = 8.dp),
                style = T.sans(10.5f, if (s.dataOn) p.primary.c() else p.muted.c(), FontWeight.SemiBold)
                    .copy(textDecoration = if (s.dataOn) null else androidx.compose.ui.text.style.TextDecoration.LineThrough),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tiles(p: Pal, onClose: () -> Unit, open: Boolean = true) {
    val ctx = LocalContext.current
    val look = LocalLook.current
    val haptic = LocalHapticFeedback.current
    var states by remember { mutableStateOf(Sw.states(ctx)) }
    remember { Torch.has(ctx) } // start watching now: the camera service reports the torch at once
    var order by remember { mutableStateOf(Store.ccTiles) }
    var editing by remember { mutableStateOf(false) }
    // each open reads the switches fresh and leaves any half-done edit
    // read off the main thread: binder calls and an interface scan would cost the pull its first frames
    // two rows by default, so the notifications get the screen; every open starts compact
    var allTiles by remember { mutableStateOf(false) }
    LaunchedEffect(open) {
        if (open) states = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Sw.states(ctx) } else { editing = false; allTiles = false }
    }
    val dnd by Notifs.dnd.collectAsState()
    val net by Sys.net.collectAsState()
    fun st(k: String) = states[k] ?: false
    fun flip(k: String) { states = states + (k to !st(k)) }

    /** Accessibility actions. A tile pressed in the stock shade happens under the panel, which stays
     *  and shows the new state; only what needs the screen (record, cast, screenshot, the shade) closes it. */
    fun sys(a: String) {
        val bar = BarService.instance
        val quiet = a.startsWith("tile:") && "record" !in a && "cast" !in a
        if (!quiet || bar == null) onClose()
        if (bar == null) Sw.panel(ctx, "access") else bar.action(a)
    }
    val tick by BarService.tileTick.collectAsState()
    LaunchedEffect(tick) {
        if (tick > 0) repeat(3) { // the switch settles over a moment (radio up, airplane ripple)
            states = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Sw.states(ctx) }
            kotlinx.coroutines.delay(700)
        }
    }
    fun open(name: String) { onClose(); Sw.panel(ctx, name) }

    val on = mapOf("wifi" to (st("wifi") || net.kind == "wifi"), "bt" to st("bt"), "location" to st("location"), "data" to st("data"), "airplane" to st("airplane"), "torch" to Torch.lit, "dnd" to dnd, "rotate" to st("rotate"),
        "night" to st("night"), "hotspot" to st("hotspot"), "saver" to st("saver"), "dark" to st("dark"))
    val tap: Map<String, () -> Unit> = mapOf(
        // a tap opens the Wi-Fi menu (networks and its own switch), as a hold does
        "wifi" to { open("wifi") },
        "data" to { flip("data"); sys("tile:internet|mobile data>mobile_toggle") },
        "bt" to { open("bluetooth") },
        "airplane" to { sys("tile:airplane|flight") },
        "torch" to { Torch.set(ctx, !Torch.lit); Unit },
        "dnd" to { if (Notifs.access(ctx)) Notifs.setDnd(!dnd) else open("notifAccess") },
        "rotate" to { if (Sw.rotate(ctx, !st("rotate"))) flip("rotate") else open("write") },
        "night" to { if (st("secure") && Sw.night(ctx, !st("night"))) flip("night") else sys("tile:night light|night|eye") },
        "hotspot" to { sys("tile:hotspot|tethering|mobile hotspot") },
        "location" to { open("location") },
        "record" to { sys("tile:screen record|record") },
        "shot" to { sys("screenshot") },
        "saver" to { sys("tile:battery saver|power saving|saver") },
        "dark" to { sys("tile:dark") },
        "sound" to { open("volume") },
        "cast" to { sys("tile:cast|screen cast|smart view|screen mirror") },
        "song" to { open("music") },
        "settings" to { open("settings") },
    )
    /** Long press goes one level deeper, like stock tiles: the setting behind the switch. */
    val long: Map<String, String> = mapOf(
        "wifi" to "wifi", "data" to "internet", "bt" to "bluetooth", "hotspot" to "hotspot", "location" to "location",
        "cast" to "cast", "sound" to "volume", "airplane" to "internet", "dnd" to "dndSettings", "saver" to "battery",
        "dark" to "display", "night" to "display", "rotate" to "display",
    )
    val all = tileGlyphs.keys.toList()
    val shown = order?.filter { it in tileGlyphs } ?: all

    @Composable
    fun tile(k: String, modifier: Modifier) {
        val lit = on[k] == true
        Column(
            modifier
                .height(64.dp)
                .padding(horizontal = 3.dp)
                .background(if (lit) p.primary.c().copy(alpha = 0.85f) else p.bg.c().copy(alpha = 0.55f), RoundedCornerShape(T.radius(look)))
                .border(1.dp, if (lit) p.primary.c() else p.muted.c().copy(alpha = 0.25f), RoundedCornerShape(T.radius(look)))
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null,
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val l = long[k]
                        if (editing) Unit else if (l != null) open(l) else editing = true
                    },
                ) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); tap[k]?.invoke() },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(tileGlyphs[k]!!, style = T.mono(look, 18f, if (lit) p.bg.c() else p.fg.c()).copy(fontFamily = Fonts.mono))
            Spacer(Modifier.height(4.dp))
            Text(T.label(look, k), maxLines = 1, style = T.caption(look, if (lit) p.bg.c() else p.muted.c(), 0.8f))
        }
    }

    /** What a wide tile says under its name. */
    fun state(k: String): String? {
        val lit = on[k] == true
        return when (k) {
            "wifi" -> when { net.kind == "wifi" && !net.online -> "No internet"; net.kind == "wifi" -> "Connected"; lit -> "On"; else -> "Off" }
            "data" -> if (!lit) "Off" else net.sims.firstOrNull { it.data }?.let { s -> listOf(s.carrier, s.type).filter { it.isNotEmpty() }.joinToString(" · ") }?.ifEmpty { "On" } ?: "On"
            in on.keys -> if (lit) "On" else "Off"
            else -> null
        }
    }

    /** The everyday pair, wide: icon in a disc, name, and its state, like the stock large tiles. */
    @Composable
    fun wideTile(k: String, modifier: Modifier) {
        val lit = on[k] == true
        Row(
            modifier
                .height(64.dp)
                .padding(horizontal = 3.dp)
                .background(if (lit) p.primary.c().copy(alpha = 0.85f) else p.bg.c().copy(alpha = 0.55f), RoundedCornerShape(T.radius(look)))
                .border(1.dp, if (lit) p.primary.c() else p.muted.c().copy(alpha = 0.25f), RoundedCornerShape(T.radius(look)))
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null,
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val l = long[k]
                        if (l != null) open(l) else editing = true
                    },
                ) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); tap[k]?.invoke() }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(38.dp).background(if (lit) p.bg.c().copy(alpha = 0.22f) else p.fg.c().copy(alpha = 0.08f), CircleShape), contentAlignment = Alignment.Center) {
                Text(tileGlyphs[k]!!, style = T.mono(look, 18f, if (lit) p.bg.c() else p.fg.c()).copy(fontFamily = Fonts.mono))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(T.label(look, k), maxLines = 1, overflow = TextOverflow.Ellipsis, style = T.sans(13.5f, if (lit) p.bg.c() else p.fg.c(), FontWeight.SemiBold))
                state(k)?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = T.sans(11.5f, if (lit) p.bg.c().copy(alpha = 0.8f) else p.muted.c())) }
            }
        }
    }

    if (!editing) {
        // the first two wide, then the rest four to a row; compact shows the wide pair and one row
        val wide = shown.take(2)
        val rows = shown.drop(2).chunked(4)
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
            for (k in wide) wideTile(k, Modifier.weight(1f))
            repeat(2 - wide.size) { Spacer(Modifier.weight(1f)) }
        }
        for (row in if (allTiles) rows else rows.take(1)) {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                for (k in row) tile(k, Modifier.weight(1f))
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        // one quiet line: the rest of the switches in the middle, editing at the side
        Box(Modifier.fillMaxWidth().height(36.dp)) {
            if (rows.size > 1) Row(
                Modifier.align(Alignment.Center).background(p.fg.c().copy(alpha = 0.08f), CircleShape).border(1.dp, p.muted.c().copy(alpha = 0.25f), CircleShape)
                    .noRippleClick { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); allTiles = !allTiles }
                    .semantics { role = Role.Button; contentDescription = if (allTiles) "Fewer tiles" else "All tiles" }
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (allTiles) "⌃" else "⌄", style = T.sans(13f, p.primary.c(), FontWeight.Bold))
                Spacer(Modifier.width(6.dp))
                Text(if (allTiles) "Fewer" else "${rows.drop(1).sumOf { it.size }} more", style = T.sans(12f, p.fg.c(), FontWeight.SemiBold))
            }
            Text(
                "Edit", Modifier.align(Alignment.CenterEnd).noRippleClick { haptic.performHapticFeedback(HapticFeedbackType.LongPress); editing = true }
                    .semantics { role = Role.Button }.padding(horizontal = 10.dp, vertical = 8.dp),
                style = T.sans(12f, p.muted.c(), FontWeight.SemiBold),
            )
        }
        return
    }

    // editing: − hides a tile, + brings it back, dragging rearranges
    fun save(v: List<String>) { order = v; Store.ccTiles = v }
    @Composable
    fun badge(g: String, c: Color, modifier: Modifier, f: () -> Unit) = Box(
        modifier.size(22.dp).background(c, CircleShape).noRippleClick(f), contentAlignment = Alignment.Center,
    ) { Text(g, style = T.mono(look, 13f, p.bg.c(), FontWeight.Bold)) }

    // drag a tile to its new place; the others shift out of the way as it goes.
    // One gesture for the whole grid: a tile changing rows is a new node and would drop its own.
    val live = remember { mutableStateOf(shown) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    var grab by remember { mutableStateOf(Offset.Zero) }
    var cell by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    LaunchedEffect(shown) { if (dragging == null) live.value = shown }
    val rowGap = with(LocalDensity.current) { 6.dp.toPx() }
    fun slot(i: Int) = Offset((i % 4) * cell.width.toFloat(), (i / 4) * (cell.height + rowGap))
    fun indexAt(o: Offset): Int {
        val col = (o.x / cell.width.coerceAtLeast(1)).toInt().coerceIn(0, 3)
        val rw = (o.y / (cell.height + rowGap).coerceAtLeast(1f)).toInt().coerceAtLeast(0)
        return (rw * 4 + col).coerceIn(0, live.value.lastIndex)
    }
    Column(Modifier.pointerInput(Unit) {
        detectDragGestures(
            onDragStart = { o ->
                val i = indexAt(o)
                dragging = live.value[i]; finger = o; grab = o - slot(i)
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            },
            onDragEnd = { dragging = null; save(live.value) },
            onDragCancel = { dragging = null; live.value = shown },
        ) { ch, d ->
            ch.consume()
            val k = dragging ?: return@detectDragGestures
            finger += d
            val from = live.value.indexOf(k)
            // the tile's centre decides where it lands, not the finger's corner of it
            val to = indexAt(finger - grab + Offset(cell.width / 2f, cell.height / 2f))
            if (to != from) {
                live.value = live.value.toMutableList().apply { removeAt(from); add(to, k) }
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
    }) {
        for (row in live.value.chunked(4)) Row(Modifier.fillMaxWidth().zIndex(if (dragging in row) 1f else 0f).padding(bottom = 6.dp)) {
            for (k in row) key(k) {
                Box(
                    Modifier.weight(1f)
                        .onSizeChanged { cell = it }
                        .zIndex(if (dragging == k) 1f else 0f)
                        .graphicsLayer {
                            if (dragging == k) {
                                val o = finger - grab - slot(live.value.indexOf(k))
                                translationX = o.x; translationY = o.y; scaleX = 1.08f; scaleY = 1.08f
                            }
                        },
                ) {
                    tile(k, Modifier.fillMaxWidth())
                    if (dragging == null) badge("−", p.urgent.c(), Modifier.align(Alignment.TopEnd)) { save(shown - k) }
                }
            }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    Text("drag to rearrange · − hides", Modifier.fillMaxWidth().padding(bottom = 4.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = T.caption(look, p.muted.c(), 0.8f))
    val off = all - shown.toSet()
    if (off.isNotEmpty()) {
        Text("HIDDEN", Modifier.padding(top = 6.dp, bottom = 6.dp), style = T.eyebrow(look, p.muted.c(), 0.8f))
        for (row in off.chunked(4)) Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
            for (k in row) Box(Modifier.weight(1f)) {
                Box(Modifier.fillMaxWidth().alpha(0.6f)) { tile(k, Modifier.fillMaxWidth()) }
                badge("+", p.primary.c(), Modifier.align(Alignment.TopEnd)) { save(shown + k) }
            }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text("DONE", Modifier.background(p.primary.c(), CircleShape).noRippleClick { editing = false }.padding(horizontal = 22.dp, vertical = 8.dp), style = T.eyebrow(look, p.bg.c()))
    }
}


@Composable
private fun Brightness(p: Pal, open: Boolean = true) {
    val ctx = LocalContext.current
    val look = LocalLook.current
    val cr = ctx.contentResolver
    // the real level is the float one (auto brightness moves it, the old 0-255 one goes stale), and the
    // slider is spaced by how bright it looks, as the stock one is: by raw level it sat near the left
    fun read() = Bright.toSlider(Settings.System.getFloat(cr, "screen_brightness_float", Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f))
    var v by remember { mutableFloatStateOf(read()) }
    var auto by remember { mutableStateOf(Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) == 1) }
    // the panel is kept built between pulls: each opening reads both again
    LaunchedEffect(open) { if (open) { v = read(); auto = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) == 1 } }
    Row(
        // its own layer: a moving thumb redraws this strip, not the whole panel under it
        Modifier.fillMaxWidth().graphicsLayer().background(p.bg.c().copy(alpha = 0.55f), RoundedCornerShape(T.radius(look))).padding(horizontal = 14.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("󰃟", style = T.mono(look, 16f, p.primary.c()).copy(fontFamily = Fonts.mono))
        val set = { x: Float ->
            v = x
            if (Settings.System.canWrite(ctx)) {
                // a hand on the slider means a level of your own: auto would ignore it
                if (auto) { auto = false; Bright.write(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) }
                Bright.write(cr, Settings.System.SCREEN_BRIGHTNESS, (Bright.toLevel(x) * 255).roundToInt().coerceIn(1, 255))
            }
        }
        val done = { if (!Settings.System.canWrite(ctx)) Sw.panel(ctx, "write") }
        val fill = p.primary.c(); val track = p.muted.c().copy(alpha = 0.3f)
        // drawn, not composed: a move only redraws this strip (the Material slider recomposed on every move)
        androidx.compose.foundation.Canvas(
            Modifier.weight(1f).height(44.dp).padding(horizontal = 10.dp)
                .pointerInput(Unit) {
                    fun at(x: Float) = (x / size.width).coerceIn(0f, 1f)
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        // the finger lands where it is: a tap sets the level there, a drag carries on from it
                        set(at(down.position.x))
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            if (ch.positionChanged()) { ch.consume(); set(at(ch.position.x)) }
                        }
                        done()
                    }
                },
        ) {
            val cy = size.height / 2
            val h = 6.dp.toPx(); val r = 11.dp.toPx()
            val x = size.width * v
            drawRoundRect(track, androidx.compose.ui.geometry.Offset(0f, cy - h / 2), androidx.compose.ui.geometry.Size(size.width, h), androidx.compose.ui.geometry.CornerRadius(h / 2))
            drawRoundRect(fill, androidx.compose.ui.geometry.Offset(0f, cy - h / 2), androidx.compose.ui.geometry.Size(x, h), androidx.compose.ui.geometry.CornerRadius(h / 2))
            drawCircle(fill, r, androidx.compose.ui.geometry.Offset(x.coerceIn(r * 0.5f, size.width - r * 0.5f), cy))
        }
        Box(
            Modifier.size(30.dp).background(if (auto) p.primary.c() else p.muted.c().copy(alpha = 0.18f), CircleShape).noRippleClick {
                if (!Settings.System.canWrite(ctx)) return@noRippleClick Sw.panel(ctx, "write")
                auto = !auto
                Bright.write(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, if (auto) 1 else 0)
            },
            contentAlignment = Alignment.Center,
        ) { Text("A", style = T.mono(look, 12f, if (auto) p.bg.c() else p.fg.c(), FontWeight.Bold)) }
    }
}

/** The stock slider's curve (HLG): slider position to the linear level and back, both 0..1. */
internal object Bright {
    /**
     * Settings writes are binder calls (and a disk write in the settings provider): made on the
     * main thread for every move of the slider they stuttered the drag. One thread writes them,
     * and only the newest value of each key, so a fast drag never queues up stale levels.
     */
    private val io by lazy { android.os.Handler(android.os.HandlerThread("bright").apply { start() }.looper) }
    private val latest = java.util.concurrent.ConcurrentHashMap<String, Int>()
    fun write(cr: android.content.ContentResolver, key: String, value: Int) {
        if (latest.put(key, value) != null) return // a write for this key is already queued: it takes the new value
        io.post {
            val v = latest.remove(key) ?: return@post
            runCatching { Settings.System.putInt(cr, key, v) }
        }
    }
    private const val R = 0.5f; private const val A = 0.17883277f; private const val B = 0.28466892f; private const val C = 0.5599107f
    fun toSlider(level: Float): Float {
        val n = level.coerceIn(0f, 1f) * 12
        return (if (n <= 1f) kotlin.math.sqrt(n) * R else A * kotlin.math.ln(n - B) + C).coerceIn(0f, 1f)
    }
    fun toLevel(slider: Float): Float {
        val r = slider.coerceIn(0f, 1f)
        val n = if (r <= R) (r / R) * (r / R) else kotlin.math.exp((r - C) / A) + B
        return (n / 12).coerceIn(0f, 1f)
    }
}

@Composable
internal fun MediaCard(p: Pal, m: dev.hex.strata.Media) {
    val look = LocalLook.current
    val haptic = LocalHapticFeedback.current
    @Composable
    fun btn(g: String, a: String, size: Float = 20f) = Text(
        g, Modifier.noRippleClick { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); Notifs.mediaAction(a) }.padding(12.dp),
        style = T.mono(look, size, p.fg.c()).copy(fontFamily = Fonts.mono),
    )
    Row(Modifier.fillMaxWidth().background(p.bg.c().copy(alpha = 0.6f), RoundedCornerShape(T.radius(look))).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        val art = m.art
        if (art != null) Image(art.asImageBitmap(), null, Modifier.size(52.dp).clip(RoundedCornerShape(T.radius(look) - 3.dp)), contentScale = ContentScale.Crop)
        else Box(Modifier.size(52.dp).background(p.primary.c().copy(alpha = 0.2f), RoundedCornerShape(T.radius(look) - 3.dp)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(m.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = T.mono(look, 13f, p.fg.c(), FontWeight.Bold))
            Text(m.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = T.mono(look, 11f, p.muted.c()))
        }
        btn("󰒮", "prev")
        btn(if (m.playing) "󰏤" else "󰐊", "toggle", 24f)
        btn("󰒭", "next")
    }
}

// ------------------------------------------------------------ notifications

private fun sans(size: Float, c: Color, w: FontWeight = FontWeight.Normal) = T.sans(size, c, w)

internal fun ago(t: Long): String {
    val m = (System.currentTimeMillis() - t) / 60_000
    return when {
        m < 1 -> "now"
        m < 60 -> "${m}m"
        m < 1440 -> "${m / 60}h"
        else -> "${m / 1440}d"
    }
}

/**
 * Everything the stock shade does: grouping per app, expand, actions, inline
 * reply, swipe away, snooze, per-app settings, silent section.
 */
@Composable
private fun Notifications(p: Pal, onClose: () -> Unit, focus: (Boolean) -> Unit) {
    val list by Notifs.list.collectAsState()
    // cleared here, hidden until the listener catches up. Keyed with the post time: a chat app
    // re-posts under the same key, and its next message must show
    var gone by remember { mutableStateOf(mapOf<String, Long>()) }
    val shown = list.filter { gone[it.key] != it.time }
    var quietOpen by remember { mutableStateOf<Boolean?>(null) }
    val open = remember { mutableStateListOf<String>() }
    var menu by remember { mutableStateOf<String?>(null) }
    var replying by remember { mutableStateOf<Pair<String, Int>?>(null) }
    val haptic = LocalHapticFeedback.current
    fun drop(n: Notif) { gone = gone + (n.key to n.time) }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Notifications", Modifier.padding(start = 6.dp), style = sans(15f, p.fg.c(), FontWeight.SemiBold))
            Spacer(Modifier.weight(1f))
            if (shown.any { it.clearable }) Text(
                "Clear all",
                Modifier.background(p.muted.c().copy(alpha = 0.16f), RoundedCornerShape(20.dp))
                    .noRippleClick { haptic.performHapticFeedback(HapticFeedbackType.LongPress); gone = gone + shown.filter { it.clearable }.associate { it.key to it.time }; Notifs.dismissAll() }
                    .padding(vertical = 7.dp, horizontal = 14.dp),
                style = sans(13f, p.fg.c(), FontWeight.SemiBold),
            )
        }
        Spacer(Modifier.height(8.dp))
        if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No notifications", style = sans(14f, p.muted.c())) }
            return@Column
        }
        val loud = shown.filter { !it.silent }.groupBy { it.pkg }.values.toList()
        val quiet = shown.filter { it.silent }.groupBy { it.pkg }.values.toList()

        @Composable
        fun group(g: List<Notif>) {
            val pkg = g.first().pkg
            val expanded = g.size == 1 || pkg in open
            Column(
                Modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp))
                    .background(lerpC(p.bg.c(), p.fg.c(), 0.06f)),
            ) {
                for ((i, n) in (if (expanded) g else g.take(1)).withIndex()) {
                    if (i > 0) Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(1.dp).background(p.muted.c().copy(alpha = 0.14f)))
                    // keyed: a swiped-away card's state must not pass to the one that takes its slot
                    key(n.key) { Item(
                        p, n, expanded,
                        menuOpen = menu == n.key,
                        reply = replying?.takeIf { it.first == n.key }?.second,
                        // nothing to open (no content intent): show what can be done instead of closing on nothing
                        tap = { if (menu != null) menu = null else if (Notifs.open(n.key)) onClose() else menu = n.key },
                        long = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); menu = if (menu == n.key) null else n.key },
                        gone = { drop(n) },
                        // a collapsed stack swiped away goes whole, as it looks
                        swipeAll = if (!expanded && g.size > 1) ({ for (x in g) if (x.clearable) { Notifs.dismiss(x.key); drop(x) } }) else null,
                        startReply = { i2 -> focus(true); replying = n.key to i2 },
                        endReply = { focus(false); replying = null },
                        closeMenu = { menu = null },
                        onClose = onClose,
                    ) }
                }
                if (g.size > 1 && !expanded) More(p, "+${g.size - 1} more from ${g.first().app}  ⌄") { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); open += pkg }
                if (g.size > 1 && pkg in open) More(p, "Show less  ⌃") { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); open -= pkg }
            }
        }

        LazyColumn(Modifier.fillMaxSize()) {
            items(loud, key = { "l" + it.first().pkg }) { group(it) }
            if (quiet.isNotEmpty()) {
                // a long silent list folds away by default; the header says how much is in it
                val qOpen = quietOpen ?: (quiet.size <= 3)
                item("silentHead") {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).noRippleClick { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); quietOpen = !qOpen }.padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Silent · ${quiet.sumOf { it.size }}", Modifier.weight(1f), style = sans(13f, p.muted.c(), FontWeight.SemiBold))
                        Text(if (qOpen) "⌃" else "⌄", style = sans(15f, p.muted.c()))
                    }
                }
                if (qOpen) items(quiet, key = { "q" + it.first().pkg }) { group(it) }
            }
        }
    }
}

private fun lerpC(a: Color, b: Color, t: Float) = androidx.compose.ui.graphics.lerp(a, b, t)

@Composable
private fun More(p: Pal, label: String, on: () -> Unit) =
    Text(label, Modifier.fillMaxWidth().noRippleClick(on).padding(start = 60.dp, end = 16.dp, bottom = 12.dp), style = sans(12.5f, p.primary.c(), FontWeight.SemiBold))

@Composable
internal fun Chip(p: Pal, label: String, strong: Boolean = false, on: () -> Unit) = Text(
    label,
    Modifier.padding(end = 8.dp).background(if (strong) p.primary.c() else p.muted.c().copy(alpha = 0.16f), CircleShape).noRippleClick(on).padding(horizontal = 14.dp, vertical = 8.dp),
    style = sans(13f, if (strong) p.bg.c() else p.fg.c(), FontWeight.SemiBold),
)

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun Item(
    p: Pal, n: Notif, expanded: Boolean, menuOpen: Boolean, reply: Int?,
    tap: () -> Unit, long: () -> Unit, gone: () -> Unit, swipeAll: (() -> Unit)? = null,
    startReply: (Int) -> Unit, endReply: () -> Unit, closeMenu: () -> Unit, onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val accent = if (n.color != 0 && (n.color ushr 24) > 0) Color(n.color or 0xFF000000.toInt()) else p.primary.c()
    val body = @Composable {
        Column(Modifier.combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onLongClick = long, onClick = tap)) {
            Row(Modifier.padding(16.dp, 14.dp, 16.dp, 12.dp)) {
                Box(Modifier.size(32.dp).background(accent.copy(alpha = 0.22f), CircleShape), contentAlignment = Alignment.Center) {
                    val ic = n.icon
                    if (ic == null) Text(n.app.take(1).uppercase(), style = sans(14f, accent, FontWeight.Bold))
                    else Image(ic.asImageBitmap(), null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(accent))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(buildAnnotatedString {
                        withStyle(SpanStyle(color = p.fg.c().copy(alpha = 0.85f), fontWeight = FontWeight.SemiBold)) { append(n.app) }
                        if (!n.sub.isNullOrEmpty()) append(" · ${n.sub}")
                        append(" · ${ago(n.time)}")
                    }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = sans(12f, p.muted.c()))
                    Spacer(Modifier.height(3.dp))
                    if (n.title.isNotEmpty()) Text(n.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = sans(14.5f, p.fg.c(), FontWeight.SemiBold))
                    if (n.msgs.isNotEmpty()) {
                        for ((who, t) in if (expanded) n.msgs else n.msgs.takeLast(1)) Text(buildAnnotatedString {
                            if (who.isNotEmpty()) withStyle(SpanStyle(color = p.fg.c(), fontWeight = FontWeight.SemiBold)) { append("$who  ") }
                            append(t)
                        }, Modifier.padding(top = 2.dp), maxLines = if (expanded) 4 else 1, overflow = TextOverflow.Ellipsis, style = sans(13.5f, p.fg.c().copy(alpha = 0.8f)))
                    } else if (!n.text.isNullOrEmpty()) Text(
                        n.text, Modifier.padding(top = 2.dp), maxLines = if (expanded) 8 else 2, overflow = TextOverflow.Ellipsis, style = sans(13.5f, p.fg.c().copy(alpha = 0.8f)),
                    )
                    n.progress?.let { (v, max, indet) ->
                        Spacer(Modifier.height(8.dp))
                        if (indet || max == 0) LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp)), color = accent, trackColor = accent.copy(alpha = 0.2f))
                        else LinearProgressIndicator({ v / max.toFloat() }, Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp)), color = accent, trackColor = accent.copy(alpha = 0.2f))
                    }
                    val pic = n.picture
                    if (expanded && pic != null) {
                        Spacer(Modifier.height(10.dp))
                        Image(pic.asImageBitmap(), null, Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.FillWidth)
                    }
                }
                n.large?.let {
                    Spacer(Modifier.width(10.dp))
                    Image(it.asImageBitmap(), null, Modifier.size(40.dp).clip(CircleShape))
                }
                // the options (snooze, settings, dismiss) shouldn't hide behind a long press alone
                Box(
                    Modifier.padding(start = 2.dp).size(40.dp).offset(x = 8.dp, y = (-8).dp)
                        .semantics { contentDescription = "Notification options"; role = Role.Button }
                        .noRippleClick(long),
                    contentAlignment = Alignment.Center,
                ) { Text("⋯", style = sans(18f, if (menuOpen) accent else p.muted.c(), FontWeight.Bold)) }
            }
            when {
                menuOpen -> Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 60.dp, end = 16.dp, bottom = 12.dp)) {
                    Chip(p, "Settings") {
                        onClose()
                        Sw.start(ctx, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, n.pkg))
                    }
                    for ((label, min) in listOf("15 m" to 15, "1 h" to 60, "8 h" to 480)) Chip(p, "Snooze $label") { Notifs.snooze(n.key, min); gone(); closeMenu() }
                    if (n.clearable) Chip(p, "Dismiss", strong = true) { Notifs.dismiss(n.key); gone(); closeMenu() }
                }
                reply != null -> ReplyField(p, n.actions[reply].title, send = { t -> Notifs.action(n.key, reply, t); endReply() }, cancel = endReply)
                n.actions.isNotEmpty() -> Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 60.dp, end = 16.dp, bottom = 12.dp)) {
                    for ((i, a) in n.actions.withIndex()) Chip(p, a.title) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        if (a.reply) startReply(i) else Notifs.action(n.key, i, null)
                    }
                }
            }
        }
    }
    if (!n.clearable) return body()
    val state = rememberSwipeToDismissBoxState()
    LaunchedEffect(state.currentValue) {
        if (state.currentValue != SwipeToDismissBoxValue.Settled) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); swipeAll?.invoke() ?: run { Notifs.dismiss(n.key); gone() } }
    }
    SwipeToDismissBox(state, backgroundContent = {}) { Box(Modifier.background(lerpC(p.bg.c(), p.fg.c(), 0.06f))) { body() } }
}

@Composable
internal fun ReplyField(p: Pal, hint: String, send: (String) -> Unit, cancel: () -> Unit) {
    var t by remember { mutableStateOf("") }
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
    fun go() { if (t.isNotBlank()) send(t.trim()) }
    Row(
        Modifier.padding(16.dp, 0.dp, 10.dp, 10.dp).fillMaxWidth().background(p.muted.c().copy(alpha = 0.14f), RoundedCornerShape(24.dp)).padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
            if (t.isEmpty()) Text(hint, style = sans(14f, p.muted.c()))
            BasicTextField(
                t, { t = it }, Modifier.fillMaxWidth().focusRequester(fr), maxLines = 4,
                textStyle = sans(14f, p.fg.c()), cursorBrush = SolidColor(p.primary.c()),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { go() }),
            )
        }
        Text("✕", Modifier.noRippleClick(cancel).padding(12.dp), style = sans(15f, p.muted.c()))
        Text("➤", Modifier.noRippleClick { go() }.padding(12.dp), style = sans(16f, p.primary.c()))
    }
}
