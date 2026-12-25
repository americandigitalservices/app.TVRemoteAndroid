package com.americandigitalservices.danstvremote.protocol.common

import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

object OkHttpLanClient {
    private val sharedBase: OkHttpClient by lazy {
        val (sslFactory, trustManager) = LocalLanTrustManager.createLanSocketFactoryAndTrustManager()
        OkHttpClient.Builder()
            .sslSocketFactory(sslFactory, trustManager)
            .hostnameVerifier(LocalLanTrustManager.lanHostnameVerifier)
            .connectionSpecs(listOf(ConnectionSpec.COMPATIBLE_TLS, ConnectionSpec.CLEARTEXT))
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(4, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun sessionClient(
        connectTimeoutMs: Long = 4_000,
        readTimeoutMs: Long = 6_000,
    ): OkHttpClient = sharedBase.newBuilder()
        .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
        .writeTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
        .build()

    fun webSocketClient(connectTimeoutMs: Long = 5_000): OkHttpClient = sharedBase.newBuilder()
        .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
        .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // Unlimited read lifetime for persistent WebSockets
        .writeTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
        .build()

    fun probeClient(timeoutMs: Long = 1_500): OkHttpClient = sharedBase.newBuilder()
        .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(false)
        .build()
}
