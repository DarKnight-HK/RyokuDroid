package dev.hex.strata

import dev.hex.strata.ui.Look

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.floor

enum class ColorMode { wallpaper, ryoku, custom }

enum class ClockStyle { inline, stacked, bubble, outline, analog, duo, minimal, glass, frost, side, orbit }

/** Clock colour: auto (two-tone from the palette), or one flat palette colour. */
enum class ClockTint { auto, light, accent, gold }

/** Date under the clock. */
enum class DateFmt { none, short, long, numeric, kanji }

/** App icon outline: the system's own, or one cut from the adaptive layers. */
enum class IconShape { system, circle, squircle, rounded, square }

/** App icon colours: as made, tinted to the palette, Android-13 themed, or grey. */
enum class IconStyle { original, tinted, themed, grey }

/** The launcher's built-in themes, each one tap in Settings → Theme. */
enum class UiTheme { strata, ryoku, mono, pop }

/** What plays when a charger goes in: ring (ColorOS-like), bubbles (HyperOS-like), liquid (OriginOS-like), edge (light, Strata's own). */
enum class ChargeAnim { off, ring, bubbles, liquid, edge }

/** Lock screen widgets, drawn top-to-bottom in the user's order. */
val lockWidgetIds = listOf("seal", "clock", "date", "battery", "text", "alarm", "calendar", "progress", "hint")

/** Home screen widgets (first page), each placed freely. */
val homeWidgetIds = listOf("clock", "date", "battery", "text", "alarm", "calendar", "progress", "seal")

/** A point or size as screen fractions. */
data class Frac(val x: Double, val y: Double)

/** A screen size in px, for mapping fractions onto the wallpaper as drawn. */
/** Screen size in dp: the overscan formula in [Cfg.cells] counts in dp, as the scene does. */
data class Screen(val w: Double, val h: Double)

/**
 * Every knob in one immutable object, persisted as one JSON string (the same
 * shape the Flutter build writes, so settings can be carried across).
 *
 * Style maps (lockStyle, homeStyle, iconOverrides) are id → (key → value),
 * with values Double, Boolean or String.
 */
