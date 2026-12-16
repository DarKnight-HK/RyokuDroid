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
}
