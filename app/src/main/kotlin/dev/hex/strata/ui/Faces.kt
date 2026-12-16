package dev.hex.strata.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.hex.strata.Cfg
import dev.hex.strata.Frac
import dev.hex.strata.Pal
import dev.hex.strata.Sys
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.roundToInt

val widgetNames = mapOf(
    "clock" to "Clock", "seal" to "Seal", "date" to "Date", "battery" to "Battery", "text" to "Text",
    "alarm" to "Next alarm", "calendar" to "Calendar", "progress" to "Day & year", "hint" to "Unlock hint",
)

/** Text a "text" widget shows; home and lock each keep their own. */
fun widgetText(c: Cfg, home: Boolean) = c.styles(home)["text"]?.get("t") as? String ?: c.lockText

/** Palette for one widget: its tint replaces fg (and primary for "accent"). */
fun widgetPal(cfg: Cfg, id: String, home: Boolean): Pal {
    val p = cfg.pal
    val light = 0xFFF5F5F5.toInt()
    return when (cfg.wTint(id, home)) {
        "accent" -> p.copy(fg = p.primary)
        "light" -> p.copy(fg = light, primary = light, muted = 0xFFCFCFCF.toInt())
        "gold" -> p.copy(fg = p.gold, primary = p.gold)
        else -> p
    }
}

/** Lays the child out at natural size and scales it, taking up the scaled space. */
fun Modifier.scaled(sx: Float, sy: Float = sx) = if (sx == 1f && sy == 1f) this else layout { m, c ->
    // the room left after stretching, so content that can shrink to fit still does
    val pl = m.measure(if (c.hasBoundedWidth) Constraints(maxWidth = (c.maxWidth / sx).roundToInt().coerceAtLeast(1)) else Constraints())
    layout((pl.width * sx).roundToInt(), (pl.height * sy).roundToInt()) {
        pl.placeWithLayer(0, 0) { scaleX = sx; scaleY = sy; transformOrigin = TransformOrigin(0f, 0f) }
    }
}

/** One widget as drawn, the box exactly its content: card or bare, tint, size. */
@Composable
fun WidgetFace(id: String, cfg: Cfg, home: Boolean, scale: Float? = null, stretch: Frac? = null, lum: Double? = null, dateLum: Double? = null) {
    val st = stretch ?: cfg.wStretch(id, home)
    Box(Modifier.scaled(st.x.toFloat(), st.y.toFloat())) { FaceBody(id, cfg, home, scale, lum, dateLum) }
}

@Composable
private fun FaceBody(id: String, cfg: Cfg, home: Boolean, scale: Float?, lum: Double?, dateLum: Double?) {
    val s = scale ?: cfg.wScale(id, home).toFloat()
    if (id == "clock") {
        val style = if (home) cfg.clockStyle else cfg.lockClockStyle
        BigClock(style, (cfg.clockScale * s).toFloat(), opts = cfg.styles(home)["clock"], lum = lum, dateLum = dateLum)
        return
    }
    val card = cfg.wCard(id, home)
    // a card brings its own dark ground; bare text takes the wallpaper's
    val tp = if (card && id != "seal") widgetPal(cfg, id, home) else widgetPal(cfg, id, home).inkFor(lum)
    CompositionLocalProvider(LocalPal provides tp) {
        Box(Modifier.scaled(s)) {
            if (id == "seal") {
                Seal(34f, tp.primary.c())
                return@Box
            }
            val pad = PaddingValues(horizontal = 12.dp, vertical = if (id == "calendar") 10.dp else 8.dp)
            if (card) Panel(alpha = 0.45f, padding = pad) { Content(id, cfg, home, tp) }
            else Box(Modifier.padding(pad)) { Content(id, cfg, home, tp) }
        }
    }
}

@Composable
private fun Content(id: String, cfg: Cfg, home: Boolean, p: Pal) {
    val look = LocalLook.current
    val now by Sys.now.collectAsState()
    when (id) {
        "date" -> Eyebrow(Sys.dateLine(now), s = 1.2f)
        "battery" -> {
            val b by Sys.battery.collectAsState()
            BatteryMeter(b.level, b.charging, p)
        }
        "text" -> Text(widgetText(cfg, home), style = T.mono(look, 13f, p.fg.c()).copy(textAlign = TextAlign.Center))
        "alarm" -> {
            val a by Sys.alarm.collectAsState()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("󰀠", style = T.digits(14f, p.primary.c()))
                Spacer(Modifier.width(8.dp))
                Text(alarmText(a, cfg.hour24), style = T.mono(look, 13f, p.fg.c()))
            }
        }
        "calendar" -> MonthGrid(now, p)
        "progress" -> DayProgress(now, p)
    }
}

private fun alarmText(alarm: Long?, hour24: Boolean): String {
    if (alarm == null) return "no alarm"
    val t = LocalDateTime.ofInstant(Instant.ofEpochMilli(alarm), ZoneId.systemDefault())
    return Sys.weekdayEn[t.dayOfWeek.value - 1].lowercase() + " " + Sys.hhmm(t, hour24) +
        if (hour24) "" else if (t.hour < 12) " am" else " pm"
}

