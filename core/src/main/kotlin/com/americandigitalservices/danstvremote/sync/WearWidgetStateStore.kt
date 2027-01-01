package com.americandigitalservices.danstvremote.sync

import android.content.Context

/**
 * Lightweight SharedPreferences bridge so Wear OS Tiles and Watch Face Complications
 * can render the active TV name and Now Playing state even when the main watch Activity is closed.
 */
data class WearWidgetSnapshot(
    val deviceId: String? = null,
    val deviceName: String? = null,
    val platformName: String? = null,
    val isConnected: Boolean = false,
    val isDemoMode: Boolean = false,
    val nowPlayingTitle: String? = null,
    val isPlaying: Boolean = false,
    val linkedAudioName: String? = null,
)

object WearWidgetStateStore {
    private const val PREFS = "danstvremote_wear_widget_state"
    private const val KEY_DEVICE_ID = "deviceId"
    private const val KEY_DEVICE_NAME = "deviceName"
    private const val KEY_PLATFORM = "platformName"
    private const val KEY_CONNECTED = "isConnected"
    private const val KEY_DEMO = "isDemoMode"
    private const val KEY_NP_TITLE = "nowPlayingTitle"
    private const val KEY_PLAYING = "isPlaying"
    private const val KEY_LINKED_AUDIO = "linkedAudioName"

    fun save(context: Context, snapshot: WearWidgetSnapshot) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
            putString(KEY_DEVICE_ID, snapshot.deviceId)
            putString(KEY_DEVICE_NAME, snapshot.deviceName)
            putString(KEY_PLATFORM, snapshot.platformName)
            putBoolean(KEY_CONNECTED, snapshot.isConnected)
            putBoolean(KEY_DEMO, snapshot.isDemoMode)
            putString(KEY_NP_TITLE, snapshot.nowPlayingTitle)
            putBoolean(KEY_PLAYING, snapshot.isPlaying)
            putString(KEY_LINKED_AUDIO, snapshot.linkedAudioName)
        }.apply()
    }

    fun load(context: Context): WearWidgetSnapshot {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return WearWidgetSnapshot(
            deviceId = p.getString(KEY_DEVICE_ID, null),
            deviceName = p.getString(KEY_DEVICE_NAME, null),
            platformName = p.getString(KEY_PLATFORM, null),
            isConnected = p.getBoolean(KEY_CONNECTED, false),
            isDemoMode = p.getBoolean(KEY_DEMO, false),
            nowPlayingTitle = p.getString(KEY_NP_TITLE, null),
            isPlaying = p.getBoolean(KEY_PLAYING, false),
            linkedAudioName = p.getString(KEY_LINKED_AUDIO, null),
        )
    }
}
