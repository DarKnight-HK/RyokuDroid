package dev.hex.strata

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDateTime

data class Battery(val level: Int = 0, val charging: Boolean = false)

/** kind: wifi, cell, other, none, air. */
/** [access]: phone access granted, so [sims] carry carrier, network and VoLTE (read off the main thread). */
/** [online]: the system checked the network reaches the internet (false: Wi-Fi up, no internet). */
data class Net(val kind: String = "none", val sims: List<Sim> = emptyList(), val ims: Set<String> = emptySet(), val access: Boolean = true, val online: Boolean = true)

/** Bytes a second, down and up, over every network. */
data class Rate(val down: Long = 0, val up: Long = 0) {
    val active get() = down + up
    /** "1.2" over "MB/s", the way the stock bar writes it. */
    fun label(): Pair<String, String> {
        val b = down + up
        return when {
            b < 1000 -> "$b" to "B/s"
            b < 1000_000 -> (if (b < 10_000) "%.1f".format(b / 1000.0) else "${b / 1000}") to "KB/s"
            else -> (if (b < 10_000_000) "%.1f".format(b / 1e6) else "${b / 1_000_000}") to "MB/s"
        }
    }
}

/**
 * The network speed, read from the kernel's counters once a second, and only while something showing it
 * is up and the screen is on: a file read, no binder, no radio wake.
 */
object Traffic {
    private val _rate = MutableStateFlow(Rate())
    val rate: StateFlow<Rate> = _rate
    private val main = Handler(Looper.getMainLooper())
    private var users = 0
    private var rx = -1L
    private var tx = -1L
    private var at = 0L
    private val tick = object : Runnable {
        override fun run() {
            val r = android.net.TrafficStats.getTotalRxBytes()
            val t = android.net.TrafficStats.getTotalTxBytes()
            val now = android.os.SystemClock.elapsedRealtime()
            if (rx >= 0 && r >= rx && t >= tx && now > at) {
                val dt = (now - at) / 1000.0
                val v = Rate(((r - rx) / dt).toLong(), ((t - tx) / dt).toLong())
                if (v != _rate.value) _rate.value = v
            }
            rx = r; tx = t; at = now
            main.postDelayed(this, 1000)
        }
    }
    @Synchronized fun watch(on: Boolean) {
        if (on) { if (users++ == 0) { rx = -1; main.removeCallbacks(tick); tick.run() } }
        else if (users > 0 && --users == 0) { main.removeCallbacks(tick); _rate.value = Rate() }
    }
}

/**
 * Live phone state, pushed by the system instead of polled. Watching starts
 * with the first visible window and stops with the last, so nothing runs
 * while another app is in front.
 */
object Sys {
    private val _battery = MutableStateFlow(Battery())
    val battery: StateFlow<Battery> = _battery
    private val _net = MutableStateFlow(Net())
    val net: StateFlow<Net> = _net
    private val _now = MutableStateFlow(LocalDateTime.now())
    /** The time, updated on every minute boundary only. */
    val now: StateFlow<LocalDateTime> = _now

    private val _live = MutableStateFlow(false)
    /** True while some window showing state is up and lit: anything ticking faster than [now] runs only then. */
    val live: StateFlow<Boolean> = _live

    private val _alarm = MutableStateFlow<Long?>(null)
    /** Next alarm the user set, epoch ms, or null. */
    val alarm: StateFlow<Long?> = _alarm

    private val main = Handler(Looper.getMainLooper())
    private var users = 0
    private lateinit var app: Context

    private val tick = object : Runnable {
        override fun run() {
            val n = LocalDateTime.now()
            _now.value = n.withSecond(0).withNano(0)
            refreshNet() // signal strength moves without any network callback: read it each minute too
            main.postDelayed(this, (60 - n.second) * 1000L - n.nano / 1_000_000 + 5)
        }
    }

