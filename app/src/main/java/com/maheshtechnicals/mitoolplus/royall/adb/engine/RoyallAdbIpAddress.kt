package com.maheshtechnicals.mitoolplus.royall.adb.engine

import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

internal object RoyallAdbIpAddress {

    fun normalize(raw: String): String? {
        val host = raw.trim().removePrefix("[").removeSuffix("]")
        if (host.isBlank() || host.length > 45 || host.contains('%')) return null

        if (host.contains(':')) {
            val address = runCatching { InetAddress.getByName(host) }.getOrNull()
            return host.takeIf { address is Inet6Address }
        }

        val octets = host.split('.')
        if (octets.size != 4) return null
        val valid = octets.all { octet ->
            octet.isNotEmpty() &&
                octet.length <= 3 &&
                octet.all(Char::isDigit) &&
                (octet.toIntOrNull()?.let { it in 0..255 } == true)
        }
        return host.takeIf { valid }
    }

    fun isValid(raw: String): Boolean = normalize(raw) != null

    suspend fun isTcpPortOpen(host: String, port: Int, timeoutMs: Int = 900): Boolean =
        withContext(Dispatchers.IO) {
            val socket = Socket()
            try {
                runInterruptible(Dispatchers.IO) {
                    socket.connect(InetSocketAddress(host, port), timeoutMs)
                }
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            } finally {
                runCatching { socket.close() }
            }
        }
}
