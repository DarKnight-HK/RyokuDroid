package dev.hex.strata.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.hex.strata.App
import dev.hex.strata.Store

/** Ryoku card: dim translucent fill, hairline border, and a 1px lit line along the top. */
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    alpha: Float = 0.62f,
    padding: PaddingValues = PaddingValues(12.dp),
    content: @Composable () -> Unit,
) {
    val p = LocalPal.current
    val r = T.radius(LocalLook.current)
    val shape = RoundedCornerShape(r)
    Box(
        modifier
            .background(p.bg.c().copy(alpha = alpha), shape)
            .border(1.dp, p.muted.c().copy(alpha = 0.22f), shape)
            .drawWithContent {
                drawContent()
                val inset = r.toPx()
                drawLine(p.fg.c().copy(alpha = 0.10f), Offset(inset, 0.5f), Offset(size.width - inset, 0.5f), 1f)
            }
            .padding(padding),
    ) { content() }
}

/** Minimal battery: outline cell with a proportional fill, tinted by state. */
@Composable
fun BatteryGlyph(level: Int, charging: Boolean, pal: dev.hex.strata.Pal) {
    val c = (if (level <= 15 && !charging) pal.urgent else if (charging) pal.primary else pal.fg).c()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(20.dp, 10.dp)
                .border(1.dp, c.copy(alpha = 0.7f), RoundedCornerShape(2.5.dp))
                .padding(1.5.dp),
        ) {
            Box(
                Modifier.fillMaxHeight().fillMaxWidth((level / 100f).coerceIn(0.05f, 1f))
                    .background(c, RoundedCornerShape(1.dp)),
            )
        }
        Box(Modifier.size(1.5.dp, 4.dp).background(c.copy(alpha = 0.7f)))
        if (charging) Text("󱐋", style = T.digits(10f, c), modifier = Modifier.padding(start = 3.dp))
    }
}

/**
 * An app's icon. For now the system's own shape at the user's icon size;
 * shapes, tints, themed glyphs and own pictures come with the icon port.
 */
@Composable
fun AppIcon(app: App, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val s = size * Store.cfg.value.iconScale.toFloat()
    Image(app.icon.asImageBitmap(), app.label, modifier.size(s))
}
