package dev.hex.strata.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.hex.strata.Cfg
import dev.hex.strata.Pal
import dev.hex.strata.R as Res
import dev.hex.strata.Store
import dev.hex.strata.UiTheme

/** How interface text and decoration are drawn under a theme. */
data class Look(
    val name: String,
    val mono: Boolean, // interface text in the monospace face (else the system sans)
    val kanji: Boolean, // decorative kanji marks beside labels and controls
    val round: Dp, // corner radius of panels and controls
) {
    companion object {
        val strata = Look("Strata", mono = false, kanji = false, round = 18.dp)
        val ryoku = Look("Ryoku", mono = true, kanji = true, round = 8.dp)
        val mono_ = Look("Mono", mono = false, kanji = false, round = 12.dp)
        val pop = Look("Pop", mono = false, kanji = false, round = 24.dp)

        fun of(t: UiTheme) = when (t) {
            UiTheme.strata -> strata
            UiTheme.ryoku -> ryoku
            UiTheme.mono -> mono_
            UiTheme.pop -> pop
        }
    }
}

object Fonts {
    val mono = FontFamily(
        Font(Res.font.mono_regular, FontWeight.Normal),
        Font(Res.font.mono_bold, FontWeight.Bold),
    )
    val jp = FontFamily(Font(Res.font.jp))
    val bubble = FontFamily(Font(Res.font.bubble))
    val tall = FontFamily(Font(Res.font.tall))
}

fun Int.c() = Color(this)

/** The live palette and look, for every composable under [StrataTheme]. */
val LocalPal = staticCompositionLocalOf { Pal.ryoku }
val LocalLook = staticCompositionLocalOf { Look.strata }

/**
 * Root of every window (home, lock, panels): the palette, look and app text
 * size come from the store and update in place when the settings change.
 */
@Composable
fun StrataTheme(content: @Composable () -> Unit) {
    val cfg: Cfg by Store.cfg.collectAsState()
    val d = LocalDensity.current
    CompositionLocalProvider(
        LocalPal provides cfg.pal,
        LocalLook provides cfg.look,
        LocalDensity provides Density(d.density, d.fontScale * cfg.textScale.toFloat()),
        content = content,
    )
}

/** Structural tokens and text styles; the look decides the interface face. */
object T {
    const val selectedFill = 0.18f
    fun radius(l: Look) = if (l.mono) 8.dp else 14.dp

    /** Interface text: mono for Ryoku, else the system sans a touch larger with less tracking. */
    fun mono(l: Look, size: Float, color: Color, w: FontWeight = FontWeight.Normal, track: Float = 0f) =
        if (l.mono) digits(size, color, w, track)
        else TextStyle(fontFamily = FontFamily.SansSerif, fontSize = (size * 1.06f).sp, color = color, fontWeight = w, letterSpacing = (track * 0.3f).sp)

    /** The monospace face whatever the look: digits that must keep their width. */
    fun digits(size: Float, color: Color, w: FontWeight = FontWeight.Normal, track: Float = 0f) =
        TextStyle(fontFamily = Fonts.mono, fontSize = size.sp, color = color, fontWeight = w, letterSpacing = track.sp)

    /** Small section label (callers upper-case it). */
    fun eyebrow(l: Look, color: Color, s: Float = 1f) =
        if (l.mono) digits(9.5f * s, color, FontWeight.Bold, 2.6f * s)
        else TextStyle(fontFamily = FontFamily.SansSerif, fontSize = (10.5f * s).sp, color = color, fontWeight = FontWeight.SemiBold, letterSpacing = (0.9f * s).sp)

    /** System sans for body text where readability beats the mono look. */
    fun sans(size: Float, color: Color, w: FontWeight = FontWeight.Normal) =
        TextStyle(fontFamily = FontFamily.SansSerif, fontSize = size.sp, color = color, fontWeight = w, lineHeight = 1.25.em)

    fun jp(size: Float, color: Color) =
        TextStyle(fontFamily = Fonts.jp, fontSize = size.sp, color = color, lineHeight = 1.em)

    /** The small text under a control. */
    fun caption(l: Look, color: Color, s: Float = 1f) =
        if (l.mono) eyebrow(l, color, s) else sans(11.5f * s, color, FontWeight.Medium).copy(lineHeight = 1.1.em)

    private val words = mapOf(
        "wifi" to "Wi-Fi", "bt" to "Bluetooth", "dnd" to "Do not disturb", "shot" to "Screenshot",
        "saver" to "Battery saver", "night" to "Night light", "song" to "Song search", "record" to "Screen record",
    )

    /** A short control label: capitals under Ryoku, written out properly otherwise ("wifi" → "Wi-Fi"). */
    fun label(l: Look, s: String) =
        if (l.mono) s.uppercase() else words[s] ?: s.replaceFirstChar { it.uppercase() }

    /** A decorative kanji under Ryoku, its plain-language stand-in otherwise. */
    fun k(l: Look, kanji: String, plain: String) = if (l.kanji) kanji else plain
}

/** What each decorative kanji means, as an icon, for every look but Ryoku's. */
val kanjiIcons: Map<String, ImageVector> = mapOf(
    "件" to Icons.Outlined.Widgets,
    "壁" to Icons.Rounded.Wallpaper,
    "切" to Icons.Rounded.Crop,
    "錠" to Icons.Outlined.Lock,
    "設" to Icons.Outlined.Settings,
    "完" to Icons.Rounded.Check,
    "戻" to Icons.Rounded.RestartAlt,
    "消" to Icons.Rounded.Close,
    "力" to Icons.Outlined.PushPin,
    "外" to Icons.Outlined.RemoveCircleOutline,
    "隠" to Icons.Outlined.VisibilityOff,
    "情" to Icons.Outlined.Info,
    "除" to Icons.Outlined.Delete,
    "選" to Icons.Outlined.PhotoLibrary,
    "層" to Icons.Outlined.Layers,
    "帯" to Icons.Rounded.SpaceBar,
    "鍵" to Icons.Rounded.Key,
    "見" to Icons.Outlined.Visibility,
    "探" to Icons.Rounded.Search,
    "検索" to Icons.Rounded.Search,
    "数" to Icons.Outlined.Pin,
    "字" to Icons.Rounded.Password,
    "紋" to Icons.Rounded.Pattern,
    "全" to Icons.Rounded.Apps,
    "話" to Icons.Outlined.Forum,
    "映" to Icons.Outlined.PlayCircleOutline,
    "遊" to Icons.Outlined.SportsEsports,
    "具" to Icons.Outlined.Handyman,
    "他" to Icons.Rounded.MoreHoriz,
    "通知" to Icons.Outlined.NotificationsNone,
    "絵" to Icons.Outlined.Edit,
)

/** A decorative mark: the kanji under the Ryoku look, its icon under the others. */
@Composable
fun Mark(glyph: String, color: Color, size: Float = 16f, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val icon = kanjiIcons[glyph]
    if (look.kanji || icon == null) Text(glyph, style = T.jp(size, color), modifier = modifier)
    else Icon(icon, contentDescription = glyph, tint = color, modifier = modifier.size((size * 1.25f).dp))
}
