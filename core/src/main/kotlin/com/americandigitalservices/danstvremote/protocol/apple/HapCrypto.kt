package com.americandigitalservices.danstvremote.protocol.apple

import kotlinx.serialization.Serializable
import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Serializable
data class HapCredentials(
    val clientId: String,
    val clientPrivateKeyHex: String,
    val clientPublicKeyHex: String,
    val serverIdHex: String,
    val serverPublicKeyHex: String,
)

object HapCrypto {
    private val rng = SecureRandom()

    fun randomBytes(count: Int): ByteArray = ByteArray(count).also { rng.nextBytes(it) }

    fun sha512(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-512")
        for (p in parts) md.update(p)
        return md.digest()
    }

    fun hmacSha512(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA512")
        mac.init(SecretKeySpec(key, "HmacSHA512"))
        return mac.doFinal(data)
    }

    fun hkdfSha512(salt: String, info: String, secret: ByteArray, length: Int = 32): ByteArray {
        val rawSalt = salt.toByteArray(Charsets.UTF_8)
        // RFC 5869 §2.2: if salt is not provided / empty, use a string of HashLen (64) zero bytes
        val effectiveSalt = if (rawSalt.isEmpty()) ByteArray(64) else rawSalt
        val prk = hmacSha512(effectiveSalt, secret)
        val infoBytes = info.toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        var prev = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            prev = hmacSha512(prk, prev + infoBytes + byteArrayOf(counter.toByte()))
            out.write(prev)
            counter++
        }
        return out.toByteArray().copyOfRange(0, length)
    }

    fun generateEd25519KeyPair(): Pair<ByteArray, ByteArray> {
        val priv = Ed25519PrivateKeyParameters(rng)
        val pub = priv.generatePublicKey()
        return priv.encoded to pub.encoded
    }

    fun ed25519Sign(privateKey32: ByteArray, message: ByteArray): ByteArray {
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(privateKey32, 0))
        signer.update(message, 0, message.size)
        return signer.generateSignature()
    }

    fun ed25519Verify(publicKey32: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        val verifier = Ed25519Signer()
        verifier.init(false, Ed25519PublicKeyParameters(publicKey32, 0))
        verifier.update(message, 0, message.size)
        return verifier.verifySignature(signature)
    }

    fun generateX25519KeyPair(): Pair<ByteArray, ByteArray> {
        val priv = X25519PrivateKeyParameters(rng)
        val pub = priv.generatePublicKey()
        return priv.encoded to pub.encoded
    }

    fun x25519SharedSecret(privateKey32: ByteArray, peerPublicKey32: ByteArray): ByteArray {
        val agreement = X25519Agreement()
        agreement.init(X25519PrivateKeyParameters(privateKey32, 0))
        val secret = ByteArray(agreement.agreementSize)
        agreement.calculateAgreement(X25519PublicKeyParameters(peerPublicKey32, 0), secret, 0)
        return secret
    }

    fun chacha20Poly1305Encrypt(
        key32: ByteArray,
        nonce12: ByteArray,
        plaintext: ByteArray,
        aad: ByteArray = ByteArray(0),
    ): ByteArray {
        val cipher = ChaCha20Poly1305()
        cipher.init(true, AEADParameters(KeyParameter(key32), 128, nonce12, aad))
        val out = ByteArray(cipher.getOutputSize(plaintext.size))
        var len = cipher.processBytes(plaintext, 0, plaintext.size, out, 0)
        len += cipher.doFinal(out, len)
        return out.copyOfRange(0, len)
    }

    fun chacha20Poly1305Decrypt(
        key32: ByteArray,
        nonce12: ByteArray,
        ciphertextWithTag: ByteArray,
        aad: ByteArray = ByteArray(0),
    ): ByteArray {
        val cipher = ChaCha20Poly1305()
        cipher.init(false, AEADParameters(KeyParameter(key32), 128, nonce12, aad))
        val out = ByteArray(cipher.getOutputSize(ciphertextWithTag.size))
        var len = cipher.processBytes(ciphertextWithTag, 0, ciphertextWithTag.size, out, 0)
        len += cipher.doFinal(out, len)
        return out.copyOfRange(0, len)
    }

    fun hapNonce(label8: String): ByteArray {
        val b = label8.toByteArray(Charsets.UTF_8)
        return ByteArray(4) + b.copyOf(8)
    }

    fun counterNonce(counter: Long, padded8Byte: Boolean = true): ByteArray {
        val le = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(counter).array()
        return if (padded8Byte) ByteArray(4) + le else le + ByteArray(4)
    }
}

