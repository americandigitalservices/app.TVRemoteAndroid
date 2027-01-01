package com.americandigitalservices.danstvremote.protocol.apple

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

sealed class BPValue {
    data class Bool(val value: Boolean) : BPValue()
    data class IntVal(val value: Long) : BPValue()
    data class Uid(val value: Int) : BPValue()
    data class Str(val value: String) : BPValue()
    data class Bytes(val value: ByteArray) : BPValue() {
        override fun equals(other: Any?): Boolean = other is Bytes && value.contentEquals(other.value)
        override fun hashCode(): Int = value.contentHashCode()
    }
    data class Arr(val items: List<BPValue>) : BPValue()
    data class Dict(val entries: List<Pair<String, BPValue>>) : BPValue() {
        companion object {
            fun of(vararg pairs: Pair<String, BPValue>) = Dict(pairs.toList())
        }
    }
}

/** Pure-Kotlin `bplist00` reader & writer (AirPlay RTSP plists + RTI KeyedArchiver keyboard payloads). */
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
            if (index !in offsets.indices || depth > 24) return null
            var pos = offsets[index]
            if (pos !in data.indices) return null
            val marker = data[pos++].toInt() and 0xFF
            val type = marker ushr 4
            val info = marker and 0x0F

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
                0x8 -> {
                    val len = info + 1
                    readUIntBE(pos, len)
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

object BPlistWriter {
    fun write(root: BPValue): ByteArray {
        val objects = mutableListOf<Any>()

        fun flatten(value: BPValue): Int {
            val idx = objects.size
            objects.add(value)
            when (value) {
                is BPValue.Arr -> {
                    val refs = value.items.map { flatten(it) }
                    objects[idx] = FlatArr(refs)
                }
                is BPValue.Dict -> {
                    val pairs = value.entries.map { (k, v) -> flatten(BPValue.Str(k)) to flatten(v) }
                    objects[idx] = FlatDict(pairs)
                }
                else -> Unit
            }
            return idx
        }

        val rootIdx = flatten(root)
        val out = ByteArrayOutputStream()
        out.write("bplist00".toByteArray(Charsets.US_ASCII))
        val offsets = IntArray(objects.size)
        val refSize = if (objects.size < 256) 1 else 2

        fun writeIntVal(v: Long) {
            when {
                v in 0..0xFF -> {
                    out.write(0x10); out.write(v.toInt())
                }
                v in 0..0xFFFF -> {
                    out.write(0x11)
                    out.write(ByteBuffer.allocate(2).order(ByteOrder.BIG_ENDIAN).putShort(v.toShort()).array())
                }
                v in 0..0xFFFF_FFFFL -> {
                    out.write(0x12)
                    out.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(v.toInt()).array())
                }
                else -> {
                    out.write(0x13)
                    out.write(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(v).array())
                }
            }
        }

        fun writeCount(marker: Int, count: Int) {
            if (count < 15) {
                out.write(marker or count)
            } else {
                out.write(marker or 0x0F)
                writeIntVal(count.toLong())
            }
        }

        fun writeRef(ref: Int) {
            if (refSize == 1) out.write(ref and 0xFF)
            else {
                out.write((ref ushr 8) and 0xFF)
                out.write(ref and 0xFF)
            }
        }

        for (i in objects.indices) {
            offsets[i] = out.size()
            when (val obj = objects[i]) {
                is BPValue.Bool -> out.write(if (obj.value) 0x09 else 0x08)
                is BPValue.IntVal -> writeIntVal(obj.value)
                is BPValue.Uid -> {
                    out.write(0x80)
                    out.write(obj.value and 0xFF)
                }
                is BPValue.Str -> {
                    val isAscii = obj.value.all { it.code in 0..127 }
                    if (isAscii) {
                        val b = obj.value.toByteArray(Charsets.US_ASCII)
                        writeCount(0x50, b.size)
                        out.write(b)
                    } else {
                        val b = obj.value.toByteArray(Charsets.UTF_16BE)
                        writeCount(0x60, obj.value.length)
                        out.write(b)
                    }
                }
                is BPValue.Bytes -> {
                    writeCount(0x40, obj.value.size)
                    out.write(obj.value)
                }
                is FlatArr -> {
                    writeCount(0xA0, obj.refs.size)
                    obj.refs.forEach { writeRef(it) }
                }
                is FlatDict -> {
                    writeCount(0xD0, obj.pairs.size)
                    obj.pairs.forEach { (kRef, _) -> writeRef(kRef) }
                    obj.pairs.forEach { (_, vRef) -> writeRef(vRef) }
                }
            }
        }

        val offsetTableOffset = out.size().toLong()
        val offsetIntSize = 4
        for (off in offsets) {
            out.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(off).array())
        }

        // 32-byte bplist trailer
        out.write(ByteArray(6))
        out.write(offsetIntSize)
        out.write(refSize)
        out.write(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(objects.size.toLong()).array())
        out.write(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(rootIdx.toLong()).array())
        out.write(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(offsetTableOffset).array())
        return out.toByteArray()
    }

    private class FlatArr(val refs: List<Int>)
    private class FlatDict(val pairs: List<Pair<Int, Int>>)
}

