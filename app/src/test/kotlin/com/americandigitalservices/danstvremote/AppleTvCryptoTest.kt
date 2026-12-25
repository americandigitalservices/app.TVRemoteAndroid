package com.americandigitalservices.danstvremote

import com.americandigitalservices.danstvremote.protocol.apple.AirPlayMrpClient
import com.americandigitalservices.danstvremote.protocol.apple.BPValue
import com.americandigitalservices.danstvremote.protocol.apple.BPlistReader
import com.americandigitalservices.danstvremote.protocol.apple.BPlistWriter
import com.americandigitalservices.danstvremote.protocol.apple.CompanionClient
import com.americandigitalservices.danstvremote.protocol.apple.CompanionFrameCipher
import com.americandigitalservices.danstvremote.protocol.apple.HapCrypto
import com.americandigitalservices.danstvremote.protocol.apple.HapSession
import com.americandigitalservices.danstvremote.protocol.apple.HapSrpClient
import com.americandigitalservices.danstvremote.protocol.apple.MrpMessageBuilder
import com.americandigitalservices.danstvremote.protocol.apple.MrpMessageType
import com.americandigitalservices.danstvremote.protocol.apple.Opack
import com.americandigitalservices.danstvremote.protocol.apple.OpackValue
import com.americandigitalservices.danstvremote.protocol.apple.ProtoReader
import com.americandigitalservices.danstvremote.protocol.apple.ProtoVarint
import com.americandigitalservices.danstvremote.protocol.apple.ProtoWriter
import com.americandigitalservices.danstvremote.protocol.apple.RtiPayloadHelper
import com.americandigitalservices.danstvremote.protocol.apple.Tlv8
import com.americandigitalservices.danstvremote.protocol.apple.TlvTag
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.UUID

