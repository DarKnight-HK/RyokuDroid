package dev.hex.strata.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hex.strata.App
import dev.hex.strata.Apps
import dev.hex.strata.Pal
import dev.hex.strata.SecretKind
import dev.hex.strata.Store
import dev.hex.strata.Vault
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.hypot

// ---------------------------------------------------------------- gestures

/**
 * Watches raw pointers for the vault gestures on the Initial pass without
 * consuming anything, so taps, drags and long-presses underneath are untouched.
 */
fun Modifier.vaultGestures(onTrigger: () -> Unit): Modifier = pointerInput(Unit) {
    val taps = ArrayList<Long>()
    var lastTap: Offset? = null
    awaitPointerEventScope {
        while (true) {
            val on = Vault.cfg.value.let { if (it.armed) it.gestures else emptySet() }
            val first = awaitPointerEvent(PointerEventPass.Initial)
            if (on.isEmpty() || first.changes.none { it.pressed && !it.previousPressed }) continue
            val start = HashMap<Long, Offset>()
            val pos = HashMap<Long, Offset>()
            val t0 = System.currentTimeMillis()
            var max = 0
            var fired = false
            fun fire(id: String) { if (!fired && id in on) { fired = true; onTrigger() } }
            fun moved() = start.keys.maxOfOrNull { (pos[it]!! - start[it]!!).getDistance() } ?: 0f
            var ev = first
            while (true) {
                for (c in ev.changes) {
                    if (c.pressed && c.id.value !in start) start[c.id.value] = c.position
                    if (c.id.value in start) pos[c.id.value] = c.position
                }
                val live = ev.changes.count { it.pressed }
                max = maxOf(max, live)
                if (live == 0) break
                // two-finger hold: fires while held
                if (max == 2 && live == 2 && "two_hold" in on && System.currentTimeMillis() - t0 > 650 && moved() < 24) fire("two_hold")
                ev = (if (max == 2 && "two_hold" in on && !fired) withTimeoutOrNull(100) { awaitPointerEvent(PointerEventPass.Initial) } else awaitPointerEvent(PointerEventPass.Initial))
                    ?: ev
            }
            val dur = System.currentTimeMillis() - t0
            val mv = moved()
            when {
                max == 2 -> {
                    val d = start.keys.map { pos[it]!! - start[it]!! }
                    if (d.all { it.y < -90 && abs(it.y) > abs(it.x) }) fire("two_up")
                    if (d.all { it.y > 90 && abs(it.y) > abs(it.x) }) fire("two_down")
                    taps.clear()
                }
                max == 3 && dur < 450 && mv < 30 -> { fire("three_tap"); taps.clear() }
                max == 1 && dur < 250 && mv < 20 -> {
                    val now = System.currentTimeMillis()
                    val at = start.values.first()
                    if (taps.isNotEmpty() && (now - taps.last() > 420 || lastTap == null || (at - lastTap!!).getDistance() > 80)) taps.clear()
                    taps += now; lastTap = at
                    if (taps.size >= 3) { taps.clear(); fire("triple") }
                }
                else -> taps.clear()
            }
        }
    }
}

// ---------------------------------------------------------------- secret entry

/**
 * Full-screen secret prompt. [submit] returns null on success, "" to just
 * clear, or a message to show (shaken in, with a buzz).
 */
