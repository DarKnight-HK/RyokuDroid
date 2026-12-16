package dev.hex.strata

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.hex.strata.ui.CropScreen
import dev.hex.strata.ui.SettingsHost
import dev.hex.strata.ui.SettingsScreen
import dev.hex.strata.ui.StrataTheme
import dev.hex.strata.ui.WallsScreen

/** 設 — settings, with the wallpaper picker and crop as sub-screens. */
class SettingsActivity : ComponentActivity(), SettingsHost {
    private var sub by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val start = intent.getStringExtra("page")
        firstRun = intent.getBooleanExtra("firstRun", false)
        if (firstRun) sub = "setup"
        setContent {
            StrataTheme {
                // settings stays composed underneath so its page stack survives a sub-screen
                SettingsScreen(this, start)
                if (sub != null) androidx.compose.foundation.layout.Box(
                    androidx.compose.ui.Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } },
                )
                when (sub) {
                    "walls" -> { BackHandler { sub = null }; WallsScreen { sub = null } }
                    "crop" -> { BackHandler { sub = null }; CropScreen { sub = null } }
                    "setup" -> { BackHandler { close0() }; dev.hex.strata.ui.SetupScreen(firstRun) { close0() } }
                }
            }
        }
    }

    private var firstRun = false
    // first run opens straight on setup; leaving it leaves settings too
    private fun close0() { getSharedPreferences("strata", 0).edit().putBoolean("setupSeen", true).apply(); if (firstRun) finish() else sub = null }

    override fun close() = finish()
    override fun walls() { sub = "walls" }
    override fun crop() { sub = "crop" }
    override fun setup() { sub = "setup" }
    override fun vault() = startActivity(android.content.Intent(this, VaultActivity::class.java).putExtra("setup", true))
}
