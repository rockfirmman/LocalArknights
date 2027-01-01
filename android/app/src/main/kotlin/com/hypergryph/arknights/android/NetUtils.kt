package com.hypergryph.arknights.android

import java.net.Inet4Address
import java.net.NetworkInterface

object NetUtils {

    /** 取本机局域网 IPv4（优先 wlan/wifi 网卡，其次其它非回环私有地址）。 */
    @JvmStatic
    fun lanIpv4(): String? {
        try {
            var fallback: String? = null
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return null
            for (nif in java.util.Collections.list(ifaces)) {
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name.lowercase()
                for (addr in java.util.Collections.list(nif.inetAddresses)) {
                    if (addr !is Inet4Address || addr.isLoopbackAddress) continue
                    val ip = addr.hostAddress ?: continue
                    if (ip.startsWith("169.254.")) continue
                    if (name.startsWith("wlan") || name.contains("wifi")) {
                        return ip
                    }
                    if (fallback == null && (ip.startsWith("192.168.") || ip.startsWith("10.") || is172Private(ip))) {
                        fallback = ip
                    }
                }
            }
            return fallback
        } catch (_: Throwable) {
            return null
        }
    }

    private fun is172Private(ip: String): Boolean {
        if (!ip.startsWith("172.")) return false
        val second = ip.split(".").getOrNull(1)?.toIntOrNull() ?: return false
        return second in 16..31
    }
}