@Composable
fun SecretScreen(title: String, kind: SecretKind, hint: String, p: Pal, submit: suspend (String) -> String?) {
    val look = LocalLook.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var entry by remember(title) { mutableStateOf("") }
    var msg by remember(title) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var clearPattern by remember { mutableIntStateOf(0) }
    // a lockout counts down where it's shown
    var wait by remember { mutableIntStateOf(Vault.lockedFor) }
    LaunchedEffect(wait) { if (wait > 0) { delay(1000); wait = Vault.lockedFor; if (wait == 0) msg = null } }

    fun go(s: String) {
        if (busy || s.isEmpty()) return
        busy = true
        scope.launch {
            val r = submit(s)
            if (r == null) return@launch
            if (r.isNotEmpty()) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            msg = r.ifEmpty { null }
            entry = ""
            clearPattern++
            wait = Vault.lockedFor
            busy = false
        }
    }

    Column(
        Modifier.fillMaxSize().background(p.bg.c()).statusBarsPadding().navigationBarsPadding().padding(horizontal = 28.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(40.dp))
        Mark("隠", p.primary.c(), 40f)
        Spacer(Modifier.height(12.dp))
        Text(title.uppercase(), style = T.eyebrow(look, p.fg.c(), 1.3f))
        Spacer(Modifier.height(8.dp))
        Text(
            if (wait > 0) "too many tries · wait ${wait}s" else msg ?: hint,
            style = T.mono(look, 12f, if (msg == null && wait == 0) p.muted.c() else p.urgent.c()),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.weight(1f))
        when (kind) {
            SecretKind.pin -> PinPad(entry, p, { if (entry.length < 16) entry += it }, { entry = entry.dropLast(1) }) { go(entry) }
            SecretKind.password -> {
                val fr = remember { FocusRequester() }
                LaunchedEffect(Unit) { fr.requestFocus() }
                BasicTextField(
                    entry, { entry = it }, Modifier.fillMaxWidth().focusRequester(fr).border(0.dp, SolidColor(p.bg.c()), RoundedCornerShape(0.dp)),
                    singleLine = true, textStyle = T.mono(look, 18f, p.fg.c()).copy(textAlign = TextAlign.Center),
                    cursorBrush = SolidColor(p.primary.c()), visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { go(entry) }),
                    decorationBox = { inner ->
                        Column { inner(); Spacer(Modifier.height(6.dp)); Box(Modifier.fillMaxWidth().height(1.dp).background(p.primary.c())) }
                    },
                )
            }
            SecretKind.pattern -> Pattern(p, clearPattern) { go(it) }
        }
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun PinPad(entry: String, p: Pal, digit: (String) -> Unit, back: () -> Unit, enter: () -> Unit) {
    val look = LocalLook.current
    val haptic = LocalHapticFeedback.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.height(24.dp), verticalAlignment = Alignment.CenterVertically) {
            for (i in 0 until maxOf(4, entry.length)) Box(
                Modifier.padding(horizontal = 6.dp).size(12.dp).clip(CircleShape)
                    .background(if (i < entry.length) p.primary.c() else p.bg.c()).border(1.dp, p.muted.c(), CircleShape),
            )
        }
        Spacer(Modifier.height(28.dp))
        for (row in listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", "↵"))) Row {
            for (k in row) Box(
                Modifier.weight(1f).height(68.dp).clip(RoundedCornerShape(T.radius(look))).noRippleClick {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    when (k) { "⌫" -> back(); "↵" -> enter(); else -> digit(k) }
                },
                contentAlignment = Alignment.Center,
            ) { Text(k, style = T.mono(look, 24f, if (k.length == 1 && k[0].isDigit()) p.fg.c() else p.primary.c())) }
        }
    }
}

/** 3×3 pattern: drag through dots; released → "0-4-8-…". Crossing a dot between two picks it too. */
@Composable
private fun Pattern(p: Pal, clear: Int, done: (String) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val seq = remember { mutableStateListOf<Int>() }
    var finger by remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(clear) { seq.clear(); finger = null }
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val sDp = minOf(maxWidth, 300.dp)
        Canvas(
            Modifier.size(sDp).pointerInput(Unit) {
                val s = size.width.toFloat()
                fun dot(i: Int) = Offset((i % 3 + 0.5f) * s / 3, (i / 3 + 0.5f) * s / 3)
                fun add(i: Int) { if (i !in seq) { seq += i; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) } }
                fun hit(at: Offset) {
                    finger = at
                    for (i in 0 until 9) if (i !in seq && (dot(i) - at).getDistance() < s / 9) {
                        // the dot between the last pick and this one, like the system pattern
                        seq.lastOrNull()?.let { l -> if ((l + i) % 2 == 0 && (l % 3 + i % 3) % 2 == 0) add((l + i) / 2) }
                        add(i)
                    }
                }
                detectDragGestures(
                    onDragStart = { seq.clear(); hit(it) },
                    onDrag = { c, _ -> hit(c.position) },
                    onDragEnd = { finger = null; if (seq.isNotEmpty()) done(seq.joinToString("-")) },
                    onDragCancel = { finger = null },
                )
            },
        ) {
            val s = size.width
            fun dot(i: Int) = Offset((i % 3 + 0.5f) * s / 3, (i / 3 + 0.5f) * s / 3)
            val on = p.primary.c()
            for (i in 1 until seq.size) drawLine(on.copy(alpha = 0.7f), dot(seq[i - 1]), dot(seq[i]), 3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
            finger?.let { f -> seq.lastOrNull()?.let { drawLine(on.copy(alpha = 0.7f), dot(it), f, 3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round) } }
            for (i in 0 until 9) {
                val hit = i in seq
                drawCircle(if (hit) on else p.muted.c(), (if (hit) 9 else 6).dp.toPx(), dot(i))
                if (hit) drawCircle(on.copy(alpha = 0.4f), 20.dp.toPx(), dot(i), style = Stroke(1.5.dp.toPx()))
            }
        }
    }
}

