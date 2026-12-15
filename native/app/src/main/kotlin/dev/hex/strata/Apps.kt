package dev.hex.strata

import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

data class App(
    val sysLabel: String,
    val pkg: String,
    val cls: String,
    val icon: Bitmap, // the system's own shape
    val category: Int,
    val label: String = sysLabel, // the user's rename, if any
)

/**
 * Every launchable app, kept current by the system's package callbacks:
 * icons are drawn once per install or update, never on each visit home.
 */
object Apps {
    private val _all = MutableStateFlow<List<App>>(emptyList())
    val all: StateFlow<List<App>> = _all
    private var la: LauncherApps? = null
    private lateinit var app: Context

    fun init(ctx: Context) {
        app = ctx.applicationContext
        la = app.getSystemService(LauncherApps::class.java)
        la!!.registerCallback(object : LauncherApps.Callback() {
            override fun onPackageRemoved(p: String, u: UserHandle) = reload()
            override fun onPackageAdded(p: String, u: UserHandle) = reload()
            override fun onPackageChanged(p: String, u: UserHandle) = reload()
            override fun onPackagesAvailable(p: Array<out String>, u: UserHandle, r: Boolean) = reload()
            override fun onPackagesUnavailable(p: Array<out String>, u: UserHandle, r: Boolean) = reload()
        }, Handler(Looper.getMainLooper()))
        reload()
    }

    private fun reload() {
        Thread { _all.value = load() }.start()
    }

    private fun load(): List<App> {
        val px = (48 * app.resources.displayMetrics.density * 1.25f).toInt() // room for the icon-size knob
        return la!!.getActivityList(null, Process.myUserHandle())
            .filter { it.applicationInfo.packageName != app.packageName }
            .distinctBy { it.componentName.packageName }
            .map {
                App(
                    it.label.toString(),
                    it.componentName.packageName,
                    it.componentName.className,
                    it.getIcon(0).toBitmap(px, px),
                    it.applicationInfo.category,
                )
            }
    }

    /** With the user's renames, A–Z by what is shown. */
    fun named(list: List<App>, c: Cfg) =
        list.map { a -> c.iconLabel(a.pkg)?.let { a.copy(label = it) } ?: a }.sortedBy { it.label.lowercase() }

    suspend fun reloadNow() = withContext(Dispatchers.IO) { _all.value = load() }
}
