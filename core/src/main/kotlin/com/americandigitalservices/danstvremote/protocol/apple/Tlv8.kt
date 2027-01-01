package com.americandigitalservices.danstvremote.protocol.apple

import java.io.ByteArrayOutputStream

enum class TlvTag(val byte: Int) {
    METHOD(0x00),
    IDENTIFIER(0x01),
    SALT(0x02),
    PUBLIC_KEY(0x03),
    PROOF(0x04),
    ENCRYPTED_DATA(0x05),
    SEQ_NO(0x06),
    ERROR(0x07),
    RETRY_DELAY(0x08),
    CERTIFICATE(0x09),
    SIGNATURE(0x0A),
    PERMISSIONS(0x0B),
    FRAGMENT_DATA(0x0C),
    FRAGMENT_LAST(0x0D),
    NAME(0x11),
    FLAGS(0x13),
}

object Tlv8 {
    fun write(items: List<Pair<TlvTag, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        for ((tag, value) in items) {
            if (value.isEmpty()) {
                out.write(tag.byte)
                out.write(0)
            } else {
                var offset = 0
                while (offset < value.size) {
                    val chunk = minOf(255, value.size - offset)
                    out.write(tag.byte)
                    out.write(chunk)
                    out.write(value, offset, chunk)
                    offset += chunk
                }
            }
        }
        return out.toByteArray()
    }

    fun read(data: ByteArray): Map<Int, ByteArray> {
        val result = linkedMapOf<Int, ByteArrayOutputStream>()
        var pos = 0
        while (pos + 2 <= data.size) {
            val tag = data[pos].toInt() and 0xFF
            val len = data[pos + 1].toInt() and 0xFF
            pos += 2
            val end = minOf(data.size, pos + len)
            val stream = result.getOrPut(tag) { ByteArrayOutputStream() }
            if (end > pos) stream.write(data, pos, end - pos)
            pos = end
        }
        return result.mapValues { it.value.toByteArray() }
    }
}
