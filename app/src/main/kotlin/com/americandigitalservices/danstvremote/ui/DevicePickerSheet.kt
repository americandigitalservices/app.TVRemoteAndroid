package com.americandigitalservices.danstvremote.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.americandigitalservices.danstvremote.model.TVDevice
import com.americandigitalservices.danstvremote.model.TVDeviceGroup
import com.americandigitalservices.danstvremote.model.TVPlatform
import com.americandigitalservices.danstvremote.state.RemoteUiState
import com.americandigitalservices.danstvremote.ui.theme.RemoteAccentCyan
import com.americandigitalservices.danstvremote.ui.theme.RemoteAccentGreen
import com.americandigitalservices.danstvremote.ui.theme.RemoteAccentRed
import com.americandigitalservices.danstvremote.ui.theme.RemoteBorder
import com.americandigitalservices.danstvremote.ui.theme.RemoteSurface

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DevicePickerSheetContent(
    state: RemoteUiState,
    onScan: (String?) -> Unit,
    onConnect: (TVDevice) -> Unit,
    onPair: (TVDevice) -> Unit,
    onDisconnect: () -> Unit,
    onUnpair: (TVDevice) -> Unit,
    onToggleAdb: (TVDevice) -> Unit,
    onRenameGroup: (String, String) -> Unit,
    onRenameDevice: (TVDevice, String) -> Unit,
    onHideDevice: (TVDevice) -> Unit,
    onUnhideAll: () -> Unit,
    onConnectDemo: () -> Unit,
    onDismiss: () -> Unit,
) {
    var manualIp by remember { mutableStateOf("") }
    var collapsedGroupIds by remember { mutableStateOf(setOf<String>()) }
    var editingGroupId by remember { mutableStateOf<String?>(null) }
    var editingGroupName by remember { mutableStateOf("") }
    var editingDeviceId by remember { mutableStateOf<String?>(null) }
    var editingDeviceName by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Nearby TVs",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            IconButton(
                onClick = { onScan(null) },
                enabled = !state.isScanning,
            ) {
                if (state.isScanning) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = "Rescan")
                }
            }
            TextButton(onClick = onDismiss) { Text("Done") }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.deviceGroups.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(RemoteSurface)
                        .border(1.dp, RemoteBorder, RoundedCornerShape(14.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = if (state.isScanning) "Scanning Wi-Fi & local network..." else "No TVs discovered yet.",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (state.isDemoMode) {
                        OutlinedButton(onClick = { onDisconnect(); onDismiss() }) { Text("Exit Demo TV") }
                    } else {
                        OutlinedButton(onClick = { onConnectDemo(); onDismiss() }) { Text("Try Demo TV") }
                    }
                }
            } else {
                state.deviceGroups.forEach { group ->
                    val collapsed = group.id in collapsedGroupIds
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = if (group.isCurrentNetwork) 0.06f else 0.035f))
                            .border(
                                1.dp,
                                Color.White.copy(alpha = if (group.isCurrentNetwork) 0.14f else 0.07f),
                                RoundedCornerShape(14.dp),
                            )
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // Collapsible group header + inline rename
                        if (editingGroupId == group.id) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    OutlinedTextField(
                                        value = editingGroupName,
                                        onValueChange = { editingGroupName = it },
                                        placeholder = { Text(group.defaultName, fontSize = 12.sp) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(onClick = {
                                        onRenameGroup(group.id, editingGroupName)
                                        editingGroupId = null
                                    }) {
                                        Icon(Icons.Default.CheckCircle, contentDescription = "Save", tint = RemoteAccentGreen)
                                    }
                                    IconButton(onClick = { editingGroupId = null }) {
                                        Icon(Icons.Default.Close, contentDescription = "Cancel")
                                    }
                                }
                                if (group.isCustomName) {
                                    TextButton(onClick = {
                                        onRenameGroup(group.id, "")
                                        editingGroupId = null
                                    }) {
                                        Text("Reset to default (${group.defaultName})", fontSize = 12.sp)
                                    }
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            collapsedGroupIds = if (collapsed) {
                                                collapsedGroupIds - group.id
                                            } else {
                                                collapsedGroupIds + group.id
                                            }
                                        }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = if (collapsed) Icons.Default.ChevronRight else Icons.Default.ExpandMore,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Icon(
                                        imageVector = if (group.isCurrentNetwork) Icons.Default.Wifi else Icons.Default.Lan,
                                        contentDescription = null,
                                        tint = if (group.isCurrentNetwork) RemoteAccentGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = group.name,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (!group.name.contains(group.subnetLabel, ignoreCase = true)) {
                                        Text(
                                            text = group.subnetLabel,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (group.isCurrentNetwork) {
                                        Text(
                                            text = "Current",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = RemoteAccentGreen,
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(RemoteAccentGreen.copy(alpha = 0.16f))
                                                .padding(horizontal = 6.dp, vertical = 1.dp),
                                        )
                                    }
                                    if (collapsed) {
                                        Text(
                                            text = "${group.devices.size}",
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(Color.White.copy(alpha = 0.1f))
                                                .padding(horizontal = 6.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        editingDeviceId = null
                                        editingGroupName = if (group.isCustomName) group.name else ""
                                        editingGroupId = group.id
                                    },
                                    modifier = Modifier.size(30.dp),
                                ) {
                                    Icon(
                                        Icons.Default.Edit,
                                        contentDescription = "Rename group",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                            }
                        }

                        if (!collapsed) {
                            group.devices.forEach { device ->
                                val isConnected = state.connectedDevice?.id == device.id
                                var showContextMenu by remember(device.id) { mutableStateOf(false) }
                                val dismissScope = rememberCoroutineScope()
                                val dismissState = rememberSwipeToDismissBoxState()

                                Box {
                                    SwipeToDismissBox(
                                        state = dismissState,
                                        onDismiss = { value ->
                                            when (value) {
                                                SwipeToDismissBoxValue.StartToEnd -> {
                                                    // Swipe right: open inline Rename
                                                    editingGroupId = null
                                                    editingDeviceName = if (device.isCustomName) device.name else ""
                                                    editingDeviceId = device.id
                                                }
                                                SwipeToDismissBoxValue.EndToStart -> {
                                                    // Swipe left: open action menu (Disconnect / Unpair / Hide)
                                                    showContextMenu = true
                                                }
                                                SwipeToDismissBoxValue.Settled -> Unit
                                            }
                                            dismissScope.launch { dismissState.reset() }
                                        },
                                        backgroundContent = {
                                            val dir = dismissState.dismissDirection
                                            val bg = when (dir) {
                                                SwipeToDismissBoxValue.StartToEnd -> RemoteAccentCyan.copy(alpha = 0.25f)
                                                SwipeToDismissBoxValue.EndToStart -> RemoteAccentRed.copy(alpha = 0.25f)
                                                SwipeToDismissBoxValue.Settled -> Color.Transparent
                                            }
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(bg)
                                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                if (dir == SwipeToDismissBoxValue.StartToEnd) {
                                                    Icon(Icons.Default.Edit, contentDescription = null, tint = RemoteAccentCyan)
                                                    Spacer(Modifier.width(6.dp))
                                                    Text("Rename", fontSize = 12.sp, color = RemoteAccentCyan, fontWeight = FontWeight.SemiBold)
                                                }
                                                Spacer(Modifier.weight(1f))
                                                if (dir == SwipeToDismissBoxValue.EndToStart) {
                                                    Text("Actions", fontSize = 12.sp, color = RemoteAccentRed, fontWeight = FontWeight.SemiBold)
                                                    Spacer(Modifier.width(6.dp))
                                                    Icon(Icons.Default.VisibilityOff, contentDescription = null, tint = RemoteAccentRed)
                                                }
                                            }
                                        },
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(if (isConnected) RemoteAccentGreen.copy(alpha = 0.12f) else RemoteSurface)
                                                .combinedClickable(
                                                    onClick = {
                                                        if (editingDeviceId == device.id) return@combinedClickable
                                                        if (isConnected) {
                                                            onDismiss()
                                                        } else if (device.paired) {
                                                            onConnect(device)
                                                            onDismiss()
                                                        } else {
                                                            onPair(device)
                                                            onDismiss()
                                                        }
                                                    },
                                                    onLongClick = { showContextMenu = true },
                                                )
                                                .padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(30.dp)
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(RemoteAccentCyan.copy(alpha = 0.14f)),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Icon(Icons.Default.Tv, contentDescription = null, tint = RemoteAccentCyan, modifier = Modifier.size(16.dp))
                                                }
                                                Spacer(Modifier.width(10.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    ) {
                                                        Text(
                                                            text = device.name,
                                                            fontSize = 14.sp,
                                                            fontWeight = FontWeight.Medium,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                        Text(
                                                            text = device.platform.shortBadge,
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = RemoteAccentCyan,
                                                            modifier = Modifier
                                                                .clip(CircleShape)
                                                                .background(RemoteAccentCyan.copy(alpha = 0.14f))
                                                                .padding(horizontal = 6.dp, vertical = 1.dp),
                                                        )
                                                    }
                                                    Text(
                                                        text = "${device.model} • ${device.address}",
                                                        fontSize = 11.sp,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                                if (isConnected) {
                                                    Icon(
                                                        Icons.Default.CheckCircle,
                                                        contentDescription = "Connected",
                                                        tint = RemoteAccentGreen,
                                                        modifier = Modifier.size(20.dp),
                                                    )
                                                } else if (!device.paired) {
                                                    val isAllowStyle = (device.platform == TVPlatform.SAMSUNG && device.servicePort != 8000) ||
                                                        (device.platform == TVPlatform.LG && device.servicePort != 8080)
                                                    Text(
                                                        text = if (isAllowStyle) "Allow" else "Pair",
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = RemoteAccentCyan,
                                                    )
                                                } else {
                                                    Icon(
                                                        Icons.Default.ChevronRight,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                }
                                            }

                                            if (editingDeviceId == device.id) {
                                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    ) {
                                                        OutlinedTextField(
                                                            value = editingDeviceName,
                                                            onValueChange = { editingDeviceName = it },
                                                            placeholder = { Text(device.originalName, fontSize = 12.sp) },
                                                            singleLine = true,
                                                            modifier = Modifier.weight(1f),
                                                        )
                                                        IconButton(onClick = {
                                                            onRenameDevice(device, editingDeviceName)
                                                            editingDeviceId = null
                                                        }) {
                                                            Icon(Icons.Default.CheckCircle, contentDescription = "Save", tint = RemoteAccentGreen)
                                                        }
                                                        IconButton(onClick = { editingDeviceId = null }) {
                                                            Icon(Icons.Default.Close, contentDescription = "Cancel")
                                                        }
                                                    }
                                                    if (device.isCustomName) {
                                                        TextButton(onClick = {
                                                            onRenameDevice(device, "")
                                                            editingDeviceId = null
                                                        }) {
                                                            Text("Reset to default (${device.originalName})", fontSize = 12.sp)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    DropdownMenu(
                                        expanded = showContextMenu,
                                        onDismissRequest = { showContextMenu = false },
                                    ) {
                                        if (isConnected) {
                                            DropdownMenuItem(
                                                text = { Text("Disconnect") },
                                                onClick = {
                                                    showContextMenu = false
                                                    onDisconnect()
                                                },
                                            )
                                        } else {
                                            DropdownMenuItem(
                                                text = { Text(if (device.paired) "Connect" else "Pair / Allow") },
                                                onClick = {
                                                    showContextMenu = false
                                                    if (device.paired) onConnect(device) else onPair(device)
                                                    onDismiss()
                                                },
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = { Text("Rename TV") },
                                            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                                            onClick = {
                                                showContextMenu = false
                                                editingGroupId = null
                                                editingDeviceName = if (device.isCustomName) device.name else ""
                                                editingDeviceId = device.id
                                            },
                                        )
                                        if (device.platform == TVPlatform.FIRE_TV || device.platform == TVPlatform.ANDROID_TV) {
                                            DropdownMenuItem(
                                                text = { Text(if (device.fireTVUseADB) "Switch to Native PIN Mode" else "Switch to ADB Mode") },
                                                onClick = {
                                                    showContextMenu = false
                                                    onToggleAdb(device)
                                                },
                                            )
                                        }
                                        HorizontalDivider()
                                        DropdownMenuItem(
                                            text = { Text("Hide Device") },
                                            leadingIcon = { Icon(Icons.Default.VisibilityOff, contentDescription = null) },
                                            onClick = {
                                                showContextMenu = false
                                                onHideDevice(device)
                                            },
                                        )
                                        if (device.paired && device.platform != TVPlatform.ROKU && !device.platform.isAudioDevice) {
                                            DropdownMenuItem(
                                                text = { Text("Unpair TV", color = RemoteAccentRed) },
                                                leadingIcon = { Icon(Icons.Default.LinkOff, contentDescription = null, tint = RemoteAccentRed) },
                                                onClick = {
                                                    showContextMenu = false
                                                    onUnpair(device)
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (state.hiddenDeviceCount > 0) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.VisibilityOff, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "${state.hiddenDeviceCount} hidden device${if (state.hiddenDeviceCount == 1) "" else "s"}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onUnhideAll) { Text("Show Hidden", fontSize = 12.sp) }
            }
        }

        HorizontalDivider(color = RemoteBorder)

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = manualIp,
                onValueChange = { manualIp = it },
                placeholder = { Text("Manual IP (any supported TV)", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = { onScan(manualIp) },
                enabled = manualIp.isNotBlank() && !state.isScanning,
            ) {
                Text("Find")
            }
        }

        Text(
            text = "Tap a TV to connect or pair. Swipe right to rename, swipe left or long-press for actions.",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
