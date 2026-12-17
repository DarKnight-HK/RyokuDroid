package dev.hex.strata

import android.content.Context
import android.graphics.PixelFormat
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/** What a ComposeView needs around it when no activity is there to provide it. */
private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    override val viewModelStore = ViewModelStore()

    init {
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.CREATED
    }

    fun resume() { registry.currentState = Lifecycle.State.RESUMED }
    fun pause() { if (registry.currentState.isAtLeast(Lifecycle.State.STARTED)) registry.currentState = Lifecycle.State.STARTED }
    fun destroy() { registry.currentState = Lifecycle.State.DESTROYED; viewModelStore.clear() }
}

/**
 * Compose drawn in an accessibility overlay window: above apps, the keyguard
 * and the stock notification shade. Used by the lock and the control center.
 * [keep]: hide parks the window (invisible, untouchable) instead of removing
 * it, so the next show is instant.
 */
class ComposeOverlay(
    private val name: String,
    private val transparent: Boolean,
    private val focusable: Boolean,
    private val keep: Boolean = false,
    /** False: touches pass through to whatever is under it (a passing animation). */
    private val touchable: Boolean = true,
    private val onBack: (() -> Unit)? = null,
) {
    private var view: FrameLayout? = null
    private var owner: OverlayOwner? = null
    private var parked = false
    /** The system takes an overlay window away with its service (the service restarted, or was
     *  suspended): a view left detached is no window any more, and is forgotten instead of reused. */
    private fun alive(): Boolean {
        val v = view ?: return false
        if (v.parent != null) return true // a ViewRootImpl, set when added and cleared when the window goes
        view = null; owner?.destroy(); owner = null; parked = false
        return false
    }
    val showing get() = alive() && !parked

    /** True when newly shown. */
    fun show(ctx: Context, content: @Composable () -> Unit): Boolean {
        val wm = ctx.getSystemService(WindowManager::class.java)
        alive()
        view?.let { v ->
            if (!parked) return false
            parked = false
            val lp = v.layoutParams as WindowManager.LayoutParams
            lp.alpha = 1f
            v.visibility = android.view.View.VISIBLE
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            runCatching { wm.updateViewLayout(v, lp) }
            owner?.resume()
            return true
        }
        val o = OverlayOwner()
        // ComposeView is final: a frame around it takes the back key
        val v = object : FrameLayout(ctx) {
            override fun dispatchKeyEvent(ev: KeyEvent): Boolean {
                if (ev.keyCode == KeyEvent.KEYCODE_BACK && onBack != null) {
                    if (ev.action == KeyEvent.ACTION_UP) onBack.invoke()
                    return true
                }
                return super.dispatchKeyEvent(ev)
            }
        }
        v.setViewTreeLifecycleOwner(o)
        v.setViewTreeSavedStateRegistryOwner(o)
        v.setViewTreeViewModelStoreOwner(o)
        v.addView(ComposeView(ctx).apply { setContent(content) })
        var flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        if (!focusable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (!touchable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            if (transparent) PixelFormat.TRANSLUCENT else PixelFormat.OPAQUE,
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
            windowAnimations = 0
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            title = name
        }
        try { wm.addView(v, lp) } catch (e: Exception) { android.util.Log.w(name, "overlay refused", e); o.destroy(); return false }
        o.resume()
        view = v
        owner = o
        return true
    }

    /** Take or give back input focus (keyboard, back key) without re-adding the window. */
    fun focus(ctx: Context, on: Boolean) {
        val v = view ?: return
        if (parked) return
        val lp = v.layoutParams as WindowManager.LayoutParams
        lp.flags = if (on) lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            else lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        runCatching { ctx.getSystemService(WindowManager::class.java).updateViewLayout(v, lp) }
    }

    /** Take the window down for good, parked or not: its service is going away. */
    fun destroy(ctx: Context) {
        val v = view ?: return
        view = null; parked = false
        owner?.destroy(); owner = null
        runCatching { ctx.getSystemService(WindowManager::class.java).removeViewImmediate(v) }
    }

    fun hide(ctx: Context) {
        val v = view ?: return
        val wm = ctx.getSystemService(WindowManager::class.java)
        if (keep) {
            if (parked) return
            parked = true
            val lp = v.layoutParams as WindowManager.LayoutParams
            lp.alpha = 0f
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            runCatching { wm.updateViewLayout(v, lp) }
            // invisible, not just see-through: a parked window draws nothing at all
            v.visibility = android.view.View.INVISIBLE
            owner?.pause()
            return
        }
        view = null
        owner?.destroy()
        owner = null
        runCatching { wm.removeViewImmediate(v) }
    }
}