/** Whole-frame ChaCha20-Poly1305 cipher with raw 12-byte LE counter nonce for Companion Link (:49153). */
class CompanionFrameCipher(
    private val outKey: ByteArray,
    private val inKey: ByteArray,
) {
    private var outCounter = 0L
    private var inCounter = 0L

    fun encrypt(plaintext: ByteArray, headerAad: ByteArray): ByteArray {
        val nonce = HapCrypto.counterNonce(outCounter++, padded8Byte = false)
        return HapCrypto.chacha20Poly1305Encrypt(outKey, nonce, plaintext, aad = headerAad)
    }

    fun decrypt(ciphertextWithTag: ByteArray, headerAad: ByteArray): ByteArray {
        val nonce = HapCrypto.counterNonce(inCounter++, padded8Byte = false)
        return HapCrypto.chacha20Poly1305Decrypt(inKey, nonce, ciphertextWithTag, aad = headerAad)
    }
}

/** 1024-byte chunked HAP ChaCha20-Poly1305 stream session (Companion Link & AirPlay). */
class HapSession(private val padded8ByteNonce: Boolean = true) {
    private var outKey: ByteArray? = null
    private var inKey: ByteArray? = null
    private var outCounter = 0L
    private var inCounter = 0L
    private val inBuffer = ByteArrayOutputStream()

    val isEnabled: Boolean get() = outKey != null && inKey != null

    fun enable(outputKey: ByteArray, inputKey: ByteArray) {
        outKey = outputKey.copyOf()
        inKey = inputKey.copyOf()
        outCounter = 0L
        inCounter = 0L
        inBuffer.reset()
    }

    fun encrypt(plaintext: ByteArray): ByteArray {
        val key = outKey ?: return plaintext
        val out = ByteArrayOutputStream()
        var offset = 0
        while (offset < plaintext.size) {
            val chunkLen = minOf(1024, plaintext.size - offset)
            val aad = byteArrayOf((chunkLen and 0xFF).toByte(), ((chunkLen shr 8) and 0xFF).toByte())
            val chunk = plaintext.copyOfRange(offset, offset + chunkLen)
            val nonce = HapCrypto.counterNonce(outCounter++, padded8ByteNonce)
            val ct = HapCrypto.chacha20Poly1305Encrypt(key, nonce, chunk, aad)
            out.write(aad)
            out.write(ct)
            offset += chunkLen
        }
        return out.toByteArray()
    }

    fun decrypt(incoming: ByteArray): ByteArray {
        val key = inKey ?: return incoming
        inBuffer.write(incoming)
        val raw = inBuffer.toByteArray()
        val out = ByteArrayOutputStream()
        var pos = 0
        while (pos + 2 <= raw.size) {
            val blockLen = (raw[pos].toInt() and 0xFF) or ((raw[pos + 1].toInt() and 0xFF) shl 8)
            val frameLen = 2 + blockLen + 16
            if (pos + frameLen > raw.size) break
            val aad = raw.copyOfRange(pos, pos + 2)
            val ctWithTag = raw.copyOfRange(pos + 2, pos + frameLen)
            val nonce = HapCrypto.counterNonce(inCounter++, padded8ByteNonce)
            out.write(HapCrypto.chacha20Poly1305Decrypt(key, nonce, ctWithTag, aad))
            pos += frameLen
        }
        inBuffer.reset()
        if (pos < raw.size) inBuffer.write(raw, pos, raw.size - pos)
        return out.toByteArray()
    }
}

