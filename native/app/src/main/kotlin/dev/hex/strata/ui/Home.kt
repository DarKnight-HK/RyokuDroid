package dev.hex.strata.ui

import android.graphics.Rect
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hex.strata.App
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** First native screen: the app drawer, opened with system launch animations. */
@Composable
fun Home(load: () -> List<App>, open: (App, Rect) -> Unit) {
    var apps by remember { mutableStateOf(emptyList<App>()) }
    LaunchedEffect(Unit) { apps = withContext(Dispatchers.Default) { load() } }

    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        modifier = Modifier.fillMaxSize().systemBarsPadding().padding(12.dp),
    ) {
        items(apps, key = { it.pkg + "/" + it.cls }) { app ->
            var bounds by remember { mutableStateOf(Rect()) }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .padding(vertical = 10.dp)
                    .onGloballyPositioned {
                        val b = it.boundsInWindow()
                        bounds = Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt())
                    }
                    .clickable { open(app, bounds) },
            ) {
                Image(app.icon.asImageBitmap(), app.label, Modifier.size(48.dp))
                Text(
                    app.label, style = T.mono(LocalLook.current, 12f, LocalPal.current.fg.c()),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}
