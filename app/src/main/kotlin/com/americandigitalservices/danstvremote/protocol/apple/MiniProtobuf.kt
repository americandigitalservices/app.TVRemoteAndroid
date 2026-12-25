package com.americandigitalservices.danstvremote.protocol.apple

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

object ProtoVarint {
    fun encode(value: Long): ByteArray {
        val out = ByteArrayOutputStream()
        var v = value
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                out.write(v.toInt())
                return out.toByteArray()
            }
            out.write(((v and 0x7FL) or 0x80L).toInt())
            v = v ushr 7
        }
    }

    fun decode(data: ByteArray, offset: Int = 0): Pair<Long, Int>? {
        var result = 0L
        var shift = 0
        var pos = offset
        while (pos < data.size && shift < 64) {
            val b = data[pos++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) return result to pos
            shift += 7
        }
        return null
    }
}

class ProtoWriter {
    private val out = ByteArrayOutputStream()
    fun toByteArray(): ByteArray = out.toByteArray()

    fun writeVarintField(field: Int, value: Long) {
        out.write(ProtoVarint.encode(((field shl 3) or 0).toLong()))
        out.write(ProtoVarint.encode(value))
    }

    fun writeString(field: Int, value: String) = writeBytes(field, value.toByteArray(Charsets.UTF_8))

    fun writeBytes(field: Int, value: ByteArray) {
        out.write(ProtoVarint.encode(((field shl 3) or 2).toLong()))
        out.write(ProtoVarint.encode(value.size.toLong()))
        out.write(value)
    }

    fun writeDouble(field: Int, value: Double) {
        out.write(ProtoVarint.encode(((field shl 3) or 1).toLong()))
        out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putDouble(value).array())
    }

    fun writeMessage(field: Int, block: ProtoWriter.() -> Unit) {
        val sub = ProtoWriter().apply(block)
        writeBytes(field, sub.toByteArray())
    }
}

class ProtoReader(private val data: ByteArray) {
    sealed class FieldValue {
        data class Varint(val value: Long) : FieldValue()
        data class Bytes(val value: ByteArray) : FieldValue()
        data class Fixed64(val value: Long) : FieldValue()
        data class Fixed32(val value: Int) : FieldValue()
    }

    private val fields = linkedMapOf<Int, MutableList<FieldValue>>()

    init {
        var pos = 0
        while (pos < data.size) {
            val (tag, next) = ProtoVarint.decode(data, pos) ?: break
            pos = next
            val fieldNum = (tag ushr 3).toInt()
            val wire = (tag and 7L).toInt()
            val value: FieldValue = when (wire) {
                0 -> {
                    val (v, p) = ProtoVarint.decode(data, pos) ?: break
                    pos = p
                    FieldValue.Varint(v)
                }
                1 -> {
                    if (pos + 8 > data.size) break
                    val v = ByteBuffer.wrap(data, pos, 8).order(ByteOrder.LITTLE_ENDIAN).long
                    pos += 8
                    FieldValue.Fixed64(v)
                }
                2 -> {
                    val (len, p) = ProtoVarint.decode(data, pos) ?: break
                    val end = p + len.toInt()
                    if (len < 0 || end > data.size) break
                    val slice = data.copyOfRange(p, end)
                    pos = end
                    FieldValue.Bytes(slice)
                }
                5 -> {
                    if (pos + 4 > data.size) break
                    val v = ByteBuffer.wrap(data, pos, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    pos += 4
                    FieldValue.Fixed32(v)
                }
                else -> break
            }
            fields.getOrPut(fieldNum) { mutableListOf() }.add(value)
        }
    }

    fun firstInt(field: Int): Long? = (fields[field]?.firstOrNull() as? FieldValue.Varint)?.value
    fun firstString(field: Int): String? = (fields[field]?.firstOrNull() as? FieldValue.Bytes)?.value?.toString(Charsets.UTF_8)
    fun firstBytes(field: Int): ByteArray? = (fields[field]?.firstOrNull() as? FieldValue.Bytes)?.value
    fun firstDouble(field: Int): Double? = (fields[field]?.firstOrNull() as? FieldValue.Fixed64)?.let {
        java.lang.Double.longBitsToDouble(it.value)
    }
}
