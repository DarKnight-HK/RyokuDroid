package dev.hex.strata

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.hex.strata.ui.LockHost
import dev.hex.strata.ui.LockScreen
import dev.hex.strata.ui.StrataTheme

/**
 * The lock in a plain window: the editor opened from home, and its preview.
 * The real lock is drawn over the keyguard by the bar's accessibility service
 * (an overlay keeps fingerprint live); this one never shows over the keyguard.
 */
class LockActivity : ComponentActivity(), LockHost {
    private val editing get() = intent.getBooleanExtra(EDIT, false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        window.insetsController?.let {
            it.hide(WindowInsets.Type.statusBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        // never over the keyguard, so the preview needn't trap back like a real lock: back returns to the editor
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = if (editing) close() else leave()
        })
        setContent { StrataTheme { LockScreen(this, editing) } }
    }

    override fun onStart() {
        super.onStart()
        Sys.start(this)
        Parallax.start(this)
    }

    override fun onStop() {
        super.onStop()
        Store.flush()
        Sys.stop()
        Parallax.stop()
    }

    override fun unlock() {
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked) return leave()
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = leave()
        })
    }

    override fun sleep() { BarService.instance?.action("lock") }

    override fun close() = finish()

    override fun preview() = open(this, edit = false)

    /** The wallpaper picker arrives with the settings pages. */
    override fun walls() = startActivity(android.content.Intent(this, SettingsActivity::class.java).putExtra("sub", "walls").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))

    /** Exit with no animation, like the lock it stands for. */
    private fun leave() {
        if (isFinishing) return
        finish()
        overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
    }

    companion object {
        private const val EDIT = "edit"
        fun open(c: Context, edit: Boolean) = c.startActivity(
            Intent(c, LockActivity::class.java).putExtra(EDIT, edit).addFlags(if (c is android.app.Activity) 0 else Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
