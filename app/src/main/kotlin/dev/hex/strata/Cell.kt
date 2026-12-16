package dev.hex.strata

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager

/** One SIM as the bar shows it: bars 0..4 and a short network label (4G, 5G, H+, E…). */
/**
 * One SIM. [type] is what it is on: 2G/3G/H/H+/4G/4G+/5G (the data network, or the
 * voice one on the SIM not carrying data). [data]: it carries mobile data;
 * [dataOn]: mobile data is switched on at all. [ims]: VoLTE, VoWiFi or empty.
 */
data class Sim(
    val slot: Int, val carrier: String, val level: Int, val type: String, val data: Boolean,
    val ims: String = "", val dataOn: Boolean = false, val roaming: Boolean = false,
)

object Cell {
    /** VoLTE / VoWiFi have no public API; the bar service reads them off the stock status bar icons. */
    @Volatile var ims: Set<String> = emptySet()

    @SuppressLint("MissingPermission")
    fun sims(c: Context): List<Sim> {
        val sm = c.getSystemService(SubscriptionManager::class.java) ?: return emptyList()
        val tm = c.getSystemService(TelephonyManager::class.java) ?: return emptyList()
        val canRead = c.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        val subs = try { if (canRead) sm.activeSubscriptionInfoList.orEmpty() else emptyList() } catch (_: Exception) { emptyList() }
        val dataSub = SubscriptionManager.getDefaultDataSubscriptionId()
        if (subs.isEmpty()) {
            // no permission: still show the default SIM's bars
            val lvl = try { tm.signalStrength?.level ?: 0 } catch (_: Exception) { 0 }
            return listOf(Sim(0, "", lvl, "", true))
        }
        return subs.sortedBy { it.simSlotIndex }.map { s ->
            val t = tm.createForSubscriptionId(s.subscriptionId)
            val lvl = try { t.signalStrength?.level ?: 0 } catch (_: Exception) { 0 }
            // with data on the other SIM this one has no data network: name its voice network instead
            val base = runCatching { label(t.dataNetworkType) }.getOrDefault("").ifEmpty { runCatching { label(t.voiceNetworkType) }.getOrDefault("") }
            // carrier aggregation and NSA 5G only show in the display info the status bar uses
            val type = when (shown[s.subscriptionId]) {
                OVERRIDE_CA -> if (base == "4G") "4G+" else base
                OVERRIDE_5G -> "5G"
                else -> base
            }
            Sim(
                s.simSlotIndex, s.carrierName?.toString() ?: "", lvl, type, s.subscriptionId == dataSub,
                ims = imsOf(t), dataOn = runCatching { t.isDataEnabled }.getOrDefault(false),
                roaming = runCatching { t.isNetworkRoaming }.getOrDefault(false),
            )
        }
    }

    fun label(t: Int): String = when (t) {
        TelephonyManager.NETWORK_TYPE_NR -> "5G"
        TelephonyManager.NETWORK_TYPE_LTE, TelephonyManager.NETWORK_TYPE_IWLAN -> "4G"
        TelephonyManager.NETWORK_TYPE_HSPAP -> "H+"
        TelephonyManager.NETWORK_TYPE_HSPA, TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_HSUPA -> "H"
        TelephonyManager.NETWORK_TYPE_UMTS, TelephonyManager.NETWORK_TYPE_TD_SCDMA,
        TelephonyManager.NETWORK_TYPE_EVDO_0, TelephonyManager.NETWORK_TYPE_EVDO_A, TelephonyManager.NETWORK_TYPE_EVDO_B -> "3G"
        TelephonyManager.NETWORK_TYPE_EDGE -> "E"
        TelephonyManager.NETWORK_TYPE_GPRS -> "G"
        TelephonyManager.NETWORK_TYPE_GSM, TelephonyManager.NETWORK_TYPE_CDMA, TelephonyManager.NETWORK_TYPE_1xRTT -> "2G"
        else -> ""
    }

    /** VoLTE / VoWiFi off one SIM's IMS link (reflection; the stock bar on XOS shows no icon to read).
     *  isVolteAvailable needs a privileged permission, and isImsRegistered is blocked for apps
     *  targeting P or later (always denied, a logged error per call): VoLTE comes from the stock bar's icons. */
    private fun imsOf(t: TelephonyManager): String {
        fun ask(name: String): Boolean = try { t.javaClass.getMethod(name).invoke(t) as Boolean } catch (_: Exception) { false }
        return if (ask("isWifiCallingAvailable")) "VoWiFi" else ""
    }

    /** VoLTE / VoWiFi over all SIMs, for the bars that show one tag. */
    fun imsOf(c: Context): Set<String> = sims(c).mapNotNullTo(mutableSetOf()) { it.ims.ifEmpty { null } }

    // display info per subscription: what the status bar draws (LTE+ / 5G NSA)
    private const val OVERRIDE_CA = 1 // TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA
    private const val OVERRIDE_5G = 3 // NR_NSA; 2 (LTE advanced pro) and 5 (NR advanced) read as 5G too
    private val shown = java.util.concurrent.ConcurrentHashMap<Int, Int>()
    private val listeners = mutableListOf<Pair<TelephonyManager, Any>>()

    /** Follow each SIM's display info while something shows the network; [changed] on each update. */
    @SuppressLint("MissingPermission")
    fun watch(c: Context, on: Boolean, on2: java.util.concurrent.Executor?, changed: () -> Unit) {
        if (android.os.Build.VERSION.SDK_INT < 31) return
        for ((tm, cb) in listeners) runCatching { tm.unregisterTelephonyCallback(cb as android.telephony.TelephonyCallback) }
        listeners.clear()
        if (!on) return
        val sm = c.getSystemService(SubscriptionManager::class.java) ?: return
        val tm = c.getSystemService(TelephonyManager::class.java) ?: return
        val subs = runCatching { sm.activeSubscriptionInfoList.orEmpty() }.getOrDefault(emptyList())
        for (s in subs) {
            val id = s.subscriptionId
            val cb = object : android.telephony.TelephonyCallback(), android.telephony.TelephonyCallback.DisplayInfoListener {
                override fun onDisplayInfoChanged(d: android.telephony.TelephonyDisplayInfo) {
                    val o = if (d.overrideNetworkType.let { it == 2 || it == 5 }) OVERRIDE_5G else d.overrideNetworkType
                    // registering fires once at once: only a real change re-reads the SIMs
                    if (shown.put(id, o) != o) changed()
                }
            }
            val t = tm.createForSubscriptionId(id)
            if (runCatching { t.registerTelephonyCallback(on2 ?: c.mainExecutor, cb) }.isSuccess) listeners += t to cb
        }
    }

    fun toMap(c: Context) = sims(c).map {
        mapOf("slot" to it.slot, "carrier" to it.carrier, "level" to it.level, "type" to it.type, "data" to it.data)
    }
}
