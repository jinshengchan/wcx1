package com.Johnny.wcx.features.items.chat

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.Johnny.wcx.preferences.WePrefs
import com.Johnny.wcx.utils.HostInfo

internal object AutoCacheNetwork {
    var wifiOnly by WePrefs.prefOption("autocache_wifi_only", false)

    fun canDownload(): Boolean {
        if (!wifiOnly) return true
        return try {
            val manager = HostInfo.application.getSystemService(ConnectivityManager::class.java) ?: return false
            val network = manager.activeNetwork ?: return false
            manager.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        } catch (_: SecurityException) {
            false
        }
    }
}