class AppleTvCryptoTest {
    @Test
    fun tlv8MultiFragmentRoundTrip() {
        val bigPayload = ByteArray(600) { (it and 0xFF).toByte() }
        val encoded = Tlv8.write(
            listOf(
                TlvTag.SEQ_NO to byteArrayOf(0x03),
                TlvTag.PUBLIC_KEY to bigPayload,
                TlvTag.PROOF to byteArrayOf(1, 2, 3, 4),
            )
        )
        val decoded = Tlv8.read(encoded)
        assertArrayEquals(byteArrayOf(0x03), decoded[TlvTag.SEQ_NO.byte])
        assertArrayEquals(bigPayload, decoded[TlvTag.PUBLIC_KEY.byte])
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), decoded[TlvTag.PROOF.byte])
    }

    @Test
    fun opackRoundTripPrimitivesCollectionsAndUuid() {
        val id = UUID.randomUUID()
        val sample = OpackValue.Dict(
            linkedMapOf(
                "_i" to OpackValue.Str("_hidC"),
                "_t" to OpackValue.IntVal(2),
                "_x" to OpackValue.IntVal(1024),
                "neg" to OpackValue.IntVal(-42),
                "flag" to OpackValue.Bool(true),
                "empty" to OpackValue.Null,
                "pi" to OpackValue.DoubleVal(3.14159),
                "uuid" to OpackValue.UuidVal(id),
                "raw" to OpackValue.Bytes(byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte())),
                "arr" to OpackValue.Arr(listOf(OpackValue.IntVal(1), OpackValue.Str("two"))),
            )
        )
        val packed = Opack.pack(sample)
        val unpacked = Opack.unpack(packed) as OpackValue.Dict
        assertEquals(OpackValue.Str("_hidC"), unpacked.entries["_i"])
        assertEquals(OpackValue.IntVal(1024), unpacked.entries["_x"])
        assertEquals(OpackValue.IntVal(-42), unpacked.entries["neg"])
        assertEquals(OpackValue.Bool(true), unpacked.entries["flag"])
        assertEquals(OpackValue.Null, unpacked.entries["empty"])
        assertEquals(OpackValue.UuidVal(id), unpacked.entries["uuid"])
        assertEquals(OpackValue.Arr(listOf(OpackValue.IntVal(1), OpackValue.Str("two"))), unpacked.entries["arr"])
    }

    @Test
    fun miniProtobufVarintAndNestedMessageRoundTrip() {
        val enc = ProtoVarint.encode(300L)
        val (dec, next) = ProtoVarint.decode(enc)!!
        assertEquals(300L, dec)
        assertEquals(enc.size, next)

        val bytes = ProtoWriter().apply {
            writeVarintField(1, 42L)
            writeString(2, "Living Room")
            writeDouble(3, 123.5)
            writeMessage(4) {
                writeString(1, "Nested")
            }
        }.toByteArray()

        val reader = ProtoReader(bytes)
        assertEquals(42L, reader.firstInt(1))
        assertEquals("Living Room", reader.firstString(2))
        assertEquals(123.5, reader.firstDouble(3)!!, 0.0001)
        val nested = ProtoReader(reader.firstBytes(4)!!)
        assertEquals("Nested", nested.firstString(1))
    }

    @Test
    fun hapCryptoEd25519X25519ChaChaAndStreamingSession() {
        // Ed25519 sign & verify
        val (edPriv, edPub) = HapCrypto.generateEd25519KeyPair()
        val msg = "apple-tv-companion-test".toByteArray()
        val sig = HapCrypto.ed25519Sign(edPriv, msg)
        assertTrue(HapCrypto.ed25519Verify(edPub, msg, sig))
        assertFalse(HapCrypto.ed25519Verify(edPub, msg + byteArrayOf(0x01), sig))

        // X25519 symmetric shared secret
        val (privA, pubA) = HapCrypto.generateX25519KeyPair()
        val (privB, pubB) = HapCrypto.generateX25519KeyPair()
        val sharedAB = HapCrypto.x25519SharedSecret(privA, pubB)
        val sharedBA = HapCrypto.x25519SharedSecret(privB, pubA)
        assertArrayEquals(sharedAB, sharedBA)

        // ChaCha20-Poly1305 tamper rejection + RFC 5869 empty-salt HKDF-SHA512 (Companion session keys)
        val emptySaltOut = HapCrypto.hkdfSha512("", "ClientEncrypt-main", sharedAB, 32)
        val emptySaltIn = HapCrypto.hkdfSha512("", "ServerEncrypt-main", sharedAB, 32)
        assertEquals(32, emptySaltOut.size)
        assertEquals(32, emptySaltIn.size)
        assertFalse(emptySaltOut.contentEquals(emptySaltIn))

        val key = HapCrypto.hkdfSha512("salt", "info", sharedAB, 32)
        val nonce = HapCrypto.hapNonce("PS-Msg05")
        val ct = HapCrypto.chacha20Poly1305Encrypt(key, nonce, msg)
        assertArrayEquals(msg, HapCrypto.chacha20Poly1305Decrypt(key, nonce, ct))
        val tampered = ct.copyOf().also { it[0] = (it[0].toInt() xor 0xFF).toByte() }
        try {
            HapCrypto.chacha20Poly1305Decrypt(key, nonce, tampered)
            fail("Tampered ciphertext must fail Poly1305 verification")
        } catch (_: Exception) {
            // Expected
        }

        // HapSession multi-chunk (>1024 bytes) streaming reassembly
        val keyOut = HapCrypto.randomBytes(32)
        val keyIn = HapCrypto.randomBytes(32)
        val sender = HapSession(padded8ByteNonce = true).apply { enable(keyOut, keyIn) }
        val receiver = HapSession(padded8ByteNonce = true).apply { enable(keyIn, keyOut) }

        val largePlain = ByteArray(2500) { (it * 7 and 0xFF).toByte() }
        val wire = sender.encrypt(largePlain)
        // Feed in fragmented slices
        val part1 = receiver.decrypt(wire.copyOfRange(0, 500))
        val part2 = receiver.decrypt(wire.copyOfRange(500, wire.size))
        assertArrayEquals(largePlain, part1 + part2)
    }

    @Test
    fun srpRejectsZeroServerKeyAndModelFilterExcludesNonAppleTv() {
        val srp = HapSrpClient(pin = "1234")
        assertEquals(384, srp.clientPublicKey.size)
        try {
            srp.process(ByteArray(384), ByteArray(16) { 1 })
            fail("B == 0 must be rejected by SRP-6a")
        } catch (_: IllegalArgumentException) {
            // Expected
        }

        assertFalse(CompanionClient.isExcludedNonAppleTvModel("AppleTV14,1"))
        assertTrue(CompanionClient.isExcludedNonAppleTvModel("Mac15,6"))
        assertTrue(CompanionClient.isExcludedNonAppleTvModel("iPhone17,2"))
        assertTrue(CompanionClient.isExcludedNonAppleTvModel("iPad14,3"))
        assertTrue(CompanionClient.isExcludedNonAppleTvModel("AudioAccessory6,1"))

        // CompanionFrameCipher (raw 12-byte LE counter + 4-byte header AAD)
        val cOut = HapCrypto.randomBytes(32)
        val cIn = HapCrypto.randomBytes(32)
        val cSender = CompanionFrameCipher(outKey = cOut, inKey = cIn)
        val cReceiver = CompanionFrameCipher(outKey = cIn, inKey = cOut)
        val body = "companion-opack-frame".toByteArray()
        val wireLen = body.size + 16
        val hdr = byteArrayOf(0x08, ((wireLen ushr 16) and 0xFF).toByte(), ((wireLen ushr 8) and 0xFF).toByte(), (wireLen and 0xFF).toByte())
        val ct = cSender.encrypt(body, hdr)
        assertArrayEquals(body, cReceiver.decrypt(ct, hdr))

        // Verify HID sleep/wake codes match tvOS Companion Link
        assertEquals(12, CompanionClient.mapCommandToHidCode("turn_off"))
        assertEquals(13, CompanionClient.mapCommandToHidCode("turn_on"))
    }

    @Test
    fun bplistWriterRtiPayloadAndAirPlayMrpStateMachine() {
        // BPlistWriter -> BPlistReader round-trip
        val bplist = BPlistWriter.write(
            BPValue.Dict.of(
                "isRemoteControlOnly" to BPValue.Bool(true),
                "eventPort" to BPValue.IntVal(49152),
                "name" to BPValue.Str("Dan's TV Remote"),
                "raw" to BPValue.Bytes(byteArrayOf(1, 2, 3, 4)),
            )
        )
        val parsed = BPlistReader.parseDictionary(bplist)!!
        assertEquals(true, parsed["isRemoteControlOnly"])
        assertEquals(49152L, parsed["eventPort"])
        assertEquals("Dan's TV Remote", parsed["name"])
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), parsed["raw"] as ByteArray)

        // RTI keyboard payload UUID extraction round-trip
        val sessionUuid = ByteArray(16) { (it + 0x10).toByte() }
        val rtiBytes = RtiPayloadHelper.buildInputTextPayload(sessionUuid, "Hello TV")
        assertArrayEquals(sessionUuid, RtiPayloadHelper.extractSessionUuid(rtiBytes))

        // AirPlay MRP state machine: explicit Netflix client beats background paused YouTube
        val mrp = AirPlayMrpClient("127.0.0.1")
        val setNpClient = MrpMessageBuilder.wrap(MrpMessageType.SET_NOW_PLAYING_CLIENT, extensionField = 50) {
            writeMessage(1) {
                writeString(2, "com.netflix.Netflix")
                writeString(7, "Netflix")
            }
        }
        val ytPaused = MrpMessageBuilder.wrap(MrpMessageType.SET_STATE, extensionField = 9) {
            writeVarintField(6, 2) // Paused
            writeMessage(9) {
                writeMessage(2) {
                    writeString(2, "com.google.ios.youtube")
                    writeString(7, "YouTube")
                }
            }
        }
        val netflixPlaying = MrpMessageBuilder.wrap(MrpMessageType.SET_STATE, extensionField = 9) {
            writeVarintField(6, 1) // Playing
            writeMessage(1) {
                writeString(9, "Stranger Things")
                writeDouble(3, 3600.0)
                writeDouble(4, 120.0)
            }
            writeMessage(9) {
                writeMessage(2) {
                    writeString(2, "com.netflix.Netflix")
                    writeString(7, "Netflix")
                }
            }
        }
        mrp.handleMrpProtobuf(setNpClient)
        mrp.handleMrpProtobuf(ytPaused)
        mrp.handleMrpProtobuf(netflixPlaying)
        val snap = mrp.buildNowPlayingSnapshot()
        assertEquals("Netflix", snap.appName)
        assertEquals("Stranger Things", snap.title)
        assertEquals("Playing", snap.deviceState)
        assertEquals(3600, snap.totalTime)
        assertEquals(120, snap.position)
    }
}
