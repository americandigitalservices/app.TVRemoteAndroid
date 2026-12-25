package com.americandigitalservices.danstvremote.protocol.apple

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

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

    fun writeBool(field: Int, value: Boolean) = writeVarintField(field, if (value) 1L else 0L)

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
    fun firstBool(field: Int): Boolean? = firstInt(field)?.let { it != 0L }
    fun firstString(field: Int): String? = (fields[field]?.firstOrNull() as? FieldValue.Bytes)?.value?.toString(Charsets.UTF_8)
    fun firstBytes(field: Int): ByteArray? = (fields[field]?.firstOrNull() as? FieldValue.Bytes)?.value
    fun allBytes(field: Int): List<ByteArray> = fields[field].orEmpty().mapNotNull { (it as? FieldValue.Bytes)?.value }
    fun firstDouble(field: Int): Double? = (fields[field]?.firstOrNull() as? FieldValue.Fixed64)?.let {
        java.lang.Double.longBitsToDouble(it.value)
    }
    fun firstFloat(field: Int): Float? = (fields[field]?.firstOrNull() as? FieldValue.Fixed32)?.let {
        java.lang.Float.intBitsToFloat(it.value)
    }
}

// MARK: - MediaRemote Protocol (MRP) Message Builders & Decoders

object MrpMessageType {
    const val SEND_COMMAND = 1L
    const val SET_STATE = 4L
    const val SEND_HID_EVENT = 8L
    const val DEVICE_INFO = 15L
    const val CLIENT_UPDATES_CONFIG = 16L
    const val KEYBOARD_MESSAGE = 23L
    const val GET_KEYBOARD_SESSION = 24L
    const val PLAYBACK_QUEUE_REQUEST = 32L
    const val SET_CONNECTION_STATE = 38L
    const val SET_NOW_PLAYING_CLIENT = 46L
    const val SET_NOW_PLAYING_PLAYER = 47L
    const val REMOVE_CLIENT = 53L
    const val REMOVE_PLAYER = 54L
    const val UPDATE_CLIENT = 55L
    const val UPDATE_CONTENT_ITEM = 56L
    const val UPDATE_CONTENT_ITEM_ARTWORK = 57L
}

object MrpMessageBuilder {
    fun wrap(
        type: Long,
        identifier: String? = UUID.randomUUID().toString().uppercase(),
        extensionField: Int? = null,
        extensionBody: (ProtoWriter.() -> Unit)? = null,
    ): ByteArray = ProtoWriter().apply {
        writeVarintField(1, type)
        if (identifier != null) writeString(2, identifier)
        writeVarintField(4, 0L)
        writeString(85, UUID.randomUUID().toString().uppercase())
        if (extensionField != null && extensionBody != null) {
            writeMessage(extensionField, extensionBody)
        }
    }.toByteArray()

    fun deviceInfo(name: String, clientIdentifier: String): ByteArray =
        wrap(MrpMessageType.DEVICE_INFO, extensionField = 20) {
            writeString(1, clientIdentifier)
            writeString(2, name)
            writeString(3, "Android")
            writeString(4, "21E213")
            writeString(5, "com.apple.TVRemote")
            writeString(6, "344.28")
            writeVarintField(7, 1)
            writeVarintField(8, 108)
            writeBool(9, true)
            writeBool(10, true)
            writeString(12, "com.apple.TVMusic")
            writeBool(13, true)
            writeBool(14, true)
            writeBool(15, true)
            writeVarintField(17, 2)
            writeVarintField(21, 1)
            writeVarintField(22, 1)
        }

    fun setConnectionStateConnected(): ByteArray =
        wrap(MrpMessageType.SET_CONNECTION_STATE, identifier = null, extensionField = 42) {
            writeVarintField(1, 2)
        }

    fun clientUpdatesConfig(): ByteArray =
        wrap(MrpMessageType.CLIENT_UPDATES_CONFIG, extensionField = 21) {
            writeBool(1, true)
            writeBool(2, true)
            writeBool(3, true)
            writeBool(4, true)
            writeBool(5, true)
        }

    fun getKeyboardSession(): ByteArray = wrap(MrpMessageType.GET_KEYBOARD_SESSION)

    fun playbackQueueRequest(location: Int, width: Double = 300.0, height: Double = 300.0): ByteArray =
        wrap(MrpMessageType.PLAYBACK_QUEUE_REQUEST, extensionField = 37) {
            writeVarintField(1, location.toLong())
            writeVarintField(2, 1)
            writeBool(3, true)
            writeDouble(4, width)
            writeDouble(5, height)
            writeBool(13, true)
            writeBool(15, true)
        }

    fun seekToPosition(positionSeconds: Double): ByteArray =
        wrap(MrpMessageType.SEND_COMMAND, extensionField = 6) {
            writeVarintField(1, 45)
            writeMessage(2) {
                writeDouble(9, positionSeconds)
            }
        }

