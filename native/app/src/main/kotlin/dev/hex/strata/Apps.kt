package dev.hex.strata

import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.os.Process
import androidx.core.graphics.drawable.toBitmap

data class App(val label: String, val pkg: String, val cls: String, val icon: Bitmap)

/** Every launchable activity for this user, sorted by label. */
fun loadApps(ctx: Context): List<App> {
    val la = ctx.getSystemService(LauncherApps::class.java)
    val px = (48 * ctx.resources.displayMetrics.density).toInt()
    return la.getActivityList(null, Process.myUserHandle())
        .filter { it.applicationInfo.packageName != ctx.packageName }
        .map {
            App(
                it.label.toString(),
                it.componentName.packageName,
                it.componentName.className,
                it.getIcon(0).toBitmap(px, px),
            )
        }
        .sortedBy { it.label.lowercase() }
}