data class Cfg(
    val wall: String? = null, // null = bundled wallpaper
    val subject: String? = null, // depth cutout PNG; null = bundled (only with bundled wall)
    val depth: Boolean = true,
    val parallax: Double = 0.6, // 0 = sensor off entirely
    val colorMode: ColorMode = ColorMode.wallpaper,
    val seed: Int = 0xFFFFB782.toInt(),
    val pal: Pal = Pal.ryoku, // resolved palette, cached so the lock never recomputes
    val clockStyle: ClockStyle = ClockStyle.inline,
    val clockScale: Double = 1.0,
    val clockY: Double = 0.115,
    val lockClockY: Double = 0.115, // the lock places its clock on its own
    val mark: String = "力",
    val iconTint: Double = 1.0,
    val lock: Boolean = false,
    val lockWidgets: List<String> = listOf("seal", "clock", "date", "battery", "hint"),
    val lockText: String = "さらば、全ての",
    val lockStyle: Map<String, Map<String, Any>> = emptyMap(),
    val lockClockStyle: ClockStyle = ClockStyle.inline,
    val lockDepth: Boolean = true,
    val dockLabels: Boolean = false,
    val subjectRows: List<Double> = emptyList(), // subject coverage on the 40×10 grid (+ aspect)
    val wallLum: List<Double> = emptyList(), // wallpaper brightness on the same grid (+ aspect)
    val blur: String? = null, // pre-blurred wallpaper for panel backdrops; null = bundled
    val clockTint: ClockTint = ClockTint.auto,
    val clockGlow: Boolean = true, // soft shadow + accent glow behind the digits
    val widgetDepth: Boolean = false, // lock widgets also sit behind the subject
    val textScale: Double = 0.9, // whole-app text size
    val barDay: Boolean = true, // status bar: weekday
    val barNet: Boolean = true, // status bar: network cluster
    val barPct: Boolean = true, // status bar: battery number
    val barSolid: Boolean = false, // home status bar on a solid strip instead of a fade
    val chargeAnim: ChargeAnim = ChargeAnim.liquid,
    val tapLock: Boolean = true, // double tap empty home space to lock
    val wallX: Double = 0.0, // crop focus, -1..1
    val wallY: Double = 0.0,
    val wallZoom: Double = 1.0, // crop zoom, 1 = just covers
    val hour24: Boolean = true,
    val dateFmt: DateFmt = DateFmt.none, // date line under the clock, home and lock
    val homeWidgets: List<String> = listOf("clock"),
    val homeStyle: Map<String, Map<String, Any>> = emptyMap(),
    val theme: UiTheme = UiTheme.strata,
    val iconShape: IconShape = IconShape.system,
    val iconStyle: IconStyle = IconStyle.original,
    val iconScale: Double = 1.0, // 0.8 … 1.25, on every app icon
    /** Per app (package): label = rename, image = path of a picked picture. */
    val iconOverrides: Map<String, Map<String, Any>> = emptyMap(),
    /** Colour of themed and tinted icons: accent, second, soft, or #rrggbb. */
    val iconColor: String = "accent",
    // the app drawer's layout (Settings → App drawer)
    val drawerGrid: Boolean = false, // a grid of icons, else a list with names
    val drawerColumns: Int = 4, // grid: 4 or 5
    val drawerLabels: Boolean = true, // grid: names under icons
    val drawerTabs: Boolean = true, // category tabs
    val drawerFrequent: Boolean = true, // the frequent apps row on top
    val drawerLetters: Boolean = true, // the A–Z strip
) {
    val look: Look get() = Look.of(theme)
    val bundled: Boolean get() = wall == null

    fun iconInk(p: Pal): Int = when (iconColor) {
        "accent" -> p.primary
        "second" -> p.gold
        "soft" -> lerpColor(p.fg, p.primary, 0.35)
        else -> iconColor.removePrefix("#").toLongOrNull(16)?.let { (0xFF000000 or it).toInt() } ?: p.primary
    }

    fun iconLabel(pkg: String) = iconOverrides[pkg]?.get("label") as? String
    fun iconImage(pkg: String) = iconOverrides[pkg]?.get("image") as? String

    /** Set (or with null, clear) one part of an app's override. */
    fun withIconOverride(pkg: String, key: String, value: String?): Cfg {
        val o = (iconOverrides[pkg] ?: emptyMap()).toMutableMap()
        if (value.isNullOrEmpty()) o.remove(key) else o[key] = value
        val m = iconOverrides.toMutableMap()
        if (o.isEmpty()) m.remove(pkg) else m[pkg] = o
        return copy(iconOverrides = m)
    }

    /**
     * One tap in Settings → Theme: the interface look plus a matching set of
     * clocks, icons and colours. Wallpaper and widget placement stay the user's.
     */
    fun withTheme(t: UiTheme): Cfg {
        // the decorative pieces go, and the date widget too: these clocks carry the date
        fun clean(w: List<String>) = w.filter { it != "seal" && it != "hint" && it != "date" }
        fun withAll(w: List<String>, add: List<String>) = w + add.filter { it !in w }
        val c = when (t) {
            UiTheme.strata -> copy(
                iconTint = 0.0, iconStyle = IconStyle.original, iconShape = IconShape.system,
                dockLabels = false, colorMode = ColorMode.wallpaper,
                clockStyle = ClockStyle.glass, lockClockStyle = ClockStyle.glass,
                clockTint = ClockTint.auto, dateFmt = DateFmt.short, lockWidgets = clean(lockWidgets),
            )
            UiTheme.ryoku -> copy(
                iconTint = 1.0, iconStyle = IconStyle.tinted, iconShape = IconShape.system,
                dockLabels = false, colorMode = ColorMode.wallpaper,
                clockStyle = ClockStyle.outline, lockClockStyle = ClockStyle.inline,
                clockTint = ClockTint.auto, dateFmt = DateFmt.none,
                lockWidgets = withAll(lockWidgets.ifEmpty { listOf("clock") }, listOf("seal", "date", "hint")),
            )
            UiTheme.mono -> copy(
                iconTint = 1.0, iconStyle = IconStyle.themed, iconShape = IconShape.circle,
                dockLabels = false, colorMode = ColorMode.custom, seed = 0xFF8E8E8E.toInt(),
                clockStyle = ClockStyle.minimal, lockClockStyle = ClockStyle.glass,
                clockTint = ClockTint.light, dateFmt = DateFmt.short, lockWidgets = clean(lockWidgets),
            )
            UiTheme.pop -> copy(
                iconTint = 0.0, iconStyle = IconStyle.original, iconShape = IconShape.squircle,
                dockLabels = true, colorMode = ColorMode.wallpaper,
                clockStyle = ClockStyle.bubble, lockClockStyle = ClockStyle.bubble,
                clockTint = ClockTint.accent, dateFmt = DateFmt.short, lockWidgets = clean(lockWidgets),
            )
        }
        val weight = if (t == UiTheme.mono) 220.0 else 300.0
        return c.copy(theme = t).withStyle("clock", "wght", weight).withStyle("clock", "wght", weight, home = true)
    }

    // ---- widget styles ----

    fun styles(home: Boolean = false) = if (home) homeStyle else lockStyle
    private fun st(id: String, home: Boolean) = styles(home)[id]
    private fun num(id: String, k: String, home: Boolean) = (st(id, home)?.get(k) as? Number)?.toDouble()

    fun wScale(id: String, home: Boolean = false) = num(id, "s", home) ?: 1.0

    /** Width and height stretch on top of the size, kept inside the handles' limits. */
    fun wStretch(id: String, home: Boolean = false): Frac {
        val sx = (num(id, "sx", home) ?: 1.0).coerceIn(0.6, 2.2)
        val sy = (num(id, "sy", home) ?: 1.0).coerceIn(0.6, 2.2)
        return Frac(sx, sy.coerceIn(sx * 0.75, sx * 1.6).coerceIn(0.6, 2.2))
    }

    fun withStretch(id: String, s: Frac, home: Boolean = false) =
        withStyle(id, "sx", s.x, home).withStyle(id, "sy", s.y, home)

    fun wCard(id: String, home: Boolean = false) = st(id, home)?.get("card") as? Boolean ?: true
    fun wTint(id: String, home: Boolean = false) = st(id, home)?.get("tint") as? String ?: "auto"

    fun withStyle(id: String, k: String, v: Any, home: Boolean = false): Cfg {
        val m = styles(home).toMutableMap()
        m[id] = (st(id, home) ?: emptyMap()) + (k to v)
        return if (home) copy(homeStyle = m) else copy(lockStyle = m)
    }

    /** Free spot of a widget (centre x, top y). Null = flows under the clock (lock only). */
    fun placeOf(id: String, home: Boolean = false): Frac? {
        val x = num(id, "x", home)
        if (id == "clock") return Frac(x ?: 0.5, if (home) clockY else lockClockY)
        val y = num(id, "y", home)
        return if (x == null || y == null) null else Frac(x, y)
    }

    fun withPlace(id: String, at: Frac, home: Boolean = false): Cfg {
        val c = withStyle(id, "x", at.x, home)
        if (id != "clock") return c.withStyle(id, "y", at.y, home)
        return if (home) c.copy(clockY = at.y) else c.copy(lockClockY = at.y)
    }

    /** Back in line under the clock (lock), forgetting the free spot. */
    fun unplaced(id: String, home: Boolean = false): Cfg {
        val m = styles(home).toMutableMap()
        m[id] = (st(id, home) ?: emptyMap()) - "x" - "y"
        return if (home) copy(homeStyle = m) else copy(lockStyle = m)
    }

    /** Clock stays behind the subject even when that hides part of the digits. */
    fun clockAlwaysBehind(home: Boolean = false) = st("clock", home)?.get("behind") as? Boolean ?: false

    /** Size of the clock as drawn: its own size knob times the widget scale. */
    fun clockSize(home: Boolean = false) = clockScale * wScale("clock", home)

    // ---- wallpaper grids ----

    /**
     * Grid cells (rows r0..r1, cols c0..c1 of 40×10) under a screen box given
     * as fractions, with the wallpaper as drawn: cover-fit at (wallX, wallY),
     * then scaled by overscan × zoom about the centre.
     */
    private fun cells(aspect: Double, y: Double, h: Double, x: Double, w: Double, screen: Screen): IntArray {
        val rows = 40
        val cols = 10
        val sw = screen.w
        val sh = screen.h
        val dh = if (sw / sh > aspect) sw / aspect else sh // displayed image height
        val dw = dh * aspect
        val offX = (sw - dw) * (wallX + 1) / 2
        val offY = (sh - dh) * (wallY + 1) / 2
        val over = 1 + 2 * (22 * parallax + 0.025 * sw + 6) / sw
        val k = over * wallZoom
        fun u(sx: Double) = ((sw / 2 + (sx * sw - sw / 2) / k) - offX) / dw
        fun v(sy: Double) = ((sh / 2 + (sy * sh - sh / 2) / k) - offY) / dh
        val r0 = floor(v(y) * rows).toInt().coerceIn(0, rows - 1)
        val r1 = ceil(v(y + h) * rows).toInt().coerceIn(r0 + 1, rows)
        val c0 = floor(u(x - w / 2) * cols).toInt().coerceIn(0, cols - 1)
        val c1 = ceil(u(x + w / 2) * cols).toInt().coerceIn(c0 + 1, cols)
        return intArrayOf(r0, r1, c0, c1)
    }

    /**
     * How bright the wallpaper is behind a screen box, 0 black … 1 white, or
     * null when not measured yet. Uses the 75th percentile: text has to read
     * over the brightest part it crosses, not the average.
     */
    fun wallLumAt(y: Double, h: Double, x: Double = 0.5, w: Double = 0.7, screen: Screen = Screen(1.0, 2.0)): Double? {
        val g = wallLum
        if (g.size != 401) return null
        val (r0, r1, c0, c1) = cells(g[400], y, h, x, w, screen)
        val v = buildList { for (r in r0 until r1) for (c in c0 until c1) add(g[r * 10 + c]) }.sorted()
        return v[Math.round((v.size - 1) * 0.75).toInt()]
    }

    /** Wallpaper lightness behind a clock's digits and behind its date line. */
    fun clockLum(s: ClockStyle, y: Double, h: Double, x: Double = 0.5, w: Double = 0.7, screen: Screen = Screen(1.0, 2.0)): Pair<Double?, Double?> {
        val band = (h * 0.16).coerceIn(0.015, 0.04)
        return wallLumAt(y, h, x, w, screen) to
            wallLumAt(if (s == ClockStyle.glass) y else y + h - band, band, x, w * 0.7, screen)
    }

    /** Does a line of the date sit under the clock's digits? Glass writes it above. */
    fun dateUnder(s: ClockStyle) = s != ClockStyle.glass && (s == ClockStyle.minimal || dateFmt != DateFmt.none)

    /**
     * True when the subject would hide the clock, or the top of any digit, at
     * top [y] and height [h], centred on [x] with width [w] (screen fractions).
     * Then the clock is drawn in front: depth must never eat a digit.
     */
    fun clockBuried(y: Double, h: Double, x: Double = 0.5, w: Double = 0.7, screen: Screen = Screen(1.0, 2.0), dateBelow: Boolean = false, seeThrough: Boolean = false): Boolean {
        val g = subjectRows
        if (g.size != 401) {
            if (g.isEmpty()) return false
            // older data, until migrated
            val n = g.size
            val a = floor(y * n).toInt().coerceIn(0, n - 1)
            val b = ceil((y + h) * n).toInt().coerceIn(a + 1, n)
            return g.subList(a, b).average() > 0.25
        }
        val cols = 10
        val (r0, r1, c0, c1) = cells(g[400], y, h, x, w, screen)
        // the subject may cover the lower part of the digits: that is the effect;
        // past half way the time stops reading
        val rt = r0 + ceil((r1 - r0) * 0.55).toInt().coerceIn(1, r1 - r0)
        // a date line along the bottom has no top half to spare: it must be clear
        val rb = r1 - ceil((r1 - r0) * 0.22).toInt().coerceIn(1, r1 - r0)
        var sum = 0.0
        // glass digits show the scene through them, so the time still reads with her in front of
        // a good part of it; it only comes forward once she hides most of it
        if (seeThrough) {
            var cov = 0.0
            for (c in c0 until c1) for (r in r0 until r1) cov += g[r * cols + c]
            return cov / ((c1 - c0) * (r1 - r0)).coerceAtLeast(1) > 0.55
        }
        for (c in c0 until c1) {
            var top = 0.0
            var all = 0.0
            var bottom = 0.0
            for (r in r0 until r1) {
                val cell = g[r * cols + c]
                all += cell
                if (r < rt) top += cell
                if (r >= rb) bottom += cell
            }
            if (top / (rt - r0) > 0.35) return true
            // the digits sit mid-box: a column covered past 40% has lost most of its glyph
            if (all / (r1 - r0) > 0.4) return true
            if (dateBelow && bottom / (r1 - rb) > 0.3) return true
            sum += all / (r1 - r0)
        }
        return sum / (c1 - c0) > 0.6
    }

    /** Grid data predates the 40×10 format. */
    val needsDepthGrid get() = subject != null && subjectRows.size != 401
    val needsLum get() = wallLum.size != 401

    // ---- JSON ----

    fun toJson(): JSONObject = JSONObject().apply {
        put("wall", wall ?: JSONObject.NULL)
        put("subject", subject ?: JSONObject.NULL)
        put("depth", depth)
        put("parallax", parallax)
        put("colorMode", colorMode.name)
        put("seed", seed.toUInt().toLong())
        put("pal", pal.toJson())
        put("clockStyle", clockStyle.name)
        put("clockScale", clockScale)
        put("clockY", clockY)
        put("lockClockY", lockClockY)
        put("mark", mark)
        put("iconTint", iconTint)
        put("lock", lock)
        put("lockWidgets", JSONArray(lockWidgets))
        put("lockText", lockText)
        put("lockStyle", nested(lockStyle))
        put("lockClockStyle", lockClockStyle.name)
        put("lockDepth", lockDepth)
        put("dockLabels", dockLabels)
        put("subjectRows", JSONArray(subjectRows))
        put("wallLum", JSONArray(wallLum))
        put("blur", blur ?: JSONObject.NULL)
        put("clockTint", clockTint.name)
        put("clockGlow", clockGlow)
        put("widgetDepth", widgetDepth)
        put("textScale", textScale)
        put("barDay", barDay)
        put("barNet", barNet)
        put("barPct", barPct)
        put("barSolid", barSolid)
        put("chargeAnim", chargeAnim.name)
        put("tapLock", tapLock)
        put("wallX", wallX)
        put("wallY", wallY)
        put("wallZoom", wallZoom)
        put("hour24", hour24)
        put("dateFmt", dateFmt.name)
        put("homeWidgets", JSONArray(homeWidgets))
        put("homeStyle", nested(homeStyle))
        put("theme", theme.name)
        put("iconShape", iconShape.name)
        put("iconStyle", iconStyle.name)
        put("iconScale", iconScale)
        put("iconOverrides", nested(iconOverrides))
        put("iconColor", iconColor)
        put("drawerGrid", drawerGrid)
        put("drawerColumns", drawerColumns)
        put("drawerLabels", drawerLabels)
        put("drawerTabs", drawerTabs)
        put("drawerFrequent", drawerFrequent)
        put("drawerLetters", drawerLetters)
    }

    companion object {
        private val d = Cfg()

        /** Reads what either build wrote; anything missing or malformed falls back to the default. */
        fun fromJson(m: JSONObject): Cfg {
            fun str(k: String) = if (m.isNull(k)) null else m.optString(k)
            fun bool(k: String, fb: Boolean) = (m.opt(k) as? Boolean) ?: fb
            fun dbl(k: String) = (m.opt(k) as? Number)?.toDouble()
            fun strs(k: String) = (m.opt(k) as? JSONArray)?.let { a -> List(a.length()) { a.getString(it) } }
            fun dbls(k: String) = (m.opt(k) as? JSONArray)?.let { a -> List(a.length()) { a.getDouble(it) } } ?: emptyList()
            fun maps(k: String) = (m.opt(k) as? JSONObject)?.let(::unnested) ?: emptyMap()
            // retired clock faces: a saved one carries over to its nearest instead of falling back
            fun <E : Enum<E>> en(k: String, values: Array<E>, fb: E) = values.firstOrNull { it.name == (retired[m.opt(k)] ?: m.opt(k)) } ?: fb
            return Cfg(
                wall = str("wall"),
                subject = str("subject"),
                depth = bool("depth", d.depth),
                parallax = dbl("parallax") ?: d.parallax,
                colorMode = en("colorMode", ColorMode.entries.toTypedArray(), d.colorMode),
                seed = (m.opt("seed") as? Number)?.toLong()?.toInt() ?: d.seed,
                pal = (m.opt("pal") as? JSONObject)?.let { runCatching { Pal.fromJson(it) }.getOrNull() } ?: d.pal,
                clockStyle = en("clockStyle", ClockStyle.entries.toTypedArray(), d.clockStyle),
                clockScale = dbl("clockScale") ?: d.clockScale,
                clockY = dbl("clockY") ?: d.clockY,
                lockClockY = dbl("lockClockY") ?: dbl("clockY") ?: d.lockClockY,
                mark = (m.opt("mark") as? String) ?: d.mark,
                iconTint = dbl("iconTint") ?: d.iconTint,
                lock = bool("lock", d.lock),
                lockWidgets = strs("lockWidgets") ?: d.lockWidgets,
                lockText = (m.opt("lockText") as? String) ?: d.lockText,
                lockStyle = maps("lockStyle"),
                lockClockStyle = en("lockClockStyle", ClockStyle.entries.toTypedArray(), d.lockClockStyle),
                lockDepth = bool("lockDepth", d.lockDepth),
                dockLabels = bool("dockLabels", d.dockLabels),
                subjectRows = dbls("subjectRows"),
                wallLum = dbls("wallLum"),
                blur = str("blur"),
                clockTint = en("clockTint", ClockTint.entries.toTypedArray(), d.clockTint),
                clockGlow = bool("clockGlow", d.clockGlow),
                widgetDepth = bool("widgetDepth", d.widgetDepth),
                textScale = dbl("textScale") ?: d.textScale,
                barDay = bool("barDay", d.barDay),
                barNet = bool("barNet", d.barNet),
                barPct = bool("barPct", d.barPct),
                barSolid = bool("barSolid", d.barSolid),
                chargeAnim = en("chargeAnim", ChargeAnim.entries.toTypedArray(), d.chargeAnim),
                tapLock = bool("tapLock", d.tapLock),
                wallX = dbl("wallX") ?: 0.0,
                wallY = dbl("wallY") ?: 0.0,
                wallZoom = dbl("wallZoom") ?: 1.0,
                hour24 = bool("hour24", d.hour24),
                dateFmt = en("dateFmt", DateFmt.entries.toTypedArray(), d.dateFmt),
                homeWidgets = strs("homeWidgets") ?: d.homeWidgets,
                homeStyle = maps("homeStyle"),
                theme = en("theme", UiTheme.entries.toTypedArray(), d.theme),
                iconShape = en("iconShape", IconShape.entries.toTypedArray(), d.iconShape),
                // before styles existed, a tint amount above 0 meant tinted icons
                iconStyle = IconStyle.entries.firstOrNull { it.name == m.opt("iconStyle") }
                    ?: if ((dbl("iconTint") ?: 0.0) > 0) IconStyle.tinted else IconStyle.original,
                iconScale = dbl("iconScale") ?: d.iconScale,
                iconOverrides = maps("iconOverrides"),
                iconColor = (m.opt("iconColor") as? String) ?: d.iconColor,
                drawerGrid = bool("drawerGrid", d.drawerGrid),
                drawerColumns = (m.opt("drawerColumns") as? Number)?.toInt() ?: d.drawerColumns,
                drawerLabels = bool("drawerLabels", d.drawerLabels),
                drawerTabs = bool("drawerTabs", d.drawerTabs),
                drawerFrequent = bool("drawerFrequent", d.drawerFrequent),
                drawerLetters = bool("drawerLetters", d.drawerLetters),
            )
        }

        private fun nested(m: Map<String, Map<String, Any>>) = JSONObject().apply {
            for ((k, v) in m) put(k, JSONObject(v))
        }

        private fun unnested(o: JSONObject): Map<String, Map<String, Any>> = buildMap {
            for (k in o.keys()) {
                val inner = o.optJSONObject(k) ?: continue
                put(k, buildMap { for (ik in inner.keys()) inner.opt(ik)?.takeIf { it != JSONObject.NULL }?.let { put(ik, if (it is Number && it !is Double) it.toDouble() else it) } })
            }
        }
    }
}

/** Rough clock height in dp, used for occlusion checks and layout. */
/** Clock faces since removed, and the face a saved one becomes. */
private val retired = mapOf("kanji" to "duo", "tall" to "duo", "words" to "minimal")

fun clockHeight(s: ClockStyle, scale: Double, date: DateFmt = DateFmt.none): Double =
    scale * ((if (date == DateFmt.none || s == ClockStyle.minimal) 0.0 else 40.0) + when (s) {
        ClockStyle.stacked -> 200.0
        ClockStyle.inline -> 90.0
        ClockStyle.minimal -> 84.0
        ClockStyle.bubble -> 270.0
        ClockStyle.outline -> 120.0
        ClockStyle.analog -> 220.0
        ClockStyle.duo -> 300.0
        ClockStyle.glass -> 160.0
        ClockStyle.frost -> 170.0
        ClockStyle.side -> 210.0
        ClockStyle.orbit -> 220.0
    })

fun lerpColor(a: Int, b: Int, t: Double): Int {
    fun ch(s: Int) = (((a shr s) and 0xFF) + (((b shr s) and 0xFF) - ((a shr s) and 0xFF)) * t).toInt().coerceIn(0, 255)
    return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}
