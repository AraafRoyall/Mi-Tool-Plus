package com.maheshtechnicals.mitoolplus.royall.adb.discovery

import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Finds hosts on the current private Wi-Fi/Ethernet subnet that accept a chosen
 * legacy ADB TCP port. An open port is only a discovery hint; ADB authentication
 * and the subsequent connect attempt still determine whether a host is usable.
 */
object RoyallTcpIpDiscovery {
    private const val MAX_HOSTS_PER_SCAN = 512
    private const val MAX_PARALLEL_PROBES = 32
    private const val CONNECT_TIMEOUT_MS = 350

    private data class LocalSubnet(
        val address: Long,
        val prefixLength: Int
    )

    suspend fun scan(port: Int): List<String> = withContext(Dispatchers.IO) {
        require(port in 1..65535) { "Enter a valid TCP/IP port before discovering devices." }

        val subnet = findLocalSubnet()
            ?: throw IOException("Could not identify an active private Wi-Fi or Ethernet subnet. Enter the device IP manually.")

        val hostBits = 32 - subnet.prefixLength
        val hostCount = (1L shl hostBits) - 2L
        if (hostCount <= 0L) return@withContext emptyList()
        if (hostCount > MAX_HOSTS_PER_SCAN) {
            throw IOException("The current subnet contains too many addresses to scan safely. Enter the device IP manually or use a smaller Wi-Fi subnet.")
        }

        val mask = (0xFFFFFFFFL shl hostBits) and 0xFFFFFFFFL
        val network = subnet.address and mask
        val semaphore = Semaphore(MAX_PARALLEL_PROBES)

        coroutineScope {
            (1L..hostCount).map { offset ->
                async {
                    semaphore.withPermit {
                        val candidate = network + offset
                        if (candidate == subnet.address) {
                            null
                        } else {
                            val host = toIpv4String(candidate)
                            if (isPortOpen(host, port)) host else null
                        }
                    }
                }
            }.awaitAll().filterNotNull().sorted()
        }
    }

    private fun findLocalSubnet(): LocalSubnet? {
        val interfaces = runCatching {
            NetworkInterface.getNetworkInterfaces()?.let { Collections.list(it) }.orEmpty()
        }.getOrDefault(emptyList())

        val candidates = interfaces
            .filter { network ->
                runCatching { network.isUp && !network.isLoopback }.getOrDefault(false) &&
                    !network.name.startsWith("tun", ignoreCase = true) &&
                    !network.name.startsWith("rmnet", ignoreCase = true) &&
                    !network.name.startsWith("ccmni", ignoreCase = true) &&
                    !network.name.startsWith("p2p", ignoreCase = true)
            }
            .sortedByDescending { network ->
                network.name.startsWith("wlan", ignoreCase = true) ||
                    network.name.startsWith("wifi", ignoreCase = true) ||
                    network.name.startsWith("eth", ignoreCase = true)
            }

        for (network in candidates) {
            val subnet = network.interfaceAddresses.firstOrNull { entry ->
                val address = entry.address
                address is Inet4Address &&
                    address.isSiteLocalAddress &&
                    !address.isLoopbackAddress &&
                    !address.isLinkLocalAddress &&
                    entry.networkPrefixLength.toInt() in 1..30
            } ?: continue

            val address = subnet.address as Inet4Address
            return LocalSubnet(
                address = address.address.toUnsignedLong(),
                prefixLength = subnet.networkPrefixLength.toInt()
            )
        }
        return null
    }

    private fun ByteArray.toUnsignedLong(): Long =
        fold(0L) { value, byte -> (value shl 8) or (byte.toLong() and 0xFFL) }

    private fun toIpv4String(value: Long): String {
        val bytes = ByteArray(4) { index ->
            (value shr ((3 - index) * 8)).toByte()
        }
        return InetAddress.getByAddress(bytes).hostAddress ?: ""
    }

    private fun isPortOpen(host: String, port: Int): Boolean = try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            true
        }
    } catch (_: Exception) {
        false
    }
}
