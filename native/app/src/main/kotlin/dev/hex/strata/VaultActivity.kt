package dev.hex.strata

import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.hex.strata.ui.StrataTheme
import dev.hex.strata.ui.VaultFlow

/** 隠 — the vault: unlock, hidden apps, and its own settings behind the secret. */
class VaultActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // hidden apps stay out of recents thumbnails and screenshots (debug builds stay capturable for testing)
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val setup = intent.getBooleanExtra("setup", false)
        setContent {
            StrataTheme {
                VaultFlow(setup, close = ::finish) { a ->
                    packageManager.getLaunchIntentForPackage(a.pkg)?.let { startActivity(it) }
                    finish()
                }
            }
        }
    }

    // leaving the vault locks it again: coming back asks for the secret
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) finish()
    }
}
