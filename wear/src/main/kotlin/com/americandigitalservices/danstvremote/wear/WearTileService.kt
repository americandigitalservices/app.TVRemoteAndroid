package com.americandigitalservices.danstvremote.wear

import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material.Button
import androidx.wear.protolayout.material.ButtonColors
import androidx.wear.protolayout.material.CompactChip
import androidx.wear.protolayout.material.ChipColors
import androidx.wear.protolayout.material.Text
import androidx.wear.protolayout.material.Typography
import androidx.wear.protolayout.material.layouts.MultiButtonLayout
import androidx.wear.protolayout.material.layouts.PrimaryLayout
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.americandigitalservices.danstvremote.sync.WearWidgetStateStore
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Wear OS Tile for one-swipe TV control straight from the watch face:
 * shows active TV name + 4 circular quick buttons (Play/Pause, Mute, Vol -, Vol +) + Open Remote chip.
 */
class WearTileService : TileService() {
    companion object {
        private const val RESOURCES_VERSION = "1"
        private const val ID_PLAY_PAUSE = "ic_play_pause"
        private const val ID_MUTE = "ic_mute"
        private const val ID_VOL_DOWN = "ic_vol_down"
        private const val ID_VOL_UP = "ic_vol_up"

        private const val COLOR_SURFACE = 0xFF151C2B.toInt()
        private const val COLOR_CYAN = 0xFF38BDF8.toInt()
        private const val COLOR_WHITE = 0xFFFFFFFF.toInt()
        private const val COLOR_DARK_TEXT = 0xFF070A12.toInt()
    }

    override fun onTileRequest(
        requestParams: RequestBuilders.TileRequest,
    ): ListenableFuture<TileBuilders.Tile> {
        val snapshot = WearWidgetStateStore.load(this)
        val deviceParams = requestParams.deviceConfiguration
        val title = snapshot.deviceName?.ifBlank { null } ?: "Dan's TV Remote"

        val grid = MultiButtonLayout.Builder()
            .addButtonContent(
                quickButton(
                    iconId = ID_PLAY_PAUSE,
                    description = "Play or Pause",
                    action = "play_pause",
                    accent = true,
                )
            )
            .addButtonContent(
                quickButton(
                    iconId = ID_MUTE,
                    description = "Mute",
                    action = "mute",
                )
            )
            .addButtonContent(
                quickButton(
                    iconId = ID_VOL_DOWN,
                    description = "Volume Down",
                    action = "volume_down",
                )
            )
            .addButtonContent(
                quickButton(
                    iconId = ID_VOL_UP,
                    description = "Volume Up",
                    action = "volume_up",
                )
            )
            .build()

        val rootLayout = PrimaryLayout.Builder(deviceParams)
            .setResponsiveContentInsetEnabled(true)
            .setPrimaryLabelTextContent(
                Text.Builder(this, title)
                    .setColor(argb(COLOR_CYAN))
                    .setTypography(Typography.TYPOGRAPHY_CAPTION1)
                    .setMaxLines(1)
                    .build()
            )
            .setContent(grid)
            .setPrimaryChipContent(
                CompactChip.Builder(
                    this,
                    "Open Remote",
                    clickableAction("open"),
                    deviceParams,
                )
                    .setChipColors(ChipColors(argb(COLOR_CYAN), argb(COLOR_DARK_TEXT)))
                    .build()
            )
            .build()

        val tile = TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
            .setFreshnessIntervalMillis(15 * 60 * 1000L)
            .setTileTimeline(
                TimelineBuilders.Timeline.Builder()
                    .addTimelineEntry(
                        TimelineBuilders.TimelineEntry.Builder()
                            .setLayout(
                                LayoutElementBuilders.Layout.Builder()
                                    .setRoot(rootLayout)
                                    .build()
                            )
                            .build()
                    )
                    .build()
            )
            .build()

        return Futures.immediateFuture(tile)
    }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> {
        val resources = ResourceBuilders.Resources.Builder()
            .setVersion(RESOURCES_VERSION)
            .addIdToImageMapping(
                ID_PLAY_PAUSE,
                imageRes(R.drawable.ic_wear_play_pause),
            )
            .addIdToImageMapping(
                ID_MUTE,
                imageRes(R.drawable.ic_wear_mute),
            )
            .addIdToImageMapping(
                ID_VOL_DOWN,
                imageRes(R.drawable.ic_wear_vol_down),
            )
            .addIdToImageMapping(
                ID_VOL_UP,
                imageRes(R.drawable.ic_wear_vol_up),
            )
            .build()
        return Futures.immediateFuture(resources)
    }

    private fun imageRes(resId: Int): ResourceBuilders.ImageResource =
        ResourceBuilders.ImageResource.Builder()
            .setAndroidResourceByResId(
                ResourceBuilders.AndroidImageResourceByResId.Builder()
                    .setResourceId(resId)
                    .build()
            )
            .build()

    private fun quickButton(
        iconId: String,
        description: String,
        action: String,
        accent: Boolean = false,
    ): Button = Button.Builder(this, clickableAction(action))
        .setIconContent(iconId)
        .setContentDescription(description)
        .setButtonColors(
            if (accent) {
                ButtonColors(argb(COLOR_CYAN), argb(COLOR_DARK_TEXT))
            } else {
                ButtonColors(argb(COLOR_SURFACE), argb(COLOR_WHITE))
            }
        )
        .build()

    private fun clickableAction(action: String): ModifiersBuilders.Clickable {
        val activity = ActionBuilders.AndroidActivity.Builder()
            .setPackageName(packageName)
            .setClassName(WearMainActivity::class.java.name)
            .addKeyToExtraMapping(
                WearMainActivity.EXTRA_QUICK_ACTION,
                ActionBuilders.AndroidStringExtra.Builder().setValue(action).build(),
            )
            .build()

        return ModifiersBuilders.Clickable.Builder()
            .setId("tile_$action")
            .setOnClick(
                ActionBuilders.LaunchAction.Builder()
                    .setAndroidActivity(activity)
                    .build()
            )
            .build()
    }
}