private fun rule(k: SecretKind) = when (k) {
    SecretKind.pin -> "at least 4 digits"
    SecretKind.password -> "at least 4 characters"
    SecretKind.pattern -> "connect at least 4 dots"
}

private fun bad(k: SecretKind, s: String) = when (k) {
    SecretKind.pattern -> if (s.split('-').size < 4) rule(k) else null
    else -> if (s.length < 4) rule(k) else null
}

// ---------------------------------------------------------------- the flow

/**
 * The whole vault in one place: unlock (fingerprint first when allowed),
 * the hidden apps, and — behind the same secret — its own settings, so no one
 * holding the phone can even see which gesture opens it.
 */
@Composable
fun VaultFlow(setup: Boolean, close: () -> Unit, launch: (App) -> Unit) {
    val c by Store.cfg.collectAsState()
    val p = c.pal
    val v by Vault.cfg.collectAsState()
    val ctx = LocalContext.current
    // ask → apps | manage → kind → new → confirm
    var step by remember { mutableStateOf(if (!v.armed) "kind" else "ask") }
    var after by remember { mutableStateOf(if (setup) "manage" else "apps") }
    var kind by remember { mutableStateOf(v.kind) }
    var first by remember { mutableStateOf<String?>(null) }
    var mismatch by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (step == "ask" && v.bio && Vault.bioAvailable && Vault.biometric(ctx, "Vault")) step = after
    }
    androidx.activity.compose.BackHandler {
        when (step) {
            "apps", "ask" -> close()
            "manage" -> if (setup) close() else step = "apps"
            "hide" -> step = "manage"
            else -> if (v.armed) step = "manage" else close()
        }
    }

    AnimatedContent(step, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "vault") { s ->
        when (s) {
            "ask" -> SecretScreen("vault", v.kind, "enter your ${v.kind.name}", p) {
                if (Vault.check(it)) { step = after; null } else if (Vault.lockedFor > 0) "" else "wrong ${v.kind.name}"
            }
            "kind" -> KindPick(p) { kind = it; first = null; step = "new" }
            "new" -> SecretScreen("new ${kind.name}", kind, if (mismatch) "didn't match · start over" else rule(kind), p) { e ->
                bad(kind, e) ?: run { first = e; mismatch = false; step = "confirm"; null }
            }
            "confirm" -> SecretScreen("confirm ${kind.name}", kind, "once more", p) { e ->
                if (e != first) { first = null; mismatch = true; step = "new"; null }
                else { Vault.setSecret(kind, e); step = "manage"; null }
            }
            "apps" -> HiddenApps(p, launch, manage = { step = "manage" })
            "manage" -> Manage(p, v, change = { step = "kind" }, hide = { step = "hide" }, done = { if (setup) close() else step = "apps" })
            "hide" -> HidePicker(p) { step = "manage" }
        }
    }
}

