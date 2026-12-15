package dev.hex.strata

import android.content.ComponentName
import android.content.pm.LauncherApps
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.hex.strata.ui.Home
import dev.hex.strata.ui.StrataTheme

class HomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            StrataTheme {
            Home(
                load = { loadApps(this) },
                open = { app, bounds ->
                    getSystemService(LauncherApps::class.java).startMainActivity(
                        ComponentName(app.pkg, app.cls), Process.myUserHandle(), bounds, null,
                    )
                },
            )
            }
        }
    }

    // home pressed while already home: nothing to go back from
    @Deprecated("launcher")
    override fun onBackPressed() {}
}
