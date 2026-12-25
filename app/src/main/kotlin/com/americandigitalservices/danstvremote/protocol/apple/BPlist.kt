package com.americandigitalservices.danstvremote.protocol.apple

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Lightweight pure-Kotlin `bplist00` reader for AirPlay `/info` binary property lists. */
object BPlistReader {
    fun parseDictionary(data: ByteArray): Map<String, Any?>? {
        if (data.size < 40) return null
        val header = String(data, 0, 8, Charsets.US_ASCII)
        if (header != "bplist00") return null

        val trailer = ByteBuffer.wrap(data, data.size - 32, 32).order(ByteOrder.BIG_ENDIAN)
        trailer.position(trailer.position() + 6)
        val offsetIntSize = trailer.get().toInt() and 0xFF
        val objectRefSize = trailer.get().toInt() and 0xFF
        val numObjects = trailer.long.toInt()
        val topObject = trailer.long.toInt()
        val offsetTableOffset = trailer.long.toInt()
        if (numObjects <= 0 || offsetTableOffset + numObjects * offsetIntSize > data.size - 32) return null

        fun readUIntBE(pos: Int, size: Int): Int {
            var v = 0
            for (i in 0 until size) v = (v shl 8) or (data[pos + i].toInt() and 0xFF)
            return v
        }

        val offsets = IntArray(numObjects) { i ->
            readUIntBE(offsetTableOffset + i * offsetIntSize, offsetIntSize)
        }

        fun readObject(index: Int, depth: Int = 0): Any? {
            if (index !in offsets.indices || depth > 16) return null
            var pos = offsets[index]
            if (pos !in data.indices) return null
            val marker = data[pos++].toInt() and 0xFF
            val type = marker ushr 4
            var info = marker and 0x0F

            fun readIntCount(): Int {
                if (info < 0x0F) return info
                val intMarker = data[pos++].toInt() and 0xFF
                val countBytes = 1 shl (intMarker and 0x0F)
                val v = readUIntBE(pos, countBytes)
                pos += countBytes
                return v
            }

            return when (type) {
                0x0 -> when (info) {
                    0x8 -> false
                    0x9 -> true
                    else -> null
                }
                0x1 -> {
                    val size = 1 shl info
                    var v = 0L
                    for (i in 0 until size) v = (v shl 8) or (data[pos + i].toLong() and 0xFF)
                    v
                }
                0x4 -> {
                    val len = readIntCount()
                    data.copyOfRange(pos, minOf(data.size, pos + len))
                }
                0x5 -> {
                    val len = readIntCount()
                    String(data, pos, minOf(len, data.size - pos), Charsets.US_ASCII)
                }
                0x6 -> {
                    val chars = readIntCount()
                    String(data, pos, minOf(chars * 2, data.size - pos), Charsets.UTF_16BE)
                }
                0xA -> {
                    val count = readIntCount()
                    List(count) { i ->
                        val ref = readUIntBE(pos + i * objectRefSize, objectRefSize)
                        readObject(ref, depth + 1)
                    }
                }
                0xD -> {
                    val count = readIntCount()
                    val map = linkedMapOf<String, Any?>()
                    for (i in 0 until count) {
                        val kRef = readUIntBE(pos + i * objectRefSize, objectRefSize)
                        val vRef = readUIntBE(pos + (count + i) * objectRefSize, objectRefSize)
                        val k = readObject(kRef, depth + 1)?.toString() ?: continue
                        map[k] = readObject(vRef, depth + 1)
                    }
                    map
                }
                else -> null
            }
        }

        @Suppress("UNCHECKED_CAST")
        return readObject(topObject) as? Map<String, Any?>
    }
}
