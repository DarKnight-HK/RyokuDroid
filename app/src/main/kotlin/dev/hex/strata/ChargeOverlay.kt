package dev.hex.strata

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import dev.hex.strata.ui.ChargeFx
import dev.hex.strata.ui.StrataTheme

/**
 * The charging animation: a see-through, untouchable overlay over whatever is up (an app,
 * home, the lock) for a few seconds after a charger goes in. Touches pass straight through.
 */
object ChargeOverlay {
    private val host = ComposeOverlay("StrataCharge", transparent = true, focusable = false, touchable = false)
    private val main = Handler(Looper.getMainLooper())
    private var run = 0

    /** Plays [style] (the chosen one if null) once; a second plug-in restarts it. */
    fun play(svc: Context, style: ChargeAnim? = null) {
        val st = style ?: Store.cfg.value.chargeAnim
        if (st == ChargeAnim.off) return
        val sticky = svc.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = svc.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            .takeIf { it in 0..100 } ?: 0
        // the charger's offer: max current (µA) at max voltage (µV, 5V when unsaid)
        val ua = sticky?.getIntExtra("max_charging_current", 0) ?: 0
        val uv = (sticky?.getIntExtra("max_charging_voltage", 0) ?: 0).takeIf { it > 0 } ?: 5_000_000
        val watts = (ua.toLong() * uv / 1_000_000_000_000L).toInt()
        host.hide(svc)
        val me = ++run
        host.show(svc) { StrataTheme { ChargeFx(st, level, watts) { main.post { if (me == run) host.hide(svc) } } } }
        // a safety net in case the composition never reaches its end (window parked, screen off)
        main.postDelayed({ if (me == run) host.hide(svc) }, dev.hex.strata.ui.CHARGE_MS + 600)
    }

    fun hide(svc: Context) { run++; host.hide(svc) }
    fun destroy(svc: Context) { run++; host.destroy(svc) }
}
