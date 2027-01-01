package com.americandigitalservices.danstvremote.wear

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import com.americandigitalservices.danstvremote.sync.WearWidgetStateStore

/**
 * Wear OS Watch Face Complication data source (parity with Apple Watch WidgetKit complications).
 * Shows active TV name / Now Playing state and launches Dan's TV Remote on tap.
 */
class WearComplicationService : SuspendingComplicationDataSourceService() {

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        buildComplication(
            type = type,
            deviceName = "Living Room TV",
            subtitle = "Playing • Remote",
            tapIntent = null,
        )

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val snapshot = WearWidgetStateStore.load(this)
        val deviceName = snapshot.deviceName?.ifBlank { null } ?: "TV Remote"
        val subtitle = when {
            !snapshot.nowPlayingTitle.isNullOrBlank() -> snapshot.nowPlayingTitle!!
            snapshot.isConnected -> "Connected"
            else -> "Tap to control"
        }
        val launchIntent = Intent(this, WearMainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            1001,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return buildComplication(
            type = request.complicationType,
            deviceName = deviceName,
            subtitle = subtitle,
            tapIntent = pendingIntent,
        )
    }

    private fun buildComplication(
        type: ComplicationType,
        deviceName: String,
        subtitle: String,
        tapIntent: PendingIntent?,
    ): ComplicationData? {
        val icon = Icon.createWithResource(this, R.drawable.ic_remote_complication)
        val contentDesc = PlainComplicationText.Builder("Dan's TV Remote: $deviceName").build()
        val monoImage = MonochromaticImage.Builder(icon).build()

        return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(
                text = PlainComplicationText.Builder(deviceName.take(8)).build(),
                contentDescription = contentDesc,
            )
                .setTitle(PlainComplicationText.Builder("TV").build())
                .setMonochromaticImage(monoImage)
                .setTapAction(tapIntent)
                .build()

            ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(
                text = PlainComplicationText.Builder(deviceName).build(),
                contentDescription = contentDesc,
            )
                .setTitle(PlainComplicationText.Builder(subtitle).build())
                .setMonochromaticImage(monoImage)
                .setTapAction(tapIntent)
                .build()

            ComplicationType.MONOCHROMATIC_IMAGE -> MonochromaticImageComplicationData.Builder(
                monochromaticImage = monoImage,
                contentDescription = contentDesc,
            )
                .setTapAction(tapIntent)
                .build()

            ComplicationType.SMALL_IMAGE -> SmallImageComplicationData.Builder(
                smallImage = SmallImage.Builder(icon, SmallImageType.ICON).build(),
                contentDescription = contentDesc,
            )
                .setTapAction(tapIntent)
                .build()

            else -> null
        }
    }
}