/** RTI KeyedArchiver bplist builder/parser for Apple TV Companion live keyboard (`_tiStart` / `_tiC`). */
object RtiPayloadHelper {
    fun extractSessionUuid(bplistData: ByteArray): ByteArray? {
        val dict = BPlistReader.parseDictionary(bplistData) ?: return null
        val objects = dict["\$objects"] as? List<*> ?: return null
        for (obj in objects) {
            if (obj is Map<*, *>) {
                val raw = obj["NS.uuidbytes"] as? ByteArray
                if (raw != null && raw.size == 16) return raw
            }
        }
        for (obj in objects) {
            if (obj is ByteArray && obj.size == 16) return obj
        }
        return null
    }

    fun buildInputTextPayload(sessionUuid: ByteArray, text: String): ByteArray {
        val root = BPValue.Dict.of(
            "\$version" to BPValue.IntVal(100000),
            "\$archiver" to BPValue.Str("RTIKeyedArchiver"),
            "\$top" to BPValue.Dict.of("textOperations" to BPValue.Uid(1)),
            "\$objects" to BPValue.Arr(
                listOf(
                    BPValue.Str("\$null"),
                    BPValue.Dict.of(
                        "keyboardOutput" to BPValue.Uid(2),
                        "\$class" to BPValue.Uid(7),
                        "targetSessionUUID" to BPValue.Uid(5),
                    ),
                    BPValue.Dict.of(
                        "insertionText" to BPValue.Uid(3),
                        "\$class" to BPValue.Uid(4),
                    ),
                    BPValue.Str(text),
                    BPValue.Dict.of(
                        "\$classname" to BPValue.Str("TIKeyboardOutput"),
                        "\$classes" to BPValue.Arr(listOf(BPValue.Str("TIKeyboardOutput"), BPValue.Str("NSObject"))),
                    ),
                    BPValue.Dict.of(
                        "NS.uuidbytes" to BPValue.Bytes(sessionUuid),
                        "\$class" to BPValue.Uid(6),
                    ),
                    BPValue.Dict.of(
                        "\$classname" to BPValue.Str("NSUUID"),
                        "\$classes" to BPValue.Arr(listOf(BPValue.Str("NSUUID"), BPValue.Str("NSObject"))),
                    ),
                    BPValue.Dict.of(
                        "\$classname" to BPValue.Str("RTITextOperations"),
                        "\$classes" to BPValue.Arr(listOf(BPValue.Str("RTITextOperations"), BPValue.Str("NSObject"))),
                    ),
                )
            ),
        )
        return BPlistWriter.write(root)
    }

    fun buildClearTextPayload(sessionUuid: ByteArray): ByteArray {
        val root = BPValue.Dict.of(
            "\$version" to BPValue.IntVal(100000),
            "\$archiver" to BPValue.Str("RTIKeyedArchiver"),
            "\$top" to BPValue.Dict.of("textOperations" to BPValue.Uid(1)),
            "\$objects" to BPValue.Arr(
                listOf(
                    BPValue.Str("\$null"),
                    BPValue.Dict.of(
                        "\$class" to BPValue.Uid(7),
                        "targetSessionUUID" to BPValue.Uid(5),
                        "keyboardOutput" to BPValue.Uid(2),
                        "textToAssert" to BPValue.Uid(4),
                    ),
                    BPValue.Dict.of("\$class" to BPValue.Uid(3)),
                    BPValue.Dict.of(
                        "\$classname" to BPValue.Str("TIKeyboardOutput"),
                        "\$classes" to BPValue.Arr(listOf(BPValue.Str("TIKeyboardOutput"), BPValue.Str("NSObject"))),
                    ),
                    BPValue.Str(""),
                    BPValue.Dict.of(
                        "NS.uuidbytes" to BPValue.Bytes(sessionUuid),
                        "\$class" to BPValue.Uid(6),
                    ),
                    BPValue.Dict.of(
                        "\$classname" to BPValue.Str("NSUUID"),
                        "\$classes" to BPValue.Arr(listOf(BPValue.Str("NSUUID"), BPValue.Str("NSObject"))),
                    ),
                    BPValue.Dict.of(
                        "\$classname" to BPValue.Str("RTITextOperations"),
                        "\$classes" to BPValue.Arr(listOf(BPValue.Str("RTITextOperations"), BPValue.Str("NSObject"))),
                    ),
                )
            ),
        )
        return BPlistWriter.write(root)
    }
}
