package com.americandigitalservices.danstvremote.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.americandigitalservices.danstvremote.BuildConfig
import com.americandigitalservices.danstvremote.R
import com.americandigitalservices.danstvremote.state.RemoteUiState
import com.americandigitalservices.danstvremote.state.TouchSensitivity
import com.americandigitalservices.danstvremote.storage.UpdateCheckState
import com.americandigitalservices.danstvremote.ui.theme.RemoteAccentCyan
import com.americandigitalservices.danstvremote.ui.theme.RemoteAccentGreen
import com.americandigitalservices.danstvremote.ui.theme.RemoteAccentRed
import com.americandigitalservices.danstvremote.ui.theme.RemoteBorder
import com.americandigitalservices.danstvremote.ui.theme.RemoteSurface

enum class SettingsTab(val label: String) {
    SETTINGS("Settings"),
    ABOUT("About"),
}

object AppInfoMetadata {
    const val APP_NAME = "Dan's TV Remote"
    const val ORGANIZATION = "American Digital Services"
    const val GITHUB_URL = "https://github.com/americandigitalservices/app.TVRemoteAndroid"
    const val APPLE_REPO_URL = "https://github.com/americandigitalservices/app.TVRemote"
    const val RELEASES_URL = "https://github.com/americandigitalservices/app.TVRemoteAndroid/releases"
    const val ISSUES_URL = "https://github.com/americandigitalservices/app.TVRemoteAndroid/issues"
    const val PRIVACY_URL = "https://github.com/americandigitalservices/app.TVRemoteAndroid/blob/main/PRIVACY.md"

    val versionSummary: String
        get() = "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

    val supportedBrands = listOf(
        "Apple TV", "Samsung", "LG", "Roku", "Fire TV", "Google TV",
        "Vizio", "Sony", "Hisense", "Philips", "Panasonic", "Vestel", "Sharp",
        "Denon/Marantz", "Yamaha", "Sonos", "Onkyo/Pioneer", "Samsung Audio", "LG Audio",
    )
}

@Composable
fun SettingsPanelSheetContent(
    state: RemoteUiState,
    initialTab: SettingsTab,
    onConnectDemo: () -> Unit,
    onDisconnect: () -> Unit,
    onUnhideAll: () -> Unit,
    onToggleHardwareVolumeKeys: (Boolean) -> Unit,
    onSelectTouchSensitivity: (TouchSensitivity) -> Unit,
    onSelectLinkedAudio: (String?, String) -> Unit,
    onCheckForUpdates: () -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedTab by remember(initialTab) { mutableStateOf(initialTab) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (selectedTab == SettingsTab.SETTINGS) Icons.Default.Settings else Icons.Default.Info,
                contentDescription = null,
                tint = RemoteAccentCyan,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = selectedTab.label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        }

        // Segmented tab bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.06f))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SettingsTab.entries.forEach { tab ->
                val active = tab == selectedTab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(if (active) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                        .clickable { selectedTab = tab }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = tab.label,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (active) Color.White else Color.White.copy(alpha = 0.65f),
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (selectedTab) {
                SettingsTab.SETTINGS -> SettingsTabBody(
                    state = state,
                    onConnectDemo = {
                        onDismiss()
                        onConnectDemo()
                    },
                    onDisconnect = onDisconnect,
                    onUnhideAll = onUnhideAll,
                    onToggleHardwareVolumeKeys = onToggleHardwareVolumeKeys,
                    onSelectTouchSensitivity = onSelectTouchSensitivity,
                    onSelectLinkedAudio = onSelectLinkedAudio,
                    onCheckForUpdates = onCheckForUpdates,
                )
                SettingsTab.ABOUT -> AboutTabBody()
            }
        }
    }
}

