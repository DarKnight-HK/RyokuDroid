package dev.hex.strata

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 力 bar everywhere: an accessibility overlay drawn over the system status bar
 * in every app, and the one thing that raises the lock at screen off. One
 * plain View, redrawn once a minute and on battery or network change.
 */
class BarService : AccessibilityService() {
    private var bar: Bar? = null
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var fg = "" // package in front
    private var fullscreen = false
    private var lastScreen = "" // app/activity last sampled for the bar colour
    private val rect = android.graphics.Rect()

    private val tick = object : Runnable {
        override fun run() {
            refreshNet()
            main.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000)
        }
    }

    /** A charger went in with the screen off: played when the screen comes on soon after. */
    private var pluggedAt = 0L
    private val events = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    speed(false)
                    main.removeCallbacks(tick)
                    CcOverlay.hide(this@BarService)
                    ChargeOverlay.hide(this@BarService)
                    raiseLock()
                }
                Intent.ACTION_SCREEN_ON -> {
                    speed(true)
                    lockedAt = System.currentTimeMillis()
                    main.removeCallbacks(tick); tick.run()
                    // the charger going in woke the screen: play it now that it can be seen
                    if (System.currentTimeMillis() - pluggedAt < 2500 && !callish()) { pluggedAt = 0; ChargeOverlay.play(this@BarService) }
                    // woke inside the lock grace period: the keyguard never locked
                    if (!getSystemService(KeyguardManager::class.java).isKeyguardLocked) LockOverlay.hide(this@BarService)
                }
                // fingerprint/face unlocked the keyguard under the overlay
                Intent.ACTION_USER_PRESENT -> {
                    lockedAt = System.currentTimeMillis()
                    for (t in longArrayOf(400, 1200, 2600)) main.postDelayed(recheck, t)
                    LockOverlay.hide(this@BarService)
                    LockOverlay.openPending()
                }
                Intent.ACTION_POWER_CONNECTED -> {
                    if (callish()) return
                    if (getSystemService(android.os.PowerManager::class.java).isInteractive) { pluggedAt = 0; ChargeOverlay.play(this@BarService) }
                    else pluggedAt = System.currentTimeMillis()
                }
                Intent.ACTION_POWER_DISCONNECTED -> { pluggedAt = 0; ChargeOverlay.hide(this@BarService) }
                Intent.ACTION_AIRPLANE_MODE_CHANGED, "android.net.conn.CONNECTIVITY_CHANGE" -> main.postDelayed({ refreshNet() }, 800)
                Intent.ACTION_BATTERY_CHANGED -> {
                    val b = bar ?: return
                    b.level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, 0) * 100 /
                        i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                    val st = i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
                    b.charging = st == android.os.BatteryManager.BATTERY_STATUS_CHARGING || st == android.os.BatteryManager.BATTERY_STATUS_FULL
                    b.invalidate()
                }
            }
        }
    }

    /** The speed meter runs while the screen is on: started and stopped in step, never twice. */
    private var speeding = false
    private fun speed(on: Boolean) {
        if (on == speeding) return
        speeding = on
        Traffic.watch(on)
    }

    /** Wi-Fi up without internet shows a cross: validation changes with no broadcast, so it is watched. */
    private val validCb = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(n: android.net.Network, caps: android.net.NetworkCapabilities) {
            val online = caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            main.post { bar?.let { if (it.online != online) { it.online = online; it.invalidate() } } }
        }
        override fun onLost(n: android.net.Network) { main.post { bar?.let { it.online = true; it.invalidate() } } }
    }

    private fun raiseLock() { if (Store.cfg.value.lock && !callish()) LockOverlay.show(this) }

    /**
     * A call ringing or up, or audio routed to the earpiece (a WhatsApp voice note at the ear).
     * This phone suspends on proximity, so the panel going dark there looks exactly like a
     * screen off: the lock must not come up over the call screen (a swipe on it answered the
     * call) or over the app playing (its touches and focus stopped the voice note).
     */
    private fun callish(): Boolean {
        val am = getSystemService(android.media.AudioManager::class.java)
        return when (am.mode) {
            android.media.AudioManager.MODE_RINGTONE, android.media.AudioManager.MODE_IN_CALL,
            android.media.AudioManager.MODE_IN_COMMUNICATION, android.media.AudioManager.MODE_CALL_SCREENING -> true
            else -> false
        }
    }

    /** A call starting takes the lock down so the stock call screen is what shows; one ending puts it back. */
    private val modeWatch = android.media.AudioManager.OnModeChangedListener { _ ->
        main.post {
            if (callish()) { LockOverlay.hide(this); CcOverlay.hide(this) }
            else if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) raiseLock()
        }
    }

    /**
     * Display off, straight from DisplayManager: a direct callback, never stuck
     * behind a busy broadcast queue (an app update floods it, and SCREEN_OFF
     * then arrives after the user has already woken the phone).
     */
    private val display = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) {
            if (id != Display.DEFAULT_DISPLAY) return
            val st = getSystemService(DisplayManager::class.java).getDisplay(id)?.state
            val off = st == Display.STATE_OFF || st == Display.STATE_DOZE
            // the proximity sensor (a call, a voice note at the ear) blanks the
            // panel but leaves the phone awake: that is not a lock
            if (off && getSystemService(PowerManager::class.java).isInteractive) return
            if (callish()) { if (LockOverlay.showing) LockOverlay.hide(this@BarService); return }
            if (off) {
                if (LockOverlay.showing) LockOverlay.rest(reset = true) else raiseLock()
            } else if (st == Display.STATE_ON && LockOverlay.showing) {
                LockOverlay.wake()
            } else if (st == Display.STATE_ON && Store.cfg.value.lock && getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
                raiseLock() // safety net: the off signal was missed, never leave the stock lock up
            }
        }
    }

    /** Signal, network type, wifi and the VoLTE/VoWiFi flags, then one redraw. */
    fun refreshNet() {
        if (bar == null) return
        // SIM reads and the window walk are binder calls: never on the main thread, where a wake
        // or a panel may be animating. Only the results are handed back to draw
        barH.post {
            val sims = runCatching { Cell.sims(this) }.getOrDefault(emptyList())
            val cm = getSystemService(android.net.ConnectivityManager::class.java)
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            val wifi = caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
            val online = caps == null || caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            val air = android.provider.Settings.Global.getInt(contentResolver, android.provider.Settings.Global.AIRPLANE_MODE_ON, 0) == 1
            val ims = scanIms()
            main.post {
                val b = bar ?: return@post
                b.sims = sims; b.wifi = wifi; b.air = air; b.online = online
                Cell.ims = ims; b.ims = ims
                b.invalidate()
            }
        }
    }

    private val barH by lazy { Handler(android.os.HandlerThread("strata-bar").apply { start() }.looper) }

    private fun scanIms(): Set<String> {
        val found = mutableSetOf<String>()
        val rect = android.graphics.Rect() // its own: the shared one belongs to the main thread
        runCatching {
            for (w in windows) {
                if (w.type != AccessibilityWindowInfo.TYPE_SYSTEM) continue
                w.getBoundsInScreen(rect)
                if (rect.top > 0 || rect.height() > resources.displayMetrics.heightPixels / 6) continue
                val root = w.root ?: continue
                walk(root) { d ->
                    val t = d.lowercase(Locale.US)
                    if ("volte" in t || ("vo" in t && "lte" in t)) found += "VoLTE"
                    if ("vowifi" in t || "wi-fi calling" in t || "wifi calling" in t || ("vo" in t && "wifi" in t)) found += "VoWiFi"
                }
            }
        }
        if (found.isEmpty()) found += Cell.imsOf(this)
        return found
    }

    private fun walk(n: AccessibilityNodeInfo, f: (String) -> Unit) {
        n.contentDescription?.let { f(it.toString()) }
        n.text?.let { f(it.toString()) }
        for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, f) }
    }

    /** Things only an accessibility service may do. */
    fun action(name: String) {
        when (name) {
            "screenshot" -> main.postDelayed({ performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) }, 450)
            "power" -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
            "lock" -> performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            "shade" -> { allowShadeUntil = System.currentTimeMillis() + 15_000; performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) }
            else -> if (name.startsWith("tile:")) {
                // tile:labels[>id of the switch inside the tile's dialog]
                val (labels, inner) = name.removePrefix("tile:").split('>').let { it[0] to it.getOrNull(1) }
                clickTile(labels.split('|'), inner, keep = name.contains("record") || name.contains("cast"))
            }
        }
    }

    /**
     * Toggles with no public API (mobile data, airplane, screen record, dark…):
     * open the stock quick settings, press the matching tile, close it again.
     */
    private fun clickTile(labels: List<String>, inner: String?, keep: Boolean) {
        allowShadeUntil = System.currentTimeMillis() + 6_000
        // The panel stays up over the stock shade (an accessibility overlay draws above it) unless the
        // tile asks something of the user (screen record, cast): the old shade is pressed unseen
        main.postDelayed({
            performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            main.postDelayed({ tryTile(labels, inner, keep, 0) }, 450)
        }, if (keep) 250 else 0)
    }

    /** Close what the tile pressing opened, and let the panel read the switches again. */
    private fun tileDone() {
        main.postDelayed({
            performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            allowShadeUntil = 0
            tileTick.value++
        }, 300)
    }

    /** The switch [id] inside the dialog a tile opened (Internet: wifi_toggle, mobile_toggle), then Done. */
    private fun tryInner(id: String, n: Int) {
        var sw: AccessibilityNodeInfo? = null
        var done: AccessibilityNodeInfo? = null
        runCatching {
            for (w in windows) {
                val root = w.root ?: continue
                if (root.packageName != "com.android.systemui") continue
                sw = sw ?: root.findAccessibilityNodeInfosByViewId("com.android.systemui:id/$id").firstOrNull()
                done = done ?: root.findAccessibilityNodeInfosByViewId("com.android.systemui:id/done_button").firstOrNull()
            }
        }
        val s = sw
        if (s == null) {
            if (n < 8) main.postDelayed({ tryInner(id, n + 1) }, 150) else tileDone()
            return
        }
        s.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        // turning mobile data off asks first ("Turn off mobile data?"): the user already said so
        main.postDelayed({ confirm(0) { if (done?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) performGlobalAction(GLOBAL_ACTION_BACK); tileDone() } }, 200)
    }

    /** Press a SystemUI confirmation's positive button if one comes up, then [then]. */
    private fun confirm(n: Int, then: () -> Unit) {
        val ok = runCatching {
            windows.firstNotNullOfOrNull { w ->
                val r = w.root?.takeIf { it.packageName == "com.android.systemui" } ?: return@firstNotNullOfOrNull null
                listOf("android:id/button1", "com.android.systemui:id/button_ok").firstNotNullOfOrNull { r.findAccessibilityNodeInfosByViewId(it).firstOrNull() }
                    ?: r.findAccessibilityNodeInfosByText("Turn off").firstOrNull { it.isClickable && it.className?.contains("Button") == true }
            }
        }.getOrNull()
        when {
            ok != null -> { ok.performAction(AccessibilityNodeInfo.ACTION_CLICK); main.postDelayed(then, 250) }
            n < 6 -> main.postDelayed({ confirm(n + 1, then) }, 150)
            else -> then()
        }
    }

    private fun tryTile(labels: List<String>, inner: String?, keep: Boolean, n: Int) {
        var hit: AccessibilityNodeInfo? = null
        var pager: AccessibilityNodeInfo? = null
        runCatching {
            for (w in windows) {
                if (w.type != AccessibilityWindowInfo.TYPE_SYSTEM) continue
                val root = w.root ?: continue
                // a tile's own label starts with the name; a notification ("No internet") only mentions it
                hit = find(root) { node ->
                    val cd = (node.contentDescription ?: "").toString().lowercase(Locale.US).trim()
                    val tx = (node.text ?: "").toString().lowercase(Locale.US).trim()
                    labels.any { cd.startsWith(it) || tx.startsWith(it) }
                }
                pager = pager ?: find(root) { it.isScrollable }
                if (hit != null) break
            }
        }
        var h = hit
        while (h != null && !h.isClickable) h = h.parent
        if (h != null) {
            h.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            when {
                inner != null -> main.postDelayed({ tryInner(inner, 0) }, 300)
                !keep -> main.postDelayed({ tileDone() }, 50)
            }
        } else if (n < 4) {
            pager?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            main.postDelayed({ tryTile(labels, inner, keep, n + 1) }, 300)
        } else tileDone()
    }

    private fun find(n: AccessibilityNodeInfo, ok: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (ok(n)) return n
        for (i in 0 until n.childCount) n.getChild(i)?.let { c -> find(c, ok)?.let { return it } }
        return null
    }

    override fun onServiceConnected() {
        instance = this
        getSystemService(DisplayManager::class.java).registerDisplayListener(display, main)
        getSystemService(android.media.AudioManager::class.java).addOnModeChangedListener(mainExecutor, modeWatch)
        val h = statusBarHeight()
        val v = Bar(this, h)
        bar = v
        getSystemService(WindowManager::class.java).addView(v, WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, h,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
            title = "StrataBar"
        })
        // settings live in this process: the bar follows them as they change
        scope.launch { Store.cfg.collectLatest { v.take(it) } }
        scope.launch { Traffic.rate.collect { r -> v.rate = r; if (v.showNet && !v.ghost) v.invalidate() } }
        if (getSystemService(PowerManager::class.java).isInteractive) speed(true)
        barH.post { runCatching { getSystemService(android.net.ConnectivityManager::class.java).registerDefaultNetworkCallback(validCb, main) } }
        registerReceiver(events, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            @Suppress("DEPRECATION") addAction(android.net.ConnectivityManager.CONNECTIVITY_ACTION)
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
        })
        tick.run()
        update()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        // the front app scrolling or redrawing: its top colour may have changed (one-activity apps
        // switch screens this way). Cheap path, no window queries: at most one sample per 600 ms
        if (e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED || e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            if (e.packageName == fg && fg != packageName && !fullscreen && !CcOverlay.showing) {
                val now = System.currentTimeMillis()
                val since = now - lastContentSample
                main.removeCallbacks(sample)
                // inside the screenshot rate limit: one trailing sample at its end, so the last change is never missed
                if (since > 350) { lastContentSample = now; main.postDelayed(sample, 40) }
                else { main.postDelayed({ lastContentSample = System.currentTimeMillis(); sample.run() }, 360 - since) }
                // and once more when it has gone quiet: animations keep changing the colour after their last event
                main.removeCallbacks(sampleLate); main.postDelayed(sampleLate, 700)
            }
            return
        }
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) lockedAt = System.currentTimeMillis()
        // The stock shade never stays: whatever opened it (a pull the strip missed, an edge swipe in a
        // fullscreen app), it is collapsed unseen and our panel opens in its place. Only a window really
        // showing the shade's tiles counts; the keyguard fading out after an unlock looks like one by size.
        if (e.packageName == "com.android.systemui" && System.currentTimeMillis() > allowShadeUntil &&
            !collapsing && shadeOpen()) {
            val fresh = !CcOverlay.showing
            if (fresh && !callish()) openCc(afterUnlock = true) // a pull the strip never saw (fullscreen app, edge swipe): ours instead
            CcOverlay.focus(this, false) // hand focus to the shade so back can collapse it
            collapsing = true
            collapseShade(0)
            takeFocus(0)
            return
        }
        // fullscreen apps take the status bar window off screen; follow it
        val full = statusBarGone()
        if (full != fullscreen) { fullscreen = full; update() }
        // front app = the focused application window, not whoever sent the event
        val pkg = runCatching {
            windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }?.root?.packageName?.toString()
        }.getOrNull() ?: return
        // something opened an app (a notification, a tile): never leave it hidden under us
        if (CcOverlay.showing && e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            pkg != ccOver && pkg != packageName && e.packageName == pkg) CcOverlay.hide(this)
        // a screenshot is costly: only when the app's own screen changed
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && e.packageName == pkg) {
            val screen = "$pkg/${e.className}"
            if (screen != lastScreen) { lastScreen = screen; retint() }
        }
        if (pkg == fg) return
        fg = pkg
        bar?.take(Store.cfg.value)
        update()
        retint()
    }

    /** The keyguard's leaving changes no app window, so no event says the strip is wanted again: look. */
    private val recheck = Runnable {
        val full = statusBarGone()
        if (full != fullscreen) fullscreen = full
        runCatching { windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }?.root?.packageName?.toString() }
            .getOrNull()?.let { fg = it }
        update()
    }

    private fun statusBarGone(): Boolean = runCatching {
        val h = bar?.height ?: 0
        windows.none { w ->
            w.type == AccessibilityWindowInfo.TYPE_SYSTEM && w.getBoundsInScreen(rect).let { rect.top <= 0 && rect.height() in 1..h * 2 }
        }
    }.getOrDefault(false)

    /**
     * The strip over the status bar takes the pull-down itself, so the stock shade never gets it
     * and only one panel ever opens. Over Strata's own screens it stays as a clear catcher (they
     * draw their own bar); over fullscreen apps it steps aside, the app owns the top edge there.
     */
    fun update() {
        val b = bar ?: return
        val ours = fg == packageName
        b.ghost = ours && !CcOverlay.showing
        val show = CcOverlay.showing || (fg.isNotEmpty() && (ours || !fullscreen))
        if (b.visibility == (if (show) View.VISIBLE else View.INVISIBLE)) return
        b.visibility = if (show) View.VISIBLE else View.INVISIBLE
        // hidden must also mean untouchable: an invisible window still takes the touch
        val lp = b.layoutParams as? WindowManager.LayoutParams ?: return
        lp.flags = if (show) lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            else lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { getSystemService(WindowManager::class.java).updateViewLayout(b, lp) }
    }

    /** Take on the front app's own top colour, like the stock bar: one
     *  screenshot per app/activity switch, sampled just under our bar. */
    private fun retint() {
        main.removeCallbacks(sample)
        main.removeCallbacks(sampleLate)
        // early, as soon as the new screen has a frame up, then once its enter
        // animation has settled; tintTo glides between them, never a snap
        main.postDelayed(sample, 40)
        main.postDelayed(sampleLate, 380)
    }

    private val sampleLate = Runnable { sample.run() }
    private var lastContentSample = 0L

    private val sample = Runnable {
        val b = bar ?: return@Runnable
        if (fullscreen || fg == packageName) return@Runnable
        runCatching {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(r: ScreenshotResult) {
                    val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                    r.hardwareBuffer.close()
                    val sw = hw?.copy(Bitmap.Config.ARGB_8888, false)
                    hw?.recycle()
                    if (sw == null) return
                    val y = (b.height + 3).coerceAtMost(sw.height - 1)
                    var rs = 0; var gs = 0; var bs = 0; var n = 0
                    var x = sw.width / 10
                    while (x < sw.width * 9 / 10) {
                        val c = sw.getPixel(x, y)
                        rs += Color.red(c); gs += Color.green(c); bs += Color.blue(c); n++
                        x += sw.width / 24
                    }
                    sw.recycle()
                    val light = (0.299 * rs / n + 0.587 * gs / n + 0.114 * bs / n) > 150
                    b.tintTo(Color.rgb(rs / n, gs / n, bs / n),
                        if (light) 0xFF1A1A1A.toInt() else 0xFFF2F2F2.toInt(),
                        if (light) 0xFF5A5A5A.toInt() else 0xFFB0B0B0.toInt())
                }
                override fun onFailure(code: Int) {}
            })
        }
    }

    /** [follow]: the finger is still down on the bar and will drive the panel. */
    /** [afterUnlock]: the stock shade was really pulled (its tiles are showing), so the unlock grace doesn't apply. */
    fun openCc(follow: Boolean = false, afterUnlock: Boolean = false) {
        // never over the keyguard, never in the moment it goes away
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        if (!afterUnlock && System.currentTimeMillis() - lockedAt < TOUCH_GRACE) return
        // home's own panel or drawer is out: never a second panel over it, whichever way the pull
        // came (the bar, or the stock shade an edge swipe opened, which is collapsed all the same)
        if (homeSheet && fg == packageName) return
        // one panel everywhere, home included: the same overlay, following the finger
        if (CcOverlay.open(this, follow)) ccOver = fg
    }
    private var ccOver = ""

    /** The panel went away: the bar takes the app's colour again. */
    fun closed() { update(); retint() } // app in front when the panel opened

    /** SystemUI ignores a collapse while its open animation runs: keep asking until it's down. */
    private fun collapseShade(n: Int) {
        // some ROMs ignore DISMISS_NOTIFICATION_SHADE; back always collapses the shade
        // while it holds focus, and is only sent while it is really open
        if (n == 0 || !shadeFocused()) performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        else performGlobalAction(GLOBAL_ACTION_BACK)
        if (n < 20) main.postDelayed({ if (shadeOpen()) collapseShade(n + 1) else collapsing = false }, 120L)
        else collapsing = false
    }

    private var collapsing = false

    private fun shadeFocused(): Boolean = runCatching { windows.any { w -> w.isFocused && isShade(w) } }.getOrDefault(false)

    /**
     * The stock shade's window: full width, from the very top, most of the screen tall, and showing
     * its quick tiles. The keyguard fading out after an unlock is the same window at the same size,
     * but never shows the tiles: by size alone it passed for a pulled shade, and the panel opened
     * on its own over a fingerprint unlock.
     */
    private fun isShade(w: AccessibilityWindowInfo): Boolean {
        if (w.type != AccessibilityWindowInfo.TYPE_SYSTEM) return false
        val screen = getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
        w.getBoundsInScreen(rect)
        if (!(rect.top <= 0 && rect.width() >= screen.width() * 0.9 && rect.height() > screen.height() * 0.6)) return false
        val root = w.root ?: return false
        if (root.packageName != "com.android.systemui") return false
        return shadeIds.any { id -> root.findAccessibilityNodeInfosByViewId(id).any { it.isVisibleToUser } }
    }
    private val shadeIds = listOf("com.android.systemui:id/qqs_tile_layout", "com.android.systemui:id/quick_settings_panel", "com.android.systemui:id/notification_stack_scroller")

    private fun shadeOpen(): Boolean = runCatching {
        // the PIN bouncer is a tall SystemUI window too: never touch it
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) { lockedAt = System.currentTimeMillis(); return false }
        windows.any { isShade(it) }
    }.getOrDefault(false)

    /** Back must reach the panel: take focus only once the stock shade is down. */
    private fun takeFocus(n: Int) {
        if (!CcOverlay.showing) return
        if (shadeOpen() && n < 20) { main.postDelayed({ takeFocus(n + 1) }, 80L); return }
        CcOverlay.focus(this, true)
    }

    @SuppressLint("DiscouragedApi", "InternalInsetResource")
    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else (32 * resources.displayMetrics.density).toInt()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        scope.cancel()
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(display)
        runCatching { getSystemService(android.media.AudioManager::class.java).removeOnModeChangedListener(modeWatch) }
        LockOverlay.hide(this)
        CcOverlay.destroy(this)
        ChargeOverlay.destroy(this)
        main.removeCallbacks(tick)
        speed(false)
        runCatching { getSystemService(android.net.ConnectivityManager::class.java).unregisterNetworkCallback(validCb) }
        runCatching { unregisterReceiver(events) }
        bar?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        bar = null
        super.onDestroy()
    }

    companion object {
        @Volatile var instance: BarService? = null
        @Volatile var allowShadeUntil = 0L
        /** Bumped when a tile pressed in the stock shade has gone through: the panel reads the switches again. */
        val tileTick = kotlinx.coroutines.flow.MutableStateFlow(0)
        /** Last time the keyguard was seen up (or the screen woke, or it was just dismissed). */
        @Volatile var lockedAt = 0L
        /** Last finger down on our bar: the only thing that may open the panel in an app. */
        @Volatile var topTouchAt = 0L
        /** Home's own control center or drawer is out (set by home): no pull then opens the overlay panel.
         *  It opened the overlay panel over home's own one, two full panels drawn every frame. Stepping
         *  aside instead let the top edge through to the system, which showed the stock bar. */
        @Volatile var homeSheet = false
        /** A touch this soon after the keyguard went is the unlock gesture's tail, not a pull; any later one is the user's. */
        const val TOUCH_GRACE = 700L
    }

    /** time · day on the left, network + battery capsule on the right, camera gap in the middle. */
    @SuppressLint("ViewConstructor")
    private inner class Bar(c: Context, private val h: Int) : View(c) {
        var bg = 0; var fgc = 0; var accent = 0; var muted = 0
        val urgent = 0xFFFFB4AB.toInt()
        var level = 0; var charging = false; var air = false
        var monoLook = false // the Strata look: interface text in the mono face
        var showDay = true; var showNet = true; var showPct = true
        var sims: List<Sim> = emptyList(); var wifi = false; var ims: Set<String> = emptySet()
        var rate = Rate(); var online = true
        private var ts = 0.9f
        private val d = resources.displayMetrics.density
        private val mono = resources.getFont(R.font.mono_regular)
        private val bold = resources.getFont(R.font.mono_bold)
        private val sans = Typeface.create("sans-serif", Typeface.NORMAL)
        private val sansBold = Typeface.create("sans-serif", Typeface.BOLD)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply { hinting = Paint.HINTING_OFF }
        var time = SimpleDateFormat("HH:mm", Locale.getDefault())
        private val day = SimpleDateFormat("EEE d", Locale.US)
        private val r = RectF()
        private var downY = 0f
        private var fired = false
        private var following = false
        private var lastY = 0f
        private var vt: android.view.VelocityTracker? = null

        /** Colours and switches from the settings, unless an app's own colour is showing. */
        fun take(cfg: Cfg) {
            showDay = cfg.barDay
            time = SimpleDateFormat(if (cfg.hour24) "HH:mm" else "h:mm", Locale.getDefault())
            showNet = cfg.barNet
            showPct = cfg.barPct
            monoLook = cfg.theme == UiTheme.ryoku
            ts = cfg.textScale.toFloat()
            tintAnim?.cancel()
            bg = cfg.pal.bg; fgc = cfg.pal.fg; accent = cfg.pal.primary; muted = cfg.pal.muted
            invalidate()
        }

        /** Width each side cluster may take: the screen minus the camera hole and 70dp around it, halved. */
        // measured once the view has a width: computed before layout it came out from a zero width,
        // and a service context's window metrics may carry no cutout at all
        private var sideAt = -1
        private var sideW = 0f
        /** A camera hole in the middle third: the capsule has only the right half. */
        private var centred = false
        private val side: Float get() {
            if (sideAt != width) {
                sideAt = width
                val hole = dev.hex.strata.ui.topCutout(this)
                centred = hole != null && hole.centerX() > width / 3f && hole.centerX() < width * 2 / 3f
                val gap = if (hole == null) 0f else hole.width() + 70 * d
                sideW = (width - gap) / 2 - 18 * d
            }
            return sideW
        }
        /** Dropped, in this order, before the capsule is shrunk: as home does beside a centred hole. */
        private var noIms = false
        private var noSpeed = false

        /** Interface text as home draws it: the Strata look uses the mono face, the
         *  others the system sans, 6% larger with most tracking taken out. */
        private fun style(size: Float, heavy: Boolean, track: Float = 0f, glyph: Boolean = false) {
            val sansText = !monoLook && !glyph
            p.typeface = when {
                sansText -> if (heavy) sansBold else sans
                heavy -> bold
                else -> mono
            }
            val px = (if (sansText) size * 1.06f else size) * ts * d
            p.textSize = px
            val trackPx = (if (sansText) track * 0.3f else track) * d
            p.letterSpacing = if (px > 0) trackPx / px else 0f
        }

        private fun text(cv: Canvas?, t: String, x: Float, cy: Float, color: Int): Float {
            if (cv != null) {
                p.color = color
                val fm = p.fontMetrics
                cv.drawText(t, x, cy - (fm.ascent + fm.descent) / 2, p)
            }
            return p.measureText(t)
        }

        private fun alpha(c: Int, a: Float) = (c and 0x00FFFFFF) or ((a * 255).toInt() shl 24)

        /** The right capsule's contents; draws when [cv] is given, returns the width either way. */
        private fun cluster(cv: Canvas?, x0: Float, cy: Float): Float {
            var x = x0
            if (showNet) {
                if (air && !wifi) {
                    style(12f, false, glyph = true); x += text(cv, "󰀝", x, cy, fgc)
                } else {
                    if (air) { style(11f, false, glyph = true); x += text(cv, "󰀝", x, cy, fgc) + 5 * d }
                    // the speed, number over unit, ahead of the network it runs on
                    if (!noSpeed && (wifi || sims.any { it.data && it.dataOn })) x += speedLabel(cv, x, cy) + 5 * d
                    if (!noIms) for (tag in ims.sorted()) {
                        style(7.5f, true)
                        val tw = p.measureText(tag)
                        if (cv != null) {
                            r.set(x, cy - 6 * d, x + tw + 8 * d, cy + 6 * d)
                            p.style = Paint.Style.STROKE; p.strokeWidth = 1 * d; p.color = alpha(muted, 0.7f)
                            cv.drawRoundRect(r, 2 * d, 2 * d, p)
                            p.style = Paint.Style.FILL
                        }
                        text(cv, tag, x + 4 * d, cy, muted)
                        x += tw + 14 * d
                    }
                    if (!air) for (sim in sims) {
                        if (sim.data && !wifi && sim.type.isNotEmpty()) {
                            style(8.5f, true); x += text(cv, sim.type, x, cy - 2 * d, fgc) + 1 * d
                            if (sim.dataOn) x += arrows(cv, x, cy) + 2 * d else x += 2 * d
                        }
                        for (i in 0 until 4) {
                            if (cv != null) {
                                p.color = if (i < sim.level) fgc else alpha(muted, 0.3f)
                                val bh = (4 + i * 2) * d
                                cv.drawRect(x, cy - bh / 2, x + 2.5f * d, cy + bh / 2, p)
                            }
                            x += 4 * d
                        }
                        x += 5 * d
                    }
                    if (wifi) {
                        style(12f, false, glyph = true); val gw = text(cv, "󰖩", x, cy, fgc)
                        // connected, no internet: the stock bar's cross on the icon
                        if (!online) { style(7.5f, true, glyph = true); text(cv, "✕", x + gw - 3 * d, cy + 4 * d, urgent) }
                        x += gw + 1.5f * d
                        x += arrows(cv, x, cy)
                    }
                    else if (sims.isEmpty()) { style(12f, false, glyph = true); x += text(cv, "󰖪", x, cy, urgent) }
                }
                if (cv != null) { p.color = alpha(fgc, 0.2f); cv.drawRect(x + 8 * d, cy - 5 * d, x + 9 * d, cy + 5 * d, p) }
                x += 17 * d
            }
            // battery: 20x10 body, 1.5 inset fill, 1.5x4 nub, bolt when charging
            val bc = if (level <= 15 && !charging) urgent else if (charging) accent else fgc
            if (cv != null) {
                r.set(x + 0.5f * d, cy - 4.5f * d, x + 19.5f * d, cy + 4.5f * d)
                p.style = Paint.Style.STROKE; p.strokeWidth = 1 * d; p.color = alpha(bc, 0.7f)
                cv.drawRoundRect(r, 2.5f * d, 2.5f * d, p)
                p.style = Paint.Style.FILL
                val inner = 17f * d * (level.coerceIn(5, 100) / 100f)
                r.set(x + 2.5f * d, cy - 2.5f * d, x + 0.5f * d + inner, cy + 2.5f * d)
                p.color = bc
                cv.drawRoundRect(r, 1 * d, 1 * d, p)
                p.color = alpha(bc, 0.7f)
                cv.drawRect(x + 20 * d, cy - 2 * d, x + 21.5f * d, cy + 2 * d, p)
            }
            x += 21.5f * d
            if (charging) { style(10f, false, glyph = true); x += 3 * d + text(cv, "󱐋", x + 3 * d, cy, bc) }
            if (showPct) { style(11f, true, 0.5f); x += 5 * d + text(cv, "$level", x + 5 * d, cy, fgc) }
            return x - x0
        }

        /** ▲ over ▼, each lit while data moves that way; returns the width. */
        private fun arrows(cv: Canvas?, x: Float, cy: Float): Float {
            val w = 5 * d; val h = 10 * d
            if (cv != null) {
                val top = cy - h / 2
                fun tri(up: Boolean, lit: Boolean) {
                    path.reset()
                    if (up) { path.moveTo(x + w / 2, top); path.lineTo(x + w, top + h * 0.42f); path.lineTo(x, top + h * 0.42f) }
                    else { path.moveTo(x, top + h * 0.58f); path.lineTo(x + w, top + h * 0.58f); path.lineTo(x + w / 2, top + h) }
                    path.close()
                    p.color = if (lit) fgc else alpha(muted, 0.35f)
                    cv.drawPath(path, p)
                }
                tri(true, rate.up >= 1024); tri(false, rate.down >= 1024)
            }
            return w
        }
        private val path = android.graphics.Path()

        /** "1.2" over "MB/s", centred on each other; returns the width. */
        private fun speedLabel(cv: Canvas?, x: Float, cy: Float): Float {
            val (n, u) = rate.label()
            p.typeface = sansBold; p.letterSpacing = 0f
            p.textSize = 8.5f * d; val wn = p.measureText(n)
            p.typeface = sans; p.textSize = 6.5f * d; val wu = p.measureText(u)
            val w = maxOf(wn, wu)
            if (cv != null) {
                p.color = fgc
                p.typeface = sansBold; p.textSize = 8.5f * d
                cv.drawText(n, x + (w - wn) / 2, cy - 0.5f * d, p)
                p.typeface = sans; p.textSize = 6.5f * d
                cv.drawText(u, x + (w - wu) / 2, cy + 6.5f * d, p)
            }
            return w
        }

        /** Over Strata's own screens: catches the pull, draws nothing. */
        var ghost = false
            set(v) { if (field != v) { field = v; invalidate() } }

        override fun onDraw(cv: Canvas) {
            if (ghost) return
            cv.drawColor(bg)
            val cy = h * 0.5f
            val now = Date()
            var x = 18 * d
            style(14f, true, 0.5f)
            x += text(cv, time.format(now), x, cy, fgc)
            if (showDay) {
                x += 8 * d
                p.color = accent
                cv.drawRect(x, cy - 1.5f * d, x + 3 * d, cy + 1.5f * d, p)
                x += 11 * d
                style(11f, false, 0.5f)
                text(cv, day.format(now).uppercase(Locale.US).replace(".", ""), x, cy, alpha(fgc, 0.7f))
            }
            // right capsule: shrunk to fit beside the camera hole, never clipped
            val room = side
            val pad = (if (centred) 7 else 10) * d
            // what home shows: no VoLTE tags beside a centred hole (the panel has them), then the
            // speed goes before anything is shrunk, and never below 90%, which read as tiny
            noIms = centred; noSpeed = false
            var items = cluster(null, 0f, cy)
            if (items + 2 * pad > room && !noIms) { noIms = true; items = cluster(null, 0f, cy) }
            if (items + 2 * pad > room) { noSpeed = true; items = cluster(null, 0f, cy) }
            val right = width - 18 * d
            val k = if (items + 2 * pad > room) maxOf(0.9f, room / (items + 2 * pad)) else 1f
            cv.save()
            cv.scale(k, k, right, cy)
            val pillL = right - items - 2 * pad
            val ph = 22 * d
            r.set(pillL, cy - ph / 2, right, cy + ph / 2)
            p.style = Paint.Style.FILL; p.color = alpha(bg, 0.45f)
            cv.drawRoundRect(r, ph / 2, ph / 2, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1 * d; p.color = alpha(fgc, 0.10f)
            cv.drawRoundRect(r, ph / 2, ph / 2, p)
            p.style = Paint.Style.FILL
            cluster(cv, pillL + pad, cy)
            cv.restore()
        }

        /** Glide to the app's colours instead of snapping (the stock bar fades too). */
        private var tintAnim: android.animation.ValueAnimator? = null
        fun tintTo(nbg: Int, nfg: Int, nmuted: Int) {
            if (nbg == bg && nfg == fgc && nmuted == muted) return
            tintAnim?.cancel()
            val (b0, f0, m0) = Triple(bg, fgc, muted)
            val ev = android.animation.ArgbEvaluator()
            tintAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 160
                interpolator = android.view.animation.DecelerateInterpolator()
                addUpdateListener {
                    val t = it.animatedFraction
                    bg = ev.evaluate(t, b0, nbg) as Int
                    fgc = ev.evaluate(t, f0, nfg) as Int
                    muted = ev.evaluate(t, m0, nmuted) as Int
                    invalidate()
                }
                start()
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = e.rawY; lastY = e.rawY; fired = false; following = false
                    vt?.recycle(); vt = android.view.VelocityTracker.obtain().also { it.addMovement(e) }
                    topTouchAt = System.currentTimeMillis()
                    // touches from waking or unlocking are not the user reaching for the bar
                    val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
                    if (locked || System.currentTimeMillis() - lockedAt < TOUCH_GRACE || (ghost && homeSheet)) fired = true
                    else CcOverlay.prime(this@BarService)
                }
                MotionEvent.ACTION_MOVE -> {
                    vt?.addMovement(e)
                    if (!fired && e.rawY - downY > 6 * d) { fired = true; following = true; openCc(follow = true) }
                    if (following) CcOverlay.send(CcOverlay.Drag(e.rawY - lastY))
                    lastY = e.rawY
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    vt?.addMovement(e); vt?.computeCurrentVelocity(1000)
                    val v = vt?.yVelocity ?: 0f
                    vt?.recycle(); vt = null
                    // a tap opens it fully; a touch the system cancelled is no tap
                    if (!fired) { if (e.actionMasked == MotionEvent.ACTION_UP) openCc() else CcOverlay.cancel(this@BarService) }
                    else if (following) CcOverlay.send(CcOverlay.End(v))
                    fired = true; following = false
                }
            }
            return true
        }
    }
}
