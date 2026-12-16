package dev.hex.strata

import android.app.Application

class StrataApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Wall.init(this)
        Vault.init(this)
        Apps.init(this)
    }

    /** Browsing caches go when no screen of ours shows; icons too once the system wants memory back. */
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) dev.hex.strata.ui.Thumbs.cache.evictAll()
        if (level >= TRIM_MEMORY_BACKGROUND) dev.hex.strata.ui.IconArt.trim()
    }
}