@Composable
private fun SettingsTabBody(
    state: RemoteUiState,
    onConnectDemo: () -> Unit,
    onDisconnect: () -> Unit,
    onUnhideAll: () -> Unit,
    onToggleHardwareVolumeKeys: (Boolean) -> Unit,
    onSelectTouchSensitivity: (TouchSensitivity) -> Unit,
    onSelectLinkedAudio: (String?, String) -> Unit,
    onCheckForUpdates: () -> Unit,
) {
    val context = LocalContext.current
    fun openUrl(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }
    SettingsCard(title = "Remote Controls", icon = Icons.AutoMirrored.Filled.VolumeUp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Hardware Volume Buttons", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                Text(
                    "Use your phone or tablet volume keys to control TV volume while connected",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = state.hardwareVolumeKeysEnabled,
                onCheckedChange = onToggleHardwareVolumeKeys,
            )
        }

        HorizontalDivider(color = RemoteBorder)

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Touchpad Sensitivity", fontWeight = FontWeight.Medium, fontSize = 14.sp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.06f))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TouchSensitivity.entries.forEach { level ->
                    val active = state.touchSensitivity == level
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .background(if (active) RemoteAccentCyan.copy(alpha = 0.28f) else Color.Transparent)
                            .clickable { onSelectTouchSensitivity(level) }
                            .padding(vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = level.label,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (active) Color.White else Color.White.copy(alpha = 0.7f),
                        )
                    }
                }
            }
        }
    }

    SettingsCard(title = "Connected TV & Devices", icon = Icons.Default.Tv) {
        if (state.isDemoMode) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Demo TV Mode Active", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    Text(
                        "Simulated TV for offline testing",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(onClick = onDisconnect) {
                    Text("Exit Demo")
                }
            }
        } else if (state.connectedDevice != null) {
            val dev = state.connectedDevice
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(dev.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(
                        "${dev.platform.displayName} • ${dev.address}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(
                    onClick = onDisconnect,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = RemoteAccentRed),
                ) {
                    Text("Disconnect")
                }
            }

            if (!dev.platform.isAudioDevice && state.availableAudioDevices.isNotEmpty()) {
                HorizontalDivider(color = RemoteBorder)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Linked Audio Output (Vol ± / Mute)", fontWeight = FontWeight.Medium, fontSize = 13.sp)
                    val linkedId = state.linkedAudioDeviceForConnectedTV?.id
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val tvActive = linkedId == null
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (tvActive) RemoteAccentCyan.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f))
                                .border(1.dp, if (tvActive) RemoteAccentCyan else RemoteBorder, RoundedCornerShape(10.dp))
                                .clickable { onSelectLinkedAudio(null, dev.id) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text("TV Built-in", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Color.White)
                        }
                        state.availableAudioDevices.take(3).forEach { audio ->
                            val active = linkedId == audio.id
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (active) RemoteAccentCyan.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f))
                                    .border(1.dp, if (active) RemoteAccentCyan else RemoteBorder, RoundedCornerShape(10.dp))
                                    .clickable { onSelectLinkedAudio(audio.id, dev.id) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(audio.name, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1)
                            }
                        }
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("No TV Connected", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    Text(
                        "Preview the full interface offline anytime",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(onClick = onConnectDemo) {
                    Text("Try Demo TV")
                }
            }
        }

        HorizontalDivider(color = RemoteBorder)

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Hidden Devices", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                Text(
                    text = if (state.hiddenDeviceCount == 0) {
                        "No devices hidden"
                    } else {
                        "${state.hiddenDeviceCount} hidden from device picker"
                    },
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.hiddenDeviceCount > 0) {
                OutlinedButton(onClick = onUnhideAll) {
                    Text("Show Hidden")
                }
            }
        }
    }

    SettingsCard(title = "Updates", icon = Icons.Default.NewReleases) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(AppInfoMetadata.versionSummary, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                val statusText = when (val u = state.updateCheckState) {
                    is UpdateCheckState.Idle -> "Check GitHub Releases for a newer APK"
                    is UpdateCheckState.Checking -> "Checking GitHub Releases..."
                    is UpdateCheckState.UpToDate -> "You're up to date (v${u.currentVersion})"
                    is UpdateCheckState.UpdateAvailable -> "Version ${u.release.version} is available!"
                    is UpdateCheckState.Error -> u.message
                }
                val statusColor = when (state.updateCheckState) {
                    is UpdateCheckState.UpdateAvailable -> RemoteAccentGreen
                    is UpdateCheckState.Error -> RemoteAccentRed
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(statusText, fontSize = 12.sp, color = statusColor)
            }
            Spacer(Modifier.width(8.dp))
            when (val u = state.updateCheckState) {
                is UpdateCheckState.UpdateAvailable -> {
                    Button(onClick = { openUrl(u.release.apkDownloadUrl ?: u.release.releaseUrl) }) {
                        Text("Download")
                    }
                }
                else -> {
                    OutlinedButton(
                        onClick = onCheckForUpdates,
                        enabled = state.updateCheckState !is UpdateCheckState.Checking,
                    ) {
                        Text(if (state.updateCheckState is UpdateCheckState.Checking) "Checking..." else "Check")
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutTabBody() {
    val context = LocalContext.current
    fun openUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(RemoteSurface)
            .border(1.dp, RemoteBorder, RoundedCornerShape(14.dp))
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(RoundedCornerShape(18.dp)),
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_launcher_background),
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
            )
            Image(
                painter = painterResource(id = R.drawable.ic_launcher_foreground),
                contentDescription = AppInfoMetadata.APP_NAME,
                modifier = Modifier.matchParentSize(),
            )
        }

        Text(
            text = AppInfoMetadata.APP_NAME,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = AppInfoMetadata.versionSummary,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.08f))
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
        Text(
            text = "A fast, native Kotlin & Jetpack Compose universal Wi-Fi TV remote. 100% local & private — no accounts, no cloud relay, no analytics, and no ads.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }

    SettingsCard(title = "Supported Ecosystems (13 TVs + 6 Audio)", icon = Icons.Default.Wifi) {
        Text(
            text = AppInfoMetadata.supportedBrands.joinToString(" • "),
            fontSize = 12.sp,
            color = Color.White.copy(alpha = 0.85f),
        )
    }

    SettingsCard(title = "Links & Source", icon = Icons.Default.Code) {
        AboutLinkRow(
            title = "GitHub Repository (Android)",
            subtitle = "americandigitalservices/app.TVRemoteAndroid",
            icon = Icons.Default.Code,
            onClick = { openUrl(AppInfoMetadata.GITHUB_URL) },
        )
        HorizontalDivider(color = RemoteBorder)
        AboutLinkRow(
            title = "Releases & Changelog",
            subtitle = "Latest signed APKs and release notes",
            icon = Icons.Default.NewReleases,
            onClick = { openUrl(AppInfoMetadata.RELEASES_URL) },
        )
        HorizontalDivider(color = RemoteBorder)
        AboutLinkRow(
            title = "Report an Issue / Request a TV",
            subtitle = "GitHub Issues",
            icon = Icons.Default.BugReport,
            onClick = { openUrl(AppInfoMetadata.ISSUES_URL) },
        )
        HorizontalDivider(color = RemoteBorder)
        AboutLinkRow(
            title = "Privacy Policy",
            subtitle = "100% on-device local network control",
            icon = Icons.Default.PrivacyTip,
            onClick = { openUrl(AppInfoMetadata.PRIVACY_URL) },
        )
    }

    Spacer(Modifier.height(4.dp))
    Text(
        text = "Built by ${AppInfoMetadata.ORGANIZATION}",
        fontSize = 11.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun AboutLinkRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(RemoteAccentCyan.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = RemoteAccentCyan,
                modifier = Modifier.size(15.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(
                subtitle,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
private fun SettingsCard(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(RemoteSurface)
            .border(1.dp, RemoteBorder, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = title,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        content()
    }
}
