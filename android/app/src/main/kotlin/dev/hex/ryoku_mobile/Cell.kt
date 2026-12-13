package dev.hex.ryoku_mobile

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager

/** One SIM as the bar shows it: bars 0..4 and a short network label (4G, 5G, H+, E…). */
data class Sim(val slot: Int, val carrier: String, val level: Int, val type: String, val data: Boolean)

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
            val type = try { label(t.dataNetworkType) } catch (_: Exception) { "" }
            Sim(s.simSlotIndex, s.carrierName?.toString() ?: "", lvl, type, s.subscriptionId == dataSub)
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

    /** VoLTE / VoWiFi straight from telephony's IMS calls (reflection; the stock
     *  bar on XOS shows no icon to read). Empty when the platform blocks it. */
    fun imsOf(c: Context): Set<String> {
        val out = mutableSetOf<String>()
        val tm = c.getSystemService(android.telephony.TelephonyManager::class.java) ?: return out
        val subs = try {
            c.getSystemService(android.telephony.SubscriptionManager::class.java).activeSubscriptionInfoList ?: emptyList()
        } catch (_: Exception) { emptyList() }
        for (s in subs) {
            val t = tm.createForSubscriptionId(s.subscriptionId)
            fun ask(name: String): Boolean = try {
                t.javaClass.getMethod(name).invoke(t) as Boolean
            } catch (_: Exception) { false }
            val wifiCall = ask("isWifiCallingAvailable")
            if (wifiCall) out += "VoWiFi"
            // isVolteAvailable needs a privileged permission; IMS registered without
            // wifi calling means the IMS link runs over LTE
            else if (ask("isImsRegistered")) out += "VoLTE"
        }
        return out
    }

    fun toMap(c: Context) = sims(c).map {
        mapOf("slot" to it.slot, "carrier" to it.carrier, "level" to it.level, "type" to it.type, "data" to it.data)
    }
}