    fun sendMediaCommand(commandId: Long): ByteArray =
        wrap(MrpMessageType.SEND_COMMAND, extensionField = 6) {
            writeVarintField(1, commandId)
        }

    fun sendHidEvent(usagePage: Int, usage: Int, down: Boolean): ByteArray {
        val absTime = byteArrayOf(0x43, 0x89.toByte(), 0x22, 0xCF.toByte(), 0x08, 0x02, 0x00, 0x00)
        val padding = byteArrayOf(
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x02, 0x00, 0x00, 0x00, 0x20, 0x00, 0x00, 0x00,
            0x03, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00,
        )
        val payload = byteArrayOf(
            ((usagePage ushr 8) and 0xFF).toByte(),
            (usagePage and 0xFF).toByte(),
            ((usage ushr 8) and 0xFF).toByte(),
            (usage and 0xFF).toByte(),
            0x00,
            if (down) 0x01 else 0x00,
        )
        val trailer = byteArrayOf(0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00)
        return wrap(MrpMessageType.SEND_HID_EVENT, identifier = null, extensionField = 13) {
            writeBytes(1, absTime + padding + payload + trailer)
        }
    }
}

data class MrpContentMetadata(
    var title: String? = null,
    var subtitle: String? = null,
    var albumName: String? = null,
    var trackArtistName: String? = null,
    var seriesName: String? = null,
    var duration: Double? = null,
    var elapsedTime: Double? = null,
    var elapsedTimeTimestamp: Double? = null,
    var playbackRate: Float? = null,
    var mediaType: Long? = null,
    var artworkAvailable: Boolean? = null,
) {
    fun mergeFrom(other: MrpContentMetadata) {
        other.title?.let { title = it }
        other.subtitle?.let { subtitle = it }
        other.albumName?.let { albumName = it }
        other.trackArtistName?.let { trackArtistName = it }
        other.seriesName?.let { seriesName = it }
        other.duration?.let { duration = it }
        other.elapsedTime?.let { elapsedTime = it }
        other.elapsedTimeTimestamp?.let { elapsedTimeTimestamp = it }
        other.playbackRate?.let { playbackRate = it }
        other.mediaType?.let { mediaType = it }
        other.artworkAvailable?.let { artworkAvailable = it }
    }

    companion object {
        fun parse(data: ByteArray): MrpContentMetadata {
            val r = ProtoReader(data)
            return MrpContentMetadata(
                title = r.firstString(1),
                subtitle = r.firstString(2),
                albumName = r.firstString(6),
                trackArtistName = r.firstString(7),
                duration = r.firstDouble(14),
                artworkAvailable = r.firstBool(19),
                elapsedTime = r.firstDouble(35),
                playbackRate = r.firstFloat(39),
                seriesName = r.firstString(63),
                mediaType = r.firstInt(64),
                elapsedTimeTimestamp = r.firstDouble(74),
            )
        }

        fun parseNowPlayingInfo(data: ByteArray): MrpContentMetadata {
            val r = ProtoReader(data)
            return MrpContentMetadata(
                albumName = r.firstString(1),
                trackArtistName = r.firstString(2),
                duration = r.firstDouble(3),
                elapsedTime = r.firstDouble(4),
                playbackRate = r.firstFloat(6),
                title = r.firstString(9),
                elapsedTimeTimestamp = r.firstDouble(10),
            )
        }
    }
}

data class MrpContentItem(
    val identifier: String,
    var metadata: MrpContentMetadata,
    var artworkData: ByteArray? = null,
) {
    companion object {
        fun parse(data: ByteArray): MrpContentItem {
            val r = ProtoReader(data)
            return MrpContentItem(
                identifier = r.firstString(1).orEmpty(),
                metadata = r.firstBytes(2)?.let { MrpContentMetadata.parse(it) } ?: MrpContentMetadata(),
                artworkData = r.firstBytes(3),
            )
        }
    }
}

data class MrpPlayerPath(
    val clientBundleId: String,
    val clientDisplayName: String?,
    val playerId: String,
) {
    companion object {
        fun parse(data: ByteArray): MrpPlayerPath {
            val r = ProtoReader(data)
            val clientReader = r.firstBytes(2)?.let { ProtoReader(it) }
            val playerReader = r.firstBytes(3)?.let { ProtoReader(it) }
            return MrpPlayerPath(
                clientBundleId = clientReader?.firstString(2).orEmpty(),
                clientDisplayName = clientReader?.firstString(7),
                playerId = playerReader?.firstString(1)?.ifEmpty { "MediaRemote-DefaultPlayer" }
                    ?: "MediaRemote-DefaultPlayer",
            )
        }
    }
}
