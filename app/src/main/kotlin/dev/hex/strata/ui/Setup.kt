package dev.hex.strata.ui

import android.Manifest
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.SpaceBar
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.hex.strata.BarService
import dev.hex.strata.Notifs
import dev.hex.strata.Store
import kotlinx.coroutines.launch

private data class Step(val id: String, val icon: ImageVector, val title: String, val why: String, val ok: Boolean)

/** What's granted right now. */
private fun granted(ctx: Context): Map<String, Boolean> {
    val home = ctx.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
        ?.activityInfo?.packageName == ctx.packageName
    return mapOf(
        "home" to home,
        "notif" to Notifs.access(ctx),
        "bar" to (BarService.instance != null),
        "phone" to (ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED),
        "write" to Settings.System.canWrite(ctx),
        "secure" to (ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED),
    )
}

/**
 * First run, and Settings → Permissions: every permission Strata can use, why,
 * and one tap to grant it. Each checks itself off on the way back; "turn
 * everything on" walks through the missing ones in order.
 */
@Composable
fun SetupScreen(firstRun: Boolean, close: () -> Unit) {
    val ctx = LocalContext.current
    val c by Store.cfg.collectAsState()
    val p = c.pal
    val scope = rememberCoroutineScope()
    var got by remember { mutableStateOf(granted(ctx)) }
    var walking by remember { mutableStateOf(false) }
    val steps = listOf(
        Step("home", Icons.Outlined.Home, "Home screen", "Make Strata the screen you see when you press home.", got["home"] == true),
        Step("notif", Icons.Outlined.Notifications, "Notifications", "Your notifications on the lock screen and in the control center, with replies and actions.", got["notif"] == true),
        Step("bar", Icons.Rounded.SpaceBar, "Status bar and control center", "The Strata bar and pull-down in every app. It only checks which app is in front; it never reads the screen. Find \"Strata bar\" in the list and turn it on.", got["bar"] == true),
        Step("lock", Icons.Outlined.Lock, "Lock screen", "The Strata lock screen with the depth clock and widgets. Runs through the bar, so turn that on first.", got["bar"] == true && c.lock),
        Step("phone", Icons.Rounded.SignalCellularAlt, "Signal and SIMs", "Carrier names, signal and network type (4G, 5G) for each SIM.", got["phone"] == true),
        Step("write", Icons.Outlined.LightMode, "Brightness and rotation", "Let the control center change brightness and auto-rotate.", got["write"] == true),
    )
    val done = steps.count { it.ok }

    val phone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { got = granted(ctx) }
    val role = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { got = granted(ctx) }

    fun ask(id: String) {
        val pkg = Uri.parse("package:${ctx.packageName}")
        when (id) {
            "home" -> if (Build.VERSION.SDK_INT >= 29) {
                val rm = ctx.getSystemService(RoleManager::class.java)
                if (rm.isRoleAvailable(RoleManager.ROLE_HOME)) role.launch(rm.createRequestRoleIntent(RoleManager.ROLE_HOME))
                else ctx.startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
            } else ctx.startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
            "notif" -> ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            "bar" -> ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            "lock" -> if (got["bar"] != true) ask("bar") else scope.launch { Store.set(Store.cfg.value.copy(lock = true)) }
            "phone" -> phone.launch(Manifest.permission.READ_PHONE_STATE)
            "write" -> ctx.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, pkg))
        }
    }

    // back from a system screen: re-check, and if walking through, go on to the next
    LifecycleResumeEffect(Unit) {
        got = granted(ctx)
        if (walking) {
            // the lock step needs no system screen: switch it on here and go straight on to the next one
            var lockOn = Store.cfg.value.lock
            var next: String?
            while (true) {
                next = listOf("home", "notif", "bar", "lock", "phone", "write").firstOrNull { id ->
                    when (id) { "lock" -> !(got["bar"] == true && lockOn); else -> got[id] != true }
                }
                if (next == "lock" && got["bar"] == true) { lockOn = true; scope.launch { Store.update { it.copy(lock = true) } }; continue }
                break
            }
            if (next == null || next == "lock") walking = false
            else ask(next!!)
        }
        onPauseOrDispose { }
    }

    Column(
        Modifier.fillMaxSize().background(p.bg.c()).statusBarsPadding().verticalScroll(rememberScrollState())
            .navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = if (firstRun) 40.dp else 8.dp, bottom = 24.dp),
    ) {
        // from Settings it is one more page: the same way back as the others
        if (!firstRun) androidx.compose.material3.Icon(
            androidx.compose.material.icons.Icons.AutoMirrored.Rounded.ArrowBack, "Back",
            Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape).noRippleClick { close() }.padding(12.dp),
            tint = p.fg.c(),
        )
        Column(Modifier.padding(horizontal = 8.dp)) {
            Text(if (firstRun) "Welcome to Strata" else "Permissions", style = T.sans(34f, p.fg.c()))
            Spacer(Modifier.height(10.dp))
            Text(
                "Each of these turns on one part of Strata. Grant what you want now; this page is in Settings any time.",
                style = T.sans(15f, p.muted.c()),
            )
            Spacer(Modifier.height(18.dp))
            LinearProgressIndicator(
                { done / steps.size.toFloat() },
                Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = p.primary.c(), trackColor = p.primary.c().copy(alpha = 0.15f), drawStopIndicator = {}, gapSize = 0.dp,
            )
            Spacer(Modifier.height(6.dp))
            Text("$done of ${steps.size} on", style = T.sans(12.5f, p.muted.c()))
            Spacer(Modifier.height(18.dp))
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(lerpColorC(p.bg.c(), p.fg.c(), 0.05f))) {
            for (s in steps) Row(
                Modifier.fillMaxWidth().then(if (s.ok) Modifier else Modifier.noRippleClick { ask(s.id) }).padding(start = 18.dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(Modifier.size(40.dp).background(p.primary.c().copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(s.icon, null, Modifier.size(21.dp), tint = p.primary.c())
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(s.title, style = T.sans(16.5f, p.fg.c(), FontWeight.Medium))
                    Spacer(Modifier.height(3.dp))
                    Text(s.why, style = T.sans(13.5f, p.muted.c()))
                }
                Spacer(Modifier.width(12.dp))
                AnimatedContent(s.ok, label = "ok") { ok ->
                    if (ok) Icon(Icons.Rounded.CheckCircle, null, Modifier.size(26.dp), tint = p.primary.c())
                    else Text("Allow", Modifier.background(p.primary.c(), RoundedCornerShape(99.dp)).padding(horizontal = 14.dp, vertical = 7.dp), style = T.sans(13.5f, p.bg.c(), FontWeight.SemiBold))
                }
            }
        }
        Spacer(Modifier.height(22.dp))
        // the one Android only grants from a computer
        val secure = got["secure"] == true
        val cmd = "adb shell pm grant ${ctx.packageName} android.permission.WRITE_SECURE_SETTINGS"
        Row(Modifier.padding(horizontal = 8.dp)) {
            Icon(if (secure) Icons.Rounded.CheckCircle else Icons.Rounded.Computer, null, Modifier.size(20.dp), tint = if (secure) p.primary.c() else p.muted.c())
            Spacer(Modifier.width(12.dp))
            Column {
                Text("Optional: night light tile", style = T.sans(14.5f, p.fg.c(), FontWeight.Medium))
                Spacer(Modifier.height(3.dp))
                Text(
                    if (secure) "Granted." else "Android allows this one only from a computer, once, over USB debugging. Without it the tile opens display settings instead.",
                    style = T.sans(13f, p.muted.c()),
                )
                if (!secure) Row(
                    Modifier.padding(top = 8.dp).fillMaxWidth().background(p.fg.c().copy(alpha = 0.06f), RoundedCornerShape(12.dp)).noRippleClick {
                        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("adb", cmd))
                        if (Build.VERSION.SDK_INT < 33) Toast.makeText(ctx, "Command copied", Toast.LENGTH_SHORT).show()
                    }.padding(12.dp, 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(cmd, Modifier.weight(1f), style = T.mono(LocalLook.current, 11f, p.fg.c()))
                    Spacer(Modifier.width(8.dp))
                    Icon(Icons.Rounded.ContentCopy, null, Modifier.size(16.dp), tint = p.primary.c())
                }
            }
        }
        Spacer(Modifier.height(28.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            if (done < steps.size) Text(
                "Turn everything on",
                Modifier.padding(end = 10.dp).clip(RoundedCornerShape(99.dp)).background(p.primary.c().copy(alpha = 0.16f))
                    .noRippleClick { walking = true; steps.firstOrNull { !it.ok }?.let { ask(it.id) } }.padding(horizontal = 22.dp, vertical = 14.dp),
                style = T.sans(16f, p.primary.c(), FontWeight.SemiBold),
            )
            Text(
                if (done == steps.size) "Done" else "Later",
                Modifier.clip(RoundedCornerShape(99.dp)).background(p.primary.c()).noRippleClick(close).padding(horizontal = 32.dp, vertical = 14.dp),
                style = T.sans(16f, p.bg.c(), FontWeight.SemiBold),
            )
        }
    }
}
