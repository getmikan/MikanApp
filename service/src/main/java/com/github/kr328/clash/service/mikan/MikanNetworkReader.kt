package com.github.kr328.clash.service.mikan

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.getSystemService
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.service.mikan.MikanNetworkMapping.Transport

/**
 * The network of a reach report as the system tells it without a location permission (contract
 * 4.6): which kind of network carries the traffic outside the VPN, and the data SIM's operator and
 * country. Nothing else is read: no SSID, BSSID, address, cell or device identifier.
 */
internal class MikanNetworkReader(private val context: Context) {
    fun read(): MikanNetwork? {
        val transport = transport()
        return try {
            val telephony = telephony()
            if (transport == Transport.Cellular) {
                MikanNetworkMapping.of(
                    transport,
                    telephony?.networkOperator,
                    telephony?.networkOperatorName,
                    telephony?.networkCountryIso,
                )
            } else {
                MikanNetworkMapping.of(transport, null, null, telephony?.networkCountryIso)
            }
        } catch (e: SecurityException) {
            Log.w("mikan: the network's operator is not readable (${e.javaClass.simpleName})")
            null
        }
    }

    /** A validated Wi-Fi or Ethernet network wins over a cellular one; the VPN's own is never counted. */
    @Suppress("DEPRECATION") // allNetworks: the one call that lists every network on API 23 to 36.
    private fun transport(): Transport {
        val connectivity = context.getSystemService<ConnectivityManager>() ?: return Transport.Unknown
        var cellular = false
        for (network in connectivity.allNetworks) {
            val caps = connectivity.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
            val local = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            if (local && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return Transport.Wifi
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) cellular = true
        }
        return if (cellular) Transport.Cellular else Transport.Unknown
    }

    /** The data SIM's view of the network; the default one before API 24 or without a data SIM. */
    private fun telephony(): TelephonyManager? {
        val default = context.getSystemService<TelephonyManager>() ?: return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return default
        val data = SubscriptionManager.getDefaultDataSubscriptionId()
        if (data == SubscriptionManager.INVALID_SUBSCRIPTION_ID) return default
        return default.createForSubscriptionId(data)
    }
}
