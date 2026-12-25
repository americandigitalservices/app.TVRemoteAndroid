package com.americandigitalservices.danstvremote.protocol.common

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

object WakeOnLan {
    fun buildMagicPacket(macAddress: String): ByteArray? {
        val hex = macAddress.replace(":", "").replace("-", "").trim()
        if (hex.length != 12) return null
        val mac = ByteArray(6)
        for (i in 0 until 6) {
            val byteVal = hex.substring(i * 2, i * 2 + 2).toIntOrNull(16) ?: return null
            mac[i] = byteVal.toByte()
        }
        val packet = ByteArray(102)
        for (i in 0 until 6) packet[i] = 0xFF.toByte()
        for (rep in 0 until 16) {
            System.arraycopy(mac, 0, packet, 6 + rep * 6, 6)
        }
        return packet
    }

    suspend fun send(macAddress: String, host: String? = null): Boolean = withContext(Dispatchers.IO) {
        val magic = buildMagicPacket(macAddress) ?: return@withContext false
        val targets = mutableListOf("255.255.255.255")
        if (!host.isNullOrBlank()) {
            val parts = host.trim().split(".")
            if (parts.size == 4) {
                targets.add("${parts[0]}.${parts[1]}.${parts[2]}.255")
            }
        }
        runCatching {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                for (target in targets.distinct()) {
                    val addr = InetAddress.getByName(target)
                    socket.send(DatagramPacket(magic, magic.size, addr, 9))
                }
            }
            true
        }.getOrDefault(false)
    }
}
