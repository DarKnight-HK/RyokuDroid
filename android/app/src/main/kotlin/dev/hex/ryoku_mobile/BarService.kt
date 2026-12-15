package dev.hex.ryoku_mobile

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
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
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 力 bar everywhere: an accessibility overlay drawn over the system status bar
 * in every app. Pulling down on it opens the Ryoku control center instead of
 * the stock shade. One plain View, redrawn once a minute and on battery change.
 */
class BarService : AccessibilityService() {
    private var bar: Bar? = null
    private val main = Handler(Looper.getMainLooper())
    private var fg = "" // package in front
    private var fullscreen = false
    private var lastScreen = "" // app/activity last sampled for the bar colour

    private val tick = object : Runnable {
        override fun run() {
            refreshNet()
            main.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000)
        }
    }

    private val events = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    main.removeCallbacks(tick)
                    closeCc()
                    // this service is bound at high priority, the app's own receiver
                    // can be deferred (first sleep after an update): raise the lock from here too
                    (application as RyokuApp).let { if (it.lockOn) it.showLock() }
                }
                Intent.ACTION_SCREEN_ON -> { lockedAt = System.currentTimeMillis(); main.removeCallbacks(tick); tick.run() }
                // the keyguard is going away: its window stays tall for the fade
                Intent.ACTION_USER_PRESENT -> lockedAt = System.currentTimeMillis()
                Intent.ACTION_AIRPLANE_MODE_CHANGED, "android.net.conn.CONNECTIVITY_CHANGE" -> main.postDelayed({ refreshNet() }, 800)
                Intent.ACTION_BATTERY_CHANGED -> {
                    val b = bar ?: return
                    b.level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 /
                        i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                    val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                    b.charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
                    b.invalidate()
                }
            }
        }
    }

    /** Signal, network type, wifi and the VoLTE/VoWiFi flags, then one redraw. */
    fun refreshNet() {
        val b = bar ?: return
        b.sims = try { Cell.sims(this) } catch (_: Exception) { emptyList() }
        val cm = getSystemService(android.net.ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        b.wifi = caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
        scanIms()
        b.invalidate()
    }

    /** Read VoLTE / VoWiFi off the stock status bar's icon labels (no public API for them). */
    private fun scanIms() {
        val found = mutableSetOf<String>()
        try {
            for (w in windows) {
                if (w.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM) continue
                w.getBoundsInScreen(rect)
                if (rect.top > 0 || rect.height() > resources.displayMetrics.heightPixels / 6) continue
                val root = w.root ?: continue
                walk(root) { d ->
                    val t = d.lowercase(Locale.US)
                    if ("volte" in t || ("vo" in t && "lte" in t)) found += "VoLTE"
                    if ("vowifi" in t || "wi-fi calling" in t || "wifi calling" in t || ("vo" in t && "wifi" in t)) found += "VoWiFi"
                }
            }
        } catch (_: Exception) {}
        if (found.isEmpty()) found += Cell.imsOf(this)
        Cell.ims = found
        bar?.ims = found
    }


    private fun walk(n: android.view.accessibility.AccessibilityNodeInfo, f: (String) -> Unit) {
        n.contentDescription?.let { f(it.toString()) }
        n.text?.let { f(it.toString()) }
        for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, f) }
    }

    /** Things only an accessibility service may do, asked for by the control center. */
    fun action(name: String) {
        when (name) {
            "screenshot" -> main.postDelayed({ performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) }, 450)
            "power" -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
            "lock" -> performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            else -> if (name.startsWith("tile:")) clickTile(name.removePrefix("tile:").split('|'), keep = name.contains("record"))
        }
    }

    /**
     * Toggles with no public API (mobile data, airplane, screen record, dark…):
     * open the stock quick settings, press the matching tile, close it again.
     */
    private fun clickTile(labels: List<String>, keep: Boolean) {
        allowShadeUntil = System.currentTimeMillis() + 6_000
        main.postDelayed({
            performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            main.postDelayed({ tryTile(labels, keep, 0) }, 450)
        }, 250) // let the control center close first
    }

    private fun tryTile(labels: List<String>, keep: Boolean, n: Int) {
        var hit: android.view.accessibility.AccessibilityNodeInfo? = null
        var pager: android.view.accessibility.AccessibilityNodeInfo? = null
        try {
            for (w in windows) {
                if (w.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM) continue
                val root = w.root ?: continue
                hit = find(root) { node ->
                    val d = ((node.contentDescription ?: "").toString() + " " + (node.text ?: "")).lowercase(Locale.US)
                    labels.any { d.contains(it) }
                }
                pager = pager ?: find(root) { it.isScrollable }
                if (hit != null) break
            }
        } catch (_: Exception) {}
        var h = hit
        while (h != null && !h.isClickable) h = h.parent
        if (h != null) {
            h.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
            if (!keep) main.postDelayed({ performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE) }, 350)
        } else if (n < 4) {
            pager?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            main.postDelayed({ tryTile(labels, keep, n + 1) }, 300)
        } else {
            performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        }
    }

    private fun find(
        n: android.view.accessibility.AccessibilityNodeInfo,
        ok: (android.view.accessibility.AccessibilityNodeInfo) -> Boolean,
    ): android.view.accessibility.AccessibilityNodeInfo? {
        if (ok(n)) return n
        for (i in 0 until n.childCount) n.getChild(i)?.let { c -> find(c, ok)?.let { return it } }
        return null
    }

    /**
     * Display off, straight from DisplayManager: a direct callback, never stuck
     * behind a busy broadcast queue (an app update floods it, and SCREEN_OFF
     * then arrives after the user has already woken the phone).
     */
    private val display = object : android.hardware.display.DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) {
            if (id != android.view.Display.DEFAULT_DISPLAY) return
            val st = getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(id)?.state
            val app = application as RyokuApp
            if (st == android.view.Display.STATE_OFF || st == android.view.Display.STATE_DOZE) {
                // the proximity sensor (a call, a voice note at the ear) blanks the
                // panel but leaves the phone awake: that is not a lock
                if (getSystemService(android.os.PowerManager::class.java).isInteractive) return
            }
            if (st == android.view.Display.STATE_OFF || st == android.view.Display.STATE_DOZE) {
                closeCc()
                if (app.lockOn) app.showLock()
            } else if (st == android.view.Display.STATE_ON && LockOverlay.showing) {
                RyokuApp.lockChannel?.invokeMethod("wake", null) // fresh notifications, battery
            } else if (st == android.view.Display.STATE_ON && app.lockOn && !LockOverlay.showing &&
                getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) {
                app.showLock() // safety net: the off signal was missed, never leave the stock lock up
            }
        }
    }

    override fun onServiceConnected() {
        instance = this
        getSystemService(android.hardware.display.DisplayManager::class.java).registerDisplayListener(display, main)
        val wm = getSystemService(WindowManager::class.java)
        val h = statusBarHeight()
        val v = Bar(this, h)
        bar = v
        loadPalette()
        wm.addView(v, WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, h,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
        })
        registerReceiver(events, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            @Suppress("DEPRECATION") addAction(android.net.ConnectivityManager.CONNECTIVITY_ACTION)
            addAction("android.intent.action.SIG_STR")
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
        })
        tick.run()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        // Just woken or unlocked (fingerprint, face, PIN): the keyguard's own
        // full-height window fades out over ~1 s and looks exactly like a
        // pulled shade. No finger pulled anything then: leave it alone.
        val km = getSystemService(android.app.KeyguardManager::class.java)
        if (km.isKeyguardLocked) lockedAt = System.currentTimeMillis()
        val justUnlocked = System.currentTimeMillis() - lockedAt < UNLOCK_GRACE
        if (!justUnlocked && e.packageName == "com.android.systemui" && shadeOpen()) {
            // the stock shade got pulled from the very top edge: swap in ours,
            // unless the user asked for the system shade from the control center
            if (System.currentTimeMillis() > allowShadeUntil) {
                // SystemUI watches top-edge swipes itself, so its shade always starts
                // to open. Ours is an overlay above it: cover it on this very event
                // and collapse it unseen underneath.
                // our panel may hold focus already (pulled from our own bar): hand
                // it to the shade so a back can collapse it, then take it back
                cc.focus(this, false)
                collapseShade(0) // first, while the shade still has focus
                // Only a finger on the top edge opens ours. Where our bar is up it
                // sees that finger land; anything else that grows a tall SystemUI
                // window (volume, the keyguard fading out) is put away, nothing more.
                val reached = bar?.visibility != View.VISIBLE ||
                    System.currentTimeMillis() - topTouchAt < 1500
                val home = MainActivity.front
                if (!reached || LockOverlay.showing) {
                    if (cc.showing) takeFocus(0)
                } else if (home != null && !cc.showing) {
                    // Ryoku's home draws its own panel (it may already be
                    // following the finger): a second one on top would make two
                    home.pullCc()
                } else if (cc.showing) takeFocus(0) else openCc()
            }
            return
        }
        // fullscreen apps take the status bar window off screen; follow it
        val full = statusBarGone()
        if (full != fullscreen) { fullscreen = full; update() }
        // front app = the focused application window, not whoever sent the event
        // (our own overlay and system popups send events too)
        val pkg = try {
            windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }
                ?.root?.let { r -> r.packageName?.toString().also { r.recycle() } }
        } catch (_: Exception) { null } ?: return
        // something opened an app (a notification action, a tile): never leave it hidden under us
        if (cc.showing && e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            pkg != ccOver && pkg != packageName && e.packageName == pkg) closeCc()
        // A screenshot is costly (GPU readback, full-screen bitmap): take one only
        // when the app's own screen changed, not for every keyboard, popup or
        // dialog that sends a window-state event.
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && e.packageName == pkg) {
            val screen = "$pkg/${e.className}"
            if (screen != lastScreen) { lastScreen = screen; retint() }
        }
        if (pkg == fg) return
        fg = pkg
        loadPalette() // wallpaper may have changed the colours
        update()
        retint()
    }

    private val rect = android.graphics.Rect()

    /** SystemUI ignores a collapse while its open animation runs: keep asking until it's down. */
    private fun collapseShade(n: Int) {
        // some ROMs ignore DISMISS_NOTIFICATION_SHADE; back always collapses the
        // shade while it holds focus (ours gives it up meanwhile), and is only sent
        // while the shade is really open, so it can't reach the app behind
        // ask again on every try: a dismiss sent mid-animation is dropped by some ROMs
        if (n == 0 || !shadeFocused()) performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        else performGlobalAction(GLOBAL_ACTION_BACK)
        if (n < 20) main.postDelayed({ if (shadeOpen()) collapseShade(n + 1) }, 120L)
    }

    /** The shade itself holds input focus, so a back press goes to it and nowhere else. */
    private fun shadeFocused(): Boolean = try {
        windows.any { w -> w.isFocused && isShade(w) }
    } catch (_: Exception) { false }

    /** The stock shade's window: full width, from the very top, most of the screen tall.
     *  The volume slider is tall too (more so mid-animation), but narrow. */
    private fun isShade(w: android.view.accessibility.AccessibilityWindowInfo): Boolean {
        if (w.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM) return false
        val screen = getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
        w.getBoundsInScreen(rect)
        return rect.top <= 0 && rect.width() >= screen.width() * 0.9 && rect.height() > screen.height() * 0.6
    }

    /** Shade expanded = a SystemUI window covering most of the screen. */
    private fun shadeOpen(): Boolean = try {
        // the pattern/PIN bouncer is a tall SystemUI window too: never touch it
        if (getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) {
            lockedAt = System.currentTimeMillis()
            return false
        }
        windows.any { isShade(it) }
    } catch (_: Exception) { false }

    private fun statusBarGone(): Boolean = try {
        val h = bar?.height ?: 0
        windows.none { w ->
            w.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM &&
                w.getBoundsInScreen(rect).let { rect.top <= 0 && rect.height() in 1..h * 2 }
        }
    } catch (_: Exception) { false }

    /** Hidden over Ryoku itself (it has its own bar) and over fullscreen apps. */
    fun update() {
        val b = bar ?: return
        val show = ccOpen || (!fullscreen && fg != packageName)
        if (b.visibility == (if (show) View.VISIBLE else View.INVISIBLE)) return
        b.visibility = if (show) View.VISIBLE else View.INVISIBLE
        // hidden must also mean untouchable: an invisible window still takes the
        // touch, and a pull on it opened our panel over home's own
        val lp = b.layoutParams as? WindowManager.LayoutParams ?: return
        lp.flags = if (show) lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            else lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try { getSystemService(WindowManager::class.java).updateViewLayout(b, lp) } catch (_: Exception) {}
    }

    /** Take on the front app's own top colour, like the stock bar does: one
     *  screenshot per app/activity switch, sampled just under our bar. */
    private fun retint() {
        main.removeCallbacks(sample)
        main.postDelayed(sample, 380) // after the app's enter animation
    }

    private val sample = Runnable {
        val b = bar ?: return@Runnable
        if (ccOpen || fullscreen || fg == packageName || android.os.Build.VERSION.SDK_INT < 30) return@Runnable
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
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
                    val col = Color.rgb(rs / n, gs / n, bs / n)
                    val light = (0.299 * rs / n + 0.587 * gs / n + 0.114 * bs / n) > 150
                    b.bg = col
                    b.fgc = if (light) 0xFF1A1A1A.toInt() else 0xFFF2F2F2.toInt()
                    b.muted = if (light) 0xFF5A5A5A.toInt() else 0xFFB0B0B0.toInt()
                    b.invalidate()
                }
                override fun onFailure(code: Int) {}
            })
        } catch (_: Exception) {}
    }

    fun loadPalette() {
        val raw = getSharedPreferences("FlutterSharedPreferences", MODE_PRIVATE).getString("flutter.cfg", null)
        val cfg = try { JSONObject(raw!!) } catch (_: Exception) { null }
        val pal = cfg?.optJSONObject("pal")
        bar?.apply {
            showDay = cfg?.optBoolean("barDay", true) ?: true
            time = SimpleDateFormat(if (cfg?.optBoolean("hour24", true) != false) "HH:mm" else "h:mm", Locale.getDefault())
            showNet = cfg?.optBoolean("barNet", true) ?: true
            showPct = cfg?.optBoolean("barPct", true) ?: true
            bg = pal?.optLong("bg")?.toInt() ?: 0xFF1D1108.toInt()
            fgc = pal?.optLong("fg")?.toInt() ?: 0xFFF7DECE.toInt()
            accent = pal?.optLong("primary")?.toInt() ?: 0xFFFFB782.toInt()
            muted = pal?.optLong("muted")?.toInt() ?: 0xFFA28D7F.toInt()
            invalidate()
        }
    }

    /** The control center, drawn above apps *and* the stock shade. */
    private var ccOver = "" // app in front when the control center opened
    private val cc = EngineOverlay("RyokuCc", transparent = true, focusable = false, keep = true, onBack = {
        RyokuApp.ccChannel?.invokeMethod("ccClose", null)
    })

    /** [follow]: the finger is still down on the bar and will drive the panel. */
    fun openCc(follow: Boolean = false) {
        // never over the keyguard, never in the moment it goes away
        if (getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) return
        if (System.currentTimeMillis() - lockedAt < UNLOCK_GRACE) return
        // home draws its own panel: a second one on top of it would make two
        if (MainActivity.front != null) { MainActivity.front?.pullCc(); return }
        val e = (application as RyokuApp).warmCcEngine()
        if (!cc.show(this, e)) return
        ccOver = fg
        ccOpen = true
        RyokuApp.ccChannel?.invokeMethod("ccOpen", follow)
        takeFocus(0)
    }

    /** Back must reach the panel, not the app under it: take input focus, but only
     *  once the stock shade is down, or SystemUI would never let go of it. */
    private fun takeFocus(n: Int) {
        if (!cc.showing) return
        if (shadeOpen() && n < 20) { main.postDelayed({ takeFocus(n + 1) }, 80L); return }
        cc.focus(this, true)
    }

    /** Instant, no animation: used once Dart has animated out, or before launching something. */
    /** The reply field wants the keyboard: only then may the overlay take focus. */
    fun ccFocus(on: Boolean) { if (on) cc.focus(this, true) } // open panel keeps focus for back

    fun closeCc() {
        if (!cc.showing) return
        cc.hide(this)
        ccOpen = false
        RyokuApp.ccChannel?.invokeMethod("ccHidden", null)
    }

    @SuppressLint("DiscouragedApi", "InternalInsetResource")
    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else (32 * resources.displayMetrics.density).toInt()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        getSystemService(android.hardware.display.DisplayManager::class.java).unregisterDisplayListener(display)
        closeCc()
        LockOverlay.hide(this)
        main.removeCallbacks(tick)
        try { unregisterReceiver(events) } catch (_: Exception) {}
        bar?.let { getSystemService(WindowManager::class.java).removeView(it) }
        bar = null
        super.onDestroy()
    }

    companion object {
        @Volatile var instance: BarService? = null
        @Volatile var allowShadeUntil = 0L
        /** Last time the keyguard was seen up (or the screen woke, or it was just dismissed). */
        @Volatile var lockedAt = 0L
        /** Last finger down on our bar: the only thing that may open the panel in an app. */
        @Volatile var topTouchAt = 0L
        /** After the keyguard was last seen, its window fades out looking like a shade. */
        const val UNLOCK_GRACE = 2500L
        var ccOpen = false
            set(v) { field = v; instance?.update() }
    }

    /** time · day on the left, network + battery capsule on the right, camera gap in the middle. */
    @SuppressLint("ViewConstructor")
    private inner class Bar(c: Context, private val h: Int) : View(c) {
        var bg = 0; var fgc = 0; var accent = 0; var muted = 0
        var level = 0; var charging = false
        var showDay = true; var showNet = true; var showPct = true
        var sims: List<Sim> = emptyList(); var wifi = false; var ims: Set<String> = emptySet()
        private val d = resources.displayMetrics.density
        private val mono = Typeface.createFromAsset(c.assets, "flutter_assets/assets/fonts/JetBrainsMonoNerdFont-Regular.ttf")
        private val bold = Typeface.createFromAsset(c.assets, "flutter_assets/assets/fonts/JetBrainsMonoNerdFont-Bold.ttf")
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply { hinting = Paint.HINTING_OFF }
        private val ts = Store.textScale(c)
        var time = SimpleDateFormat("HH:mm", Locale.getDefault())
        private val day = SimpleDateFormat("EEE d", Locale.US)
        private val r = RectF()
        private var downY = 0f
        private var fired = false
        private var lastY = 0f
        private var vt: android.view.VelocityTracker? = null

        /** Right edge of the camera punch hole plus a 12dp margin: the
         *  right cluster never grows past it. */
        private val holeEdge: Float by lazy {
            val wm = context.getSystemService(android.view.WindowManager::class.java)
            val rects = try { wm.currentWindowMetrics.windowInsets.displayCutout?.boundingRects } catch (_: Exception) { null }
            val r = rects?.firstOrNull { it.top < h }
            if (r != null) r.right + 12 * d else width / 2f + 40 * d
        }

        /** Content width of the right capsule, mirroring onDraw's layout. */
        private fun capsuleWidth(): Float {
            var w = 0f
            if (showNet) {
                p.typeface = bold
                for (tag in ims) { p.textSize = 7.5f * ts * d; w += p.measureText(tag) + 12 * d }
                for (sim in sims) {
                    if (sim.data && !wifi && sim.type.isNotEmpty()) { p.textSize = 8.5f * ts * d; w += p.measureText(sim.type) + 3 * d }
                    w += 16 * d + 5 * d
                }
                if (wifi) w += 12 * d
                w += 17 * d
            }
            w += 17.3f * d
            if (showPct) { p.textSize = 10f * ts * d; w += 4 * d + p.measureText("$level") }
            return w
        }

        override fun onDraw(cv: Canvas) {
            cv.drawColor(bg)
            val base = h * 0.66f
            val now = Date()
            p.textSize = 14f * ts * d
            p.typeface = bold
            p.color = fgc
            val left = 18 * d
            val t = time.format(now)
            cv.drawText(t, left, base, p)
            var x = left + p.measureText(t) + 8 * d
            if (showDay) {
            p.color = accent
            cv.drawRect(x, base - 5.5f * d, x + 3 * d, base - 2.5f * d, p)
            x += 11 * d
            p.typeface = mono
            p.textSize = 11f * ts * d
            p.color = (fgc and 0x00FFFFFF) or 0xB3000000.toInt()
            cv.drawText(day.format(now).uppercase(Locale.US), x, base, p)
            x += p.measureText(day.format(now)) + 10 * d
            }

            // right capsule, drawn exactly like the home bar's: pill, ims tags, sim
            // bars, wifi, divider, battery. Too wide for the space beside the
            // camera hole? shrink it, never clip (the home bar's FittedBox).
            val pad = 10 * d
            val items = capsuleWidth()
            val avail = width - 18 * d - holeEdge
            val k = if (items + 2 * pad > avail) avail / (items + 2 * pad) else 1f
            val right = width - 18 * d
            val cy = h * 0.5f
            cv.save()
            cv.scale(k, k, right, cy)
            val pillL = right - items - 2 * pad
            val ph = 22 * d
            r.set(pillL, cy - ph / 2, right, cy + ph / 2)
            p.style = Paint.Style.FILL
            p.color = (bg and 0x00FFFFFF) or 0x73000000
            cv.drawRoundRect(r, ph / 2, ph / 2, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1 * d
            p.color = (fgc and 0x00FFFFFF) or 0x1A000000
            cv.drawRoundRect(r, ph / 2, ph / 2, p)
            p.style = Paint.Style.FILL
            x = pillL + pad
            val by = cy + 4 * d // baseline of the bars
            if (showNet) {
                for (tag in ims.sorted()) {
                    p.typeface = bold; p.textSize = 7.5f * ts * d; p.color = muted
                    val tw = p.measureText(tag)
                    r.set(x, cy - 6 * d, x + tw + 6 * d, cy + 6 * d)
                    p.style = Paint.Style.STROKE; p.strokeWidth = 1 * d
                    p.color = (muted and 0x00FFFFFF) or 0xB3000000.toInt()
                    cv.drawRoundRect(r, 2 * d, 2 * d, p)
                    p.style = Paint.Style.FILL; p.color = muted
                    cv.drawText(tag, x + 3 * d, cy + 2.7f * d, p)
                    x += tw + 6 * d + 6 * d
                }
                for (sim in sims) {
                    if (sim.data && !wifi && sim.type.isNotEmpty()) {
                        p.typeface = bold; p.textSize = 8.5f * ts * d; p.color = fgc
                        cv.drawText(sim.type, x, by - 4 * d, p)
                        x += p.measureText(sim.type) + 3 * d
                    }
                    for (i in 0 until 4) {
                        p.color = if (i < sim.level) fgc else (muted and 0x00FFFFFF) or 0x4D000000
                        cv.drawRect(x, by - (4 + i * 2) * d, x + 2.5f * d, by, p)
                        x += 4 * d
                    }
                    x += 5 * d
                }
                if (wifi) {
                    p.color = fgc
                    val wx = x + 6 * d; val wy = by
                    p.style = Paint.Style.STROKE; p.strokeWidth = 1.4f * d
                    for (n in 1..3) {
                        val rr = n * 3f * d
                        r.set(wx - rr, wy - rr, wx + rr, wy + rr)
                        cv.drawArc(r, 225f, 90f, false, p)
                    }
                    p.style = Paint.Style.FILL
                    cv.drawCircle(wx, wy - 0.5f * d, 1.2f * d, p)
                    x += 12 * d
                }
                p.color = (fgc and 0x00FFFFFF) or 0x33000000
                cv.drawRect(x + 8 * d, cy - 5 * d, x + 9 * d, cy + 5 * d, p)
                x += 17 * d
            }
            // battery glyph: 20x10 outlined body, fill to level, 1.5x4 nub
            val warn = level <= 15 && !charging
            val bc = if (warn) 0xFFFFB4AB.toInt() else fgc
            p.style = Paint.Style.STROKE; p.strokeWidth = 1 * d
            p.color = (bc and 0x00FFFFFF) or 0xB3000000.toInt()
            r.set(x, cy - 4 * d, x + 16 * d, cy + 4 * d)
            cv.drawRoundRect(r, 2 * d, 2 * d, p)
            p.style = Paint.Style.FILL
            cv.drawRect(x + 16 * d, cy - 1.5f * d, x + 17.3f * d, cy + 1.5f * d, p)
            p.color = if (charging) accent else bc
            r.set(x + 1.8f * d, cy - 2.2f * d, x + 1.8f * d + 12.4f * d * (level.coerceIn(5, 100) / 100f), cy + 3 * d)
            cv.drawRoundRect(r, 1 * d, 1 * d, p)
            x += 17.3f * d
            if (showPct) {
                p.typeface = bold; p.textSize = 10f * ts * d; p.color = fgc
                cv.drawText("$level", x + 4 * d, cy + 3.4f * d, p)
            }
            cv.restore()
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                // the panel follows the finger from the first pixel, like the stock shade
                MotionEvent.ACTION_DOWN -> {
                    downY = e.rawY; lastY = e.rawY; fired = false
                    topTouchAt = System.currentTimeMillis()
                    // touches from waking or unlocking (double-tap to wake, the
                    // keyguard handing over) are not the user reaching for the bar
                    val locked = getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
                    if (locked || System.currentTimeMillis() - lockedAt < UNLOCK_GRACE) fired = true
                    vt?.recycle(); vt = android.view.VelocityTracker.obtain().also { it.addMovement(e) }
                }
                MotionEvent.ACTION_MOVE -> {
                    vt?.addMovement(e)
                    if (!fired && e.rawY - downY > 6 * d) { fired = true; openCc(follow = true) }
                    if (fired) RyokuApp.ccChannel?.invokeMethod("ccDrag", ((e.rawY - lastY) / d).toDouble())
                    lastY = e.rawY
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    vt?.addMovement(e); vt?.computeCurrentVelocity(1000)
                    val v = (vt?.yVelocity ?: 0f) / d
                    vt?.recycle(); vt = null
                    // a tap opens it fully; a touch the system cancelled is no tap
                    if (!fired) { if (e.actionMasked == MotionEvent.ACTION_UP) openCc() }
                    else if (cc.showing) RyokuApp.ccChannel?.invokeMethod("ccDragEnd", v.toDouble())
                    fired = true
                }
            }
            return true
        }
    }
}

private object Store {
    /** The app's text size setting (flutter.cfg json), so the bar matches the home bar. */
    fun textScale(c: Context): Float = try {
        val j = c.getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE).getString("flutter.cfg", null)
        org.json.JSONObject(j ?: "{}").optDouble("textScale", 0.9).toFloat()
    } catch (_: Exception) { 0.9f }
}