    private val batteryRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
            val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            _battery.value = Battery(lvl * 100 / scale, st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL)
        }
    }

    private val alarmRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = readAlarm()
    }

    private fun readAlarm() {
        _alarm.value = app.getSystemService(android.app.AlarmManager::class.java).nextAlarmClock?.triggerTime
    }

    // time zone or clock changed by hand: the minute tick would be off until the next one
    private val timeRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { main.removeCallbacks(tick); tick.run() }
    }

    private val netCb = object : ConnectivityManager.NetworkCallback() {
        // capabilities change with every flicker of Wi-Fi signal: a new kind of network reads at once,
        // the same kind at most every 10 s (enough to keep the bars fresh, not a binder burst a second)
        override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) {
            val kind = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
                else -> "other"
            }
            val online = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            if (kind != _net.value.kind || online != _net.value.online) refreshNet() else refreshNetLazily()
        }
        override fun onLost(n: Network) = refreshNet()
    }

    private var lastNetRead = 0L
    @Volatile private var netQueued = false
    private fun refreshNetLazily() {
        if (!::app.isInitialized || netQueued) return
        netQueued = true
        val wait = (lastNetRead + 10_000 - android.os.SystemClock.uptimeMillis()).coerceAtLeast(80)
        netH.postDelayed(netJob, wait)
    }

    // SIM and IMS queries are binder calls: off the main thread, and a burst of callbacks reads once
    private val netH by lazy { Handler(android.os.HandlerThread("strata-net").apply { start() }.looper) }
    private val netJob = Runnable { readNet() }
    fun refreshNet() {
        if (!::app.isInitialized) return
        netH.removeCallbacks(netJob)
        netQueued = true
        netH.postDelayed(netJob, 80)
    }

    private fun readNet() {
        lastNetRead = android.os.SystemClock.uptimeMillis()
        netQueued = false
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val air = Settings.Global.getInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        val kind = when {
            caps == null -> if (air) "air" else "none"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
            else -> "other"
        }
        val sims = runCatching { Cell.sims(app) }.getOrDefault(emptyList())
        val ims = sims.mapNotNullTo(mutableSetOf()) { it.ims.ifEmpty { null } }
        val access = app.checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val online = caps == null || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        _net.value = Net(kind, sims, ims, access, online)
    }

    /** A window that shows state became visible. */
    fun start(ctx: Context) {
        app = ctx.applicationContext
        if (users++ > 0) return
        _live.value = true
        main.removeCallbacks(tick)
        tick.run()
        // every registration is a binder call: on the net thread, so a wake's first frames don't wait on them.
        // Receivers still deliver on the main thread; stop() queues behind this, so order holds
        netH.post {
            app.registerReceiver(batteryRx, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            app.registerReceiver(timeRx, IntentFilter().apply {
                addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED)
            })
            app.registerReceiver(alarmRx, IntentFilter(android.app.AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED))
            readAlarm()
            runCatching { app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(netCb, main) }
            Cell.watch(app, true, java.util.concurrent.Executor { netH.post(it) }, ::refreshNet)
        }
        refreshNet()
    }

    /** That window went away. */
    fun stop() {
        if (users == 0 || --users > 0) return
        _live.value = false
        main.removeCallbacks(tick)
        netH.post {
            runCatching { app.unregisterReceiver(batteryRx) }
            runCatching { app.unregisterReceiver(timeRx) }
            runCatching { app.unregisterReceiver(alarmRx) }
            runCatching { app.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(netCb) }
            Cell.watch(app, false, null) {}
        }
    }

    /** Time as the user set it everywhere (bar, panels): 19:20 or 7:20. */
    fun hhmm(n: LocalDateTime, hour24: Boolean): String {
        val mm = n.minute.toString().padStart(2, '0')
        if (hour24) return n.hour.toString().padStart(2, '0') + ":" + mm
        val h = n.hour % 12
        return "${if (h == 0) 12 else h}:$mm"
    }

    private val monthsLong = listOf("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december")
    private val daysLong = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")

    /** WED · 15 DEC */
    fun dateLine(n: LocalDateTime) =
        "${weekdayEn[n.dayOfWeek.value - 1]} · ${n.dayOfMonth.toString().padStart(2, '0')} ${monthsEn[n.monthValue - 1]}"

    /** "Wed 15 Dec", the way the classic lock screen writes it above the time. */
    fun shortDate(n: LocalDateTime): String {
        fun t(s: String) = s[0] + s.substring(1).lowercase()
        return "${t(weekdayEn[n.dayOfWeek.value - 1])} ${n.dayOfMonth} ${t(monthsEn[n.monthValue - 1])}"
    }

    /** The date line in the chosen format. */
    fun formatDate(n: LocalDateTime, f: DateFmt): String = when (f) {
        DateFmt.none, DateFmt.short -> dateLine(n)
        DateFmt.long -> "${daysLong[n.dayOfWeek.value - 1]}, ${n.dayOfMonth} ${monthsLong[n.monthValue - 1]}"
        DateFmt.numeric -> "${n.dayOfMonth.toString().padStart(2, '0')}.${n.monthValue.toString().padStart(2, '0')}.${n.year}"
        DateFmt.kanji -> "${n.monthValue}月${n.dayOfMonth}日 ${weekdayJp[n.dayOfWeek.value - 1]}曜日"
    }

    val weekdayEn = listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")
    val weekdayJp = listOf("月", "火", "水", "木", "金", "土", "日")
    val monthsEn = listOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")
}
