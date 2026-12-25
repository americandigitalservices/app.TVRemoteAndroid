package com.americandigitalservices.danstvremote.protocol.apple

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

sealed class OpackValue {
    data object Null : OpackValue()
    data class Bool(val value: Boolean) : OpackValue()
    data class IntVal(val value: Long) : OpackValue()
    data class DoubleVal(val value: Double) : OpackValue()
    data class Str(val value: String) : OpackValue()
    data class Bytes(val value: ByteArray) : OpackValue() {
        override fun equals(other: Any?): Boolean = other is Bytes && value.contentEquals(other.value)
        override fun hashCode(): Int = value.contentHashCode()
    }
    data class UuidVal(val value: UUID) : OpackValue()
    data class Arr(val items: List<OpackValue>) : OpackValue()
    data class Dict(val entries: Map<String, OpackValue>) : OpackValue()
}

/** Apple OPACK binary codec used by Companion Link (:49153). */
object Opack {
    fun pack(value: OpackValue): ByteArray {
        val out = ByteArrayOutputStream()
        writeValue(value, out)
        return out.toByteArray()
    }

    private fun writeValue(value: OpackValue, out: ByteArrayOutputStream) {
        when (value) {
            is OpackValue.Null -> out.write(0x04)
            is OpackValue.Bool -> out.write(if (value.value) 0x01 else 0x02)
            is OpackValue.IntVal -> writeInt(value.value, out)
            is OpackValue.DoubleVal -> {
                out.write(0x36)
                out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putDouble(value.value).array())
            }
            is OpackValue.UuidVal -> {
                out.write(0x05)
                val buf = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
                buf.putLong(value.value.mostSignificantBits)
                buf.putLong(value.value.leastSignificantBits)
                out.write(buf.array())
            }
            is OpackValue.Str -> {
                val b = value.value.toByteArray(Charsets.UTF_8)
                writeTaggedLength(0x40, 0x61, b.size, out)
                out.write(b)
            }
            is OpackValue.Bytes -> {
                writeTaggedLength(0x70, 0x91, value.value.size, out)
                out.write(value.value)
            }
            is OpackValue.Arr -> {
                if (value.items.size < 15) {
                    out.write(0xD0 or value.items.size)
                    value.items.forEach { writeValue(it, out) }
                } else {
                    out.write(0xDF)
                    value.items.forEach { writeValue(it, out) }
                    out.write(0x03)
                }
            }
            is OpackValue.Dict -> {
                if (value.entries.size < 15) {
                    out.write(0xE0 or value.entries.size)
                    value.entries.forEach { (k, v) ->
                        writeValue(OpackValue.Str(k), out)
                        writeValue(v, out)
                    }
                } else {
                    out.write(0xEF)
                    value.entries.forEach { (k, v) ->
                        writeValue(OpackValue.Str(k), out)
                        writeValue(v, out)
                    }
                    out.write(0x03)
                }
            }
        }
    }

    private fun writeInt(v: Long, out: ByteArrayOutputStream) {
        when {
            v in 0..39 -> out.write((0x08 + v).toInt())
            v in -128..127 -> {
                out.write(0x30)
                out.write(v.toInt() and 0xFF)
            }
            v in Short.MIN_VALUE..Short.MAX_VALUE -> {
                out.write(0x31)
                out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array())
            }
            v in Int.MIN_VALUE..Int.MAX_VALUE -> {
                out.write(0x32)
                out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v.toInt()).array())
            }
            else -> {
                out.write(0x33)
                out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())
            }
        }
    }

    private fun writeTaggedLength(shortBase: Int, extBase: Int, len: Int, out: ByteArrayOutputStream) {
        when {
            len <= 0x20 -> out.write(shortBase + len)
            len <= 0xFF -> {
                out.write(extBase)
                out.write(len)
            }
            len <= 0xFFFF -> {
                out.write(extBase + 1)
                out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(len.toShort()).array())
            }
            else -> {
                out.write(extBase + 2)
                out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(len).array())
            }
        }
    }

    fun unpack(data: ByteArray): OpackValue {
        val state = ReaderState(data)
        return readValue(state)
    }

    private class ReaderState(val data: ByteArray) {
        var pos = 0
        val objects = mutableListOf<OpackValue>()
        fun readU8(): Int = data[pos++].toInt() and 0xFF
        fun readBytes(n: Int): ByteArray {
            val slice = data.copyOfRange(pos, pos + n)
            pos += n
            return slice
        }
    }

    private fun readValue(s: ReaderState): OpackValue {
        val tag = s.readU8()
        return when {
            tag == 0x01 -> OpackValue.Bool(true)
            tag == 0x02 -> OpackValue.Bool(false)
            tag == 0x04 -> OpackValue.Null
            tag == 0x05 -> {
                val b = ByteBuffer.wrap(s.readBytes(16)).order(ByteOrder.BIG_ENDIAN)
                OpackValue.UuidVal(UUID(b.long, b.long)).also { s.objects.add(it) }
            }
            tag in 0x08..0x2F -> OpackValue.IntVal((tag - 0x08).toLong())
            tag == 0x30 -> OpackValue.IntVal(s.readU8().toByte().toLong())
            tag == 0x31 -> OpackValue.IntVal(ByteBuffer.wrap(s.readBytes(2)).order(ByteOrder.LITTLE_ENDIAN).short.toLong())
            tag == 0x32 -> OpackValue.IntVal(ByteBuffer.wrap(s.readBytes(4)).order(ByteOrder.LITTLE_ENDIAN).int.toLong())
            tag == 0x33 -> OpackValue.IntVal(ByteBuffer.wrap(s.readBytes(8)).order(ByteOrder.LITTLE_ENDIAN).long)
            tag == 0x35 -> OpackValue.DoubleVal(ByteBuffer.wrap(s.readBytes(4)).order(ByteOrder.LITTLE_ENDIAN).float.toDouble())
            tag == 0x36 -> OpackValue.DoubleVal(ByteBuffer.wrap(s.readBytes(8)).order(ByteOrder.LITTLE_ENDIAN).double)
            tag in 0x40..0x60 -> OpackValue.Str(s.readBytes(tag - 0x40).toString(Charsets.UTF_8)).also { s.objects.add(it) }
            tag in 0x61..0x64 -> {
                val len = readLittleEndianLen(s, 1 shl (tag - 0x61))
                OpackValue.Str(s.readBytes(len).toString(Charsets.UTF_8)).also { s.objects.add(it) }
            }
            tag in 0x70..0x90 -> OpackValue.Bytes(s.readBytes(tag - 0x70)).also { s.objects.add(it) }
            tag in 0x91..0x94 -> {
                val len = readLittleEndianLen(s, 1 shl (tag - 0x91))
                OpackValue.Bytes(s.readBytes(len)).also { s.objects.add(it) }
            }
            tag in 0xA0..0xC0 -> s.objects[tag - 0xA0]
            tag in 0xC1..0xC4 -> s.objects[readLittleEndianLen(s, 1 shl (tag - 0xC1))]
            tag in 0xD0..0xDF -> {
                val list = mutableListOf<OpackValue>()
                if (tag == 0xDF) {
                    while (s.pos < s.data.size && (s.data[s.pos].toInt() and 0xFF) != 0x03) {
                        list.add(readValue(s))
                    }
                    if (s.pos < s.data.size) s.pos++
                } else {
                    repeat(tag - 0xD0) { list.add(readValue(s)) }
                }
                OpackValue.Arr(list)
            }
            tag in 0xE0..0xEF -> {
                val map = linkedMapOf<String, OpackValue>()
                if (tag == 0xEF) {
                    while (s.pos < s.data.size && (s.data[s.pos].toInt() and 0xFF) != 0x03) {
                        val k = (readValue(s) as? OpackValue.Str)?.value ?: ""
                        map[k] = readValue(s)
                    }
                    if (s.pos < s.data.size) s.pos++
                } else {
                    repeat(tag - 0xE0) {
                        val k = (readValue(s) as? OpackValue.Str)?.value ?: ""
                        map[k] = readValue(s)
                    }
                }
                OpackValue.Dict(map)
            }
            else -> throw IllegalArgumentException("Unsupported OPACK tag: 0x${tag.toString(16)}")
        }
    }

    private fun readLittleEndianLen(s: ReaderState, byteCount: Int): Int {
        var v = 0
        for (i in 0 until byteCount) {
            v = v or (s.readU8() shl (8 * i))
        }
        return v
    }
}