/** RFC 5054 3072-bit SRP-6a (g=5, SHA-512) client for Apple HAP pair-setup. */
class HapSrpClient(
    private val pin: String,
    private val username: String = "Pair-Setup",
    privateKeyBytes: ByteArray = HapCrypto.randomBytes(32),
) {
    private val a = BigInteger(1, privateKeyBytes)
    val clientPublicKey: ByteArray = G.modPow(a, N).toUnsignedFixed(384)
    private lateinit var sessionKeyBytes: ByteArray
    private lateinit var clientProofBytes: ByteArray
    private lateinit var expectedServerProof: ByteArray

    data class SrpResult(val clientPublicKey: ByteArray, val clientProof: ByteArray, val sessionKey: ByteArray)

    fun process(serverPublicKey: ByteArray, salt: ByteArray): SrpResult {
        val bigB = BigInteger(1, serverPublicKey)
        if (bigB.mod(N) == BigInteger.ZERO) throw IllegalArgumentException("Invalid SRP server public key (B mod N == 0)")

        val bigA = BigInteger(1, clientPublicKey)
        val nBytes = N.toUnsignedFixed(384)
        val gBytes = G.toUnsignedFixed(384)

        val k = BigInteger(1, HapCrypto.sha512(nBytes, gBytes))
        val u = BigInteger(1, HapCrypto.sha512(bigA.toUnsignedFixed(384), bigB.toUnsignedFixed(384)))
        val inner = HapCrypto.sha512("$username:$pin".toByteArray(Charsets.UTF_8))
        val x = BigInteger(1, HapCrypto.sha512(salt, inner))

        val gx = G.modPow(x, N)
        val kgx = k.multiply(gx).mod(N)
        val base = bigB.subtract(kgx).mod(N)
        val exp = a.add(u.multiply(x))
        val s = base.modPow(exp, N)

        val key = HapCrypto.sha512(s.toUnsignedMinimal())
        sessionKeyBytes = key

        val hN = HapCrypto.sha512(nBytes)
        val hG = HapCrypto.sha512(G.toUnsignedMinimal())
        val hNxorG = ByteArray(hN.size) { i -> (hN[i].toInt() xor hG[i].toInt()).toByte() }
        val hI = HapCrypto.sha512(username.toByteArray(Charsets.UTF_8))

        val m1 = HapCrypto.sha512(
            hNxorG,
            hI,
            salt,
            bigA.toUnsignedMinimal(),
            bigB.toUnsignedMinimal(),
            key,
        )
        clientProofBytes = m1
        expectedServerProof = HapCrypto.sha512(bigA.toUnsignedMinimal(), m1, key)
        return SrpResult(clientPublicKey, m1, key)
    }

    fun verifyServerProof(serverProof: ByteArray): Boolean =
        ::expectedServerProof.isInitialized && expectedServerProof.contentEquals(serverProof)

    companion object {
        private val G = BigInteger.valueOf(5)
        private val N = BigInteger(
            "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E08" +
                "8A67CC74020BBEA63B139B22514A08798E3404DDEF9519B3CD3A431B" +
                "302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9" +
                "A637ED6B0BFF5CB6F406B7EDEE386BFB5A899FA5AE9F24117C4B1FE6" +
                "49286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A69163FA8" +
                "FD24CF5F83655D23DCA3AD961C62F356208552BB9ED529077096966D" +
                "670C354E4ABC9804F1746C08CA18217C32905E462E36CE3BE39E772C" +
                "180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF695581718" +
                "3995497CEA956AE515D2261898FA051015728E5A8AAAC42DAD33170D" +
                "04507A33A85521ABDF1CBA64ECFB850458DBEF0A8AEA71575D060C7D" +
                "B3970F85A6E1E4C7ABF5AE8CDB0933D71E8C94E04A25619DCEE3D226" +
                "1AD2EE6BF12FFA06D98A0864D87602733EC86A64521F2B18177B200C" +
                "BBE117577A615D6C770988C0BAD946E208E24FA074E5AB3143DB5BFC" +
                "E0FD108E4B82D120A93AD2CAFFFFFFFFFFFFFFFF",
            16,
        )

        private fun BigInteger.toUnsignedMinimal(): ByteArray {
            val raw = toByteArray()
            return if (raw.size > 1 && raw[0] == 0.toByte()) raw.copyOfRange(1, raw.size) else raw
        }

        private fun BigInteger.toUnsignedFixed(size: Int): ByteArray {
            val minimal = toUnsignedMinimal()
            if (minimal.size == size) return minimal
            if (minimal.size > size) return minimal.copyOfRange(minimal.size - size, minimal.size)
            val padded = ByteArray(size)
            System.arraycopy(minimal, 0, padded, size - minimal.size, minimal.size)
            return padded
        }
    }
}