/** The user's mark, in the Jp face. */
@Composable
fun Seal(size: Float = 13f, color: Color? = null) {
    val cfg by dev.hex.strata.Store.cfg.collectAsState()
    Text(cfg.mark, style = T.jp(size, (color ?: LocalPal.current.primary.c()).copy(alpha = 0.9f)))
}

/** Section eyebrow: tick, seal, tracked label (Ryoku); just the words otherwise. */
@Composable
fun Eyebrow(label: String, s: Float = 1f, mark: Boolean = true) {
    val p = LocalPal.current
    val look = LocalLook.current
    if (!look.kanji) {
        Text(label.uppercase(), style = T.eyebrow(look, p.fg.c().copy(alpha = 0.8f), s * 1.1f))
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size((20 * s).dp, (1.5f * s).dp).background(p.primary.c()))
        Spacer(Modifier.width((9 * s).dp))
        if (mark) {
            Seal(13 * s)
            Spacer(Modifier.width((9 * s).dp))
        }
        Text(label.uppercase(), style = T.eyebrow(look, p.muted.c(), s))
    }
}

@Composable
fun BatteryMeter(level: Int, charging: Boolean, p: Pal) {
    val c = (if (level <= 15 && !charging) p.urgent else if (charging) p.gold else p.fg).c()
    val lit = ceil(level / 10.0).toInt()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (charging) "󱐋" else "󰁹", style = T.digits(12f, c))
        Spacer(Modifier.width(6.dp))
        for (i in 0 until 10) Box(Modifier.padding(end = 1.5.dp).size(3.dp, 9.dp).background(if (i < lit) c else p.muted.c().copy(alpha = 0.25f)))
        Spacer(Modifier.width(5.dp))
        Text("$level%", style = T.mono(LocalLook.current, 10f, c, FontWeight.Bold, 1f))
    }
}

/** This month, Monday first, today filled. */
@Composable
fun MonthGrid(now: LocalDateTime, p: Pal) {
    val look = LocalLook.current
    val first = now.toLocalDate().withDayOfMonth(1)
    val days = first.lengthOfMonth()
    val lead = first.dayOfWeek.value - 1
    @Composable
    fun cell(t: String, today: Boolean = false, c: Color? = null) = Box(
        Modifier.size(24.dp, 22.dp).then(if (today) Modifier.background(p.primary.c(), RoundedCornerShape(6.dp)) else Modifier),
        contentAlignment = Alignment.Center,
    ) { Text(t, style = T.mono(look, 11f, if (today) p.bg.c() else c ?: p.fg.c(), if (today) FontWeight.Bold else FontWeight.Normal)) }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(Sys.monthsEn[now.monthValue - 1], style = T.eyebrow(look, p.primary.c()))
        Spacer(Modifier.height(4.dp))
        Row { for (d in "MTWTFSS") cell(d.toString(), c = p.muted.c()) }
        var r = 0
        while (r * 7 < lead + days) {
            Row {
                for (k in 0 until 7) {
                    val d = r * 7 + k - lead + 1
                    if (d < 1 || d > days) cell("") else cell("$d", today = d == now.dayOfMonth)
                }
            }
            r++
        }
    }
}

/** How much of today and of this year is gone, as two thin bars. */
@Composable
fun DayProgress(now: LocalDateTime, p: Pal) {
    val look = LocalLook.current
    val day = (now.hour * 60 + now.minute) / 1440f
    val y0 = now.toLocalDate().withDayOfYear(1).atStartOfDay()
    val year = ChronoUnit.MINUTES.between(y0, now).toFloat() / ChronoUnit.MINUTES.between(y0, y0.plusYears(1))
    @Composable
    fun bar(label: String, v: Float) = Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = T.eyebrow(look, p.muted.c(), 0.8f), modifier = Modifier.width(40.dp))
        Box(Modifier.size(120.dp, 5.dp).background(p.muted.c().copy(alpha = 0.25f), RoundedCornerShape(3.dp))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(v).background(p.primary.c(), RoundedCornerShape(3.dp)))
        }
        Spacer(Modifier.width(8.dp))
        Text("${(v * 100).roundToInt()}%", style = T.mono(look, 11f, p.fg.c()))
    }
    Column { bar("DAY", day); bar("YEAR", year) }
}

/** Places each child by a screen fraction: centred on x, top at y, kept on screen. */
@Composable
fun PlacedAt(at: Frac, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier.fillMaxSize()) { ms, c ->
        val pl = ms.first().measure(Constraints(maxWidth = c.maxWidth))
        layout(c.maxWidth, c.maxHeight) {
            val x = (at.x * c.maxWidth - pl.width / 2.0).roundToInt().coerceIn(0, (c.maxWidth - pl.width).coerceAtLeast(0))
            pl.place(x, (at.y * c.maxHeight).roundToInt())
        }
    }
}
