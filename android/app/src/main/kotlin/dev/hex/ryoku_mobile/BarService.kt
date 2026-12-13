package dev.hex.ryoku_mobile

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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

    private val tick = object : Runnable {
        override fun run() {
            refreshNet()
            main.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000)
        }
    }

    private val events = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> main.removeCallbacks(tick)
                Intent.ACTION_SCREEN_ON -> { main.removeCallbacks(tick); tick.run() }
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

    override fun onServiceConnected() {
        instance = this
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
            addAction(Intent.ACTION_BATTERY_CHANGED)
            @Suppress("DEPRECATION") addAction(android.net.ConnectivityManager.CONNECTIVITY_ACTION)
            addAction("android.intent.action.SIG_STR")
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
        })
        tick.run()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (e.packageName == "com.android.systemui" && shadeOpen()) {
            // the stock shade got pulled from the very top edge: swap in ours,
            // unless the user asked for the system shade from the control center
            if (System.currentTimeMillis() > allowShadeUntil) {
                performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
                main.removeCallbacks(swap)
                main.postDelayed(swap, 220) // after the shade has collapsed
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
        if (pkg == fg) return
        fg = pkg
        loadPalette() // wallpaper may have changed the colours
        update()
    }

    private val rect = android.graphics.Rect()
    private val swap = Runnable { openCc() }

    /** Shade expanded = a SystemUI window covering most of the screen. */
    private fun shadeOpen(): Boolean = try {
        // the pattern/PIN bouncer is a tall SystemUI window too: never touch it
        if (getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) return false
        val full = resources.displayMetrics.heightPixels * 0.6
        windows.any { w ->
            w.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM &&
                w.getBoundsInScreen(rect).let { rect.height() > full }
        }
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
        b.visibility = if (show) View.VISIBLE else View.INVISIBLE
    }

    fun loadPalette() {
        val raw = getSharedPreferences("FlutterSharedPreferences", MODE_PRIVATE).getString("flutter.cfg", null)
        val cfg = try { JSONObject(raw!!) } catch (_: Exception) { null }
        val pal = cfg?.optJSONObject("pal")
        bar?.apply {
            showDay = cfg?.optBoolean("barDay", true) ?: true
            showNet = cfg?.optBoolean("barNet", true) ?: true
            showPct = cfg?.optBoolean("barPct", true) ?: true
            bg = pal?.optLong("bg")?.toInt() ?: 0xFF1D1108.toInt()
            fgc = pal?.optLong("fg")?.toInt() ?: 0xFFF7DECE.toInt()
            accent = pal?.optLong("primary")?.toInt() ?: 0xFFFFB782.toInt()
            muted = pal?.optLong("muted")?.toInt() ?: 0xFFA28D7F.toInt()
            invalidate()
        }
    }

    fun openCc() {
        startActivity(Intent(this, CcActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        ))
    }

    @SuppressLint("DiscouragedApi", "InternalInsetResource")
    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else (32 * resources.displayMetrics.density).toInt()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        main.removeCallbacks(tick)
        try { unregisterReceiver(events) } catch (_: Exception) {}
        bar?.let { getSystemService(WindowManager::class.java).removeView(it) }
        bar = null
        super.onDestroy()
    }

    companion object {
        @Volatile var instance: BarService? = null
        @Volatile var allowShadeUntil = 0L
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
        private val time = SimpleDateFormat("HH:mm", Locale.getDefault())
        private val day = SimpleDateFormat("EEE d", Locale.US)
        private val r = RectF()
        private var downY = 0f
        private var fired = false

        /** Right edge of the camera punch hole plus a 12dp margin: the
         *  right cluster never grows past it. */
        private val holeEdge: Float by lazy {
            val wm = context.getSystemService(android.view.WindowManager::class.java)
            val rects = try { wm.currentWindowMetrics.windowInsets.displayCutout?.boundingRects } catch (_: Exception) { null }
            val r = rects?.firstOrNull { it.top < h }
            if (r != null) r.right + 12 * d else width / 2f + 40 * d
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
            if (showNet) {
            // VoLTE / VoWiFi ride on the left: the right side is full of bars
            val holeLeft = width - holeEdge
            for (tag in ims.sorted()) {
                p.typeface = bold; p.textSize = 8.5f * d; p.color = muted
                val tw3 = p.measureText(tag)
                if (x + tw3 + 6 * d > holeLeft) break
                r.set(x, base - 10 * d, x + tw3 + 6 * d, base + 1 * d)
                p.style = Paint.Style.STROKE; p.strokeWidth = 1f * d
                cv.drawRoundRect(r, 2 * d, 2 * d, p)
                p.style = Paint.Style.FILL
                cv.drawText(tag, x + 3 * d, base - 1.5f * d, p)
                x += tw3 + 12 * d
            }
            }

            // battery: outline glyph + level fill + percentage
            p.typeface = bold
            p.textSize = 11f * ts * d
            val pct = if (showPct) "$level" else ""
            val tw = p.measureText(pct)
            val right = width - 18 * d
            p.color = fgc
            cv.drawText(pct, right - tw, base, p)
            val bw = 19 * d; val bh = 9.5f * d
            val bx = right - tw - 5 * d - bw; val by = base - bh + 0.5f * d
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.3f * d
            p.color = if (level <= 15 && !charging) 0xFFFFB4AB.toInt() else fgc
            r.set(bx, by, bx + bw, by + bh)
            cv.drawRoundRect(r, 3 * d, 3 * d, p)
            p.style = Paint.Style.FILL
            cv.drawRect(bx + bw + 1 * d, by + bh * 0.3f, bx + bw + 3 * d, by + bh * 0.7f, p)
            p.color = if (charging) accent else fgc
            r.set(bx + 2.5f * d, by + 2.5f * d, bx + 2.5f * d + (bw - 5 * d) * level / 100f, by + bh - 2.5f * d)
            cv.drawRect(r, p)

            // network cluster, right to left: wifi, then each SIM's bars with its type
            if (!showNet) return
            var nx = bx - 14 * d
            p.style = Paint.Style.FILL
            if (wifi && nx - 16 * d > holeEdge) {
                p.color = fgc
                val cx = nx - 7 * d; val cy = base - 1 * d
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.6f * d
                for (k in 1..3) {
                    val rr = k * 3.4f * d
                    r.set(cx - rr, cy - rr, cx + rr, cy + rr)
                    cv.drawArc(r, 225f, 90f, false, p)
                }
                p.style = Paint.Style.FILL
                cv.drawCircle(cx, cy - 0.5f * d, 1.4f * d, p)
                nx -= 22 * d
            }
            for (s in sims.reversed()) {
                if (nx - 20 * d < holeEdge) break
                val bw2 = 3 * d; val gap = 1.6f * d
                for (k in 3 downTo 0) {
                    val hh = (k + 1) * 2.6f * d
                    val x0 = nx - (4 - k) * (bw2 + gap)
                    p.color = if (k < s.level) fgc else (muted and 0x00FFFFFF) or 0x55000000
                    cv.drawRect(x0, base - hh, x0 + bw2, base, p)
                }
                nx -= 4 * (bw2 + gap) + 4 * d
                if (s.data && s.type.isNotEmpty() && !wifi) {
                    p.typeface = bold; p.textSize = 9.5f * d; p.color = fgc
                    val tw2 = p.measureText(s.type)
                    if (nx - tw2 < holeEdge) break
                    cv.drawText(s.type, nx - tw2, base - 4 * d, p)
                    nx -= tw2 + 3 * d
                }
                nx -= 6 * d
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downY = e.rawY; fired = false }
                MotionEvent.ACTION_MOVE -> if (!fired && e.rawY - downY > 12 * d) { fired = true; openCc() }
                MotionEvent.ACTION_UP -> if (!fired) { fired = true; openCc() }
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