@Composable
private fun Header(p: Pal, title: String, trailing: (@Composable () -> Unit)? = null) {
    val look = LocalLook.current
    Row(Modifier.padding(bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Mark("隠", p.primary.c(), 28f)
        Spacer(Modifier.width(12.dp))
        Text(title, Modifier.weight(1f), style = T.eyebrow(look, p.fg.c(), 1.3f))
        trailing?.invoke()
    }
}

@Composable
private fun Chip(p: Pal, text: String, onTap: () -> Unit) {
    val look = LocalLook.current
    Text(
        text,
        Modifier.clip(RoundedCornerShape(T.radius(look) - 2.dp)).border(1.dp, p.primary.c().copy(alpha = 0.5f), RoundedCornerShape(T.radius(look) - 2.dp))
            .noRippleClick(onTap).padding(horizontal = 10.dp, vertical = 7.dp),
        style = T.eyebrow(look, p.primary.c(), 0.9f),
    )
}

@Composable
private fun HiddenApps(p: Pal, launch: (App) -> Unit, manage: () -> Unit) {
    val look = LocalLook.current
    val all by Apps.all.collectAsState()
    var hidden by remember { mutableStateOf(Store.hidden) }
    val apps = all.filter { it.pkg in hidden }.sortedBy { it.label.lowercase() }
    Column(Modifier.fillMaxSize().background(p.bg.c()).statusBarsPadding().navigationBarsPadding().padding(18.dp)) {
        Header(p, "VAULT · ${apps.size}") { Chip(p, "設") { manage() } }
        if (apps.isEmpty()) Text("nothing hidden · 設 → hide apps, or long-press an app → 隠", style = T.mono(look, 12f, p.muted.c()))
        else Text("tap to open · long-press to put back in the drawer", Modifier.padding(bottom = 14.dp), style = T.mono(look, 11f, p.muted.c()))
        LazyVerticalGrid(GridCells.Fixed(4), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            items(apps, key = { it.pkg }) { a ->
                var menu by remember { mutableStateOf(false) }
                Column(
                    Modifier.pointerInput(a.pkg) {
                        detectTapGestures(onTap = { launch(a) }, onLongPress = { menu = true })
                    },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AppIcon(a, 48.dp)
                    Spacer(Modifier.height(6.dp))
                    if (menu) Text("SHOW", Modifier.clip(RoundedCornerShape(8.dp)).background(p.primary.c()).noRippleClick {
                        hidden = hidden - a.pkg; Store.hidden = hidden
                    }.padding(horizontal = 8.dp, vertical = 3.dp), style = T.eyebrow(look, p.bg.c(), 0.8f))
                    else Text(a.label, style = T.mono(look, 11f, p.fg.c()), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun KindPick(p: Pal, pick: (SecretKind) -> Unit) {
    val s = Ui(p)
    Column(Modifier.fillMaxSize().background(p.bg.c()).statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
        Header(p, "SECRET TYPE")
        s.Card {
            s.Action("PIN", "Numbers, at least 4") { pick(SecretKind.pin) }
            s.Action("Password", "Any characters, at least 4") { pick(SecretKind.password) }
            s.Action("Pattern", "Connect at least 4 dots") { pick(SecretKind.pattern) }
        }
    }
}

@Composable
private fun Manage(p: Pal, v: dev.hex.strata.VaultCfg, change: () -> Unit, hide: () -> Unit, done: () -> Unit) {
    val s = Ui(p)
    val look = LocalLook.current
    Column(Modifier.fillMaxSize().background(p.bg.c()).statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp)) {
        Header(p, "VAULT SETTINGS") { Chip(p, "DONE", done) }
        s.Section("Apps") {
            s.Action("Hide apps", "${Store.hidden.size} hidden from the drawer and search", hide)
        }
        s.Section("Open with") {
            s.Label("Any of these, anywhere on home")
            for ((id, name) in Vault.gestureNames) s.Toggle(name, "", id in v.gestures) {
                Vault.save(v.copy(gestures = if (it) v.gestures + id else v.gestures - id))
            }
        }
        s.Section("Secret") {
            s.Action("Change secret", "Current: ${v.kind.name}", change)
            if (Vault.bioAvailable) s.Toggle("Fingerprint", "Unlock with biometrics, ${v.kind.name} as fallback", v.bio) { Vault.save(v.copy(bio = it)) }
        }
        if (v.gestures.isEmpty()) Text("no gesture on · the vault opens only from settings", Modifier.padding(8.dp), style = T.mono(look, 11f, p.muted.c()))
    }
}

@Composable
private fun HidePicker(p: Pal, done: () -> Unit) {
    val look = LocalLook.current
    val all by Apps.all.collectAsState()
    var hidden by remember { mutableStateOf(Store.hidden.toSet()) }
    var q by remember { mutableStateOf("") }
    val list = all.filter { q.isBlank() || it.label.contains(q, true) }.sortedWith(compareBy({ it.pkg !in hidden }, { it.label.lowercase() }))
    Column(Modifier.fillMaxSize().background(p.bg.c()).statusBarsPadding().navigationBarsPadding().imePadding().padding(16.dp)) {
        Header(p, "HIDE · ${hidden.size}") { Chip(p, "DONE", done) }
        Row(
            Modifier.fillMaxWidth().border(1.dp, p.muted.c().copy(alpha = 0.25f), RoundedCornerShape(T.radius(look))).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Mark("探", p.primary.c(), 14f)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                if (q.isEmpty()) Text("search apps…", style = T.mono(look, 13f, p.muted.c()))
                BasicTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, textStyle = T.mono(look, 13f, p.fg.c()), cursorBrush = SolidColor(p.primary.c()))
            }
        }
        Spacer(Modifier.height(8.dp))
        androidx.compose.foundation.lazy.LazyColumn {
            items(list.size, key = { list[it].pkg }) { i ->
                val a = list[i]
                val on = a.pkg in hidden
                Row(
                    Modifier.fillMaxWidth().noRippleClick {
                        hidden = if (on) hidden - a.pkg else hidden + a.pkg
                        Store.hidden = hidden.toList()
                    }.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(a, 36.dp)
                    Spacer(Modifier.width(14.dp))
                    Text(a.label, Modifier.weight(1f), style = T.mono(look, 14f, p.fg.c()))
                    Text(if (on) "隠" else "·", style = T.mono(look, 16f, if (on) p.primary.c() else p.muted.c()))
                }
            }
        }
    }
}
