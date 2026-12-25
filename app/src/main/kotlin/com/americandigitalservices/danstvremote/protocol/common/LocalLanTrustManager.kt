package com.americandigitalservices.danstvremote.protocol.common

import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * Restricts relaxed self-signed TLS acceptance strictly to private RFC1918 LAN hosts and `.local`
 * mDNS names (matching `LocalLANTrustDelegate.swift` in the Apple app). Public internet hosts
 * always require full system CA verification.
 */
object LocalLanTrustManager {
    fun isPrivateLanHost(host: String): Boolean {
        val cleaned = host.trim().lowercase()
        if (cleaned.isEmpty()) return false
        if (cleaned == "localhost" || cleaned == "127.0.0.1" || cleaned == "::1") return true
        if (cleaned.endsWith(".local")) return true

        val parts = cleaned.split(".")
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false

        val a = octets[0]
        val b = octets[1]
        return a == 10 ||
            (a == 192 && b == 168) ||
            (a == 172 && b in 16..31) ||
            (a == 169 && b == 254)
    }

    fun createLanSocketFactoryAndTrustManager(): Pair<SSLSocketFactory, X509TrustManager> {
        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf(trustManager), SecureRandom())
        return context.socketFactory to trustManager
    }

    val lanHostnameVerifier = HostnameVerifier { hostname, _ ->
        isPrivateLanHost(hostname)
    }
}
