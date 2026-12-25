package com.americandigitalservices.danstvremote.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.americandigitalservices.danstvremote.state.PairingTarget
import com.americandigitalservices.danstvremote.ui.theme.RemoteAccentCyan
import com.americandigitalservices.danstvremote.ui.theme.RemoteAccentRed

@Composable
fun PairingSheetContent(
    target: PairingTarget,
    deviceName: String,
    isSubmitting: Boolean,
    errorMessage: String?,
    onSubmitPin: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var pin by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            imageVector = Icons.Default.Tv,
            contentDescription = null,
            tint = RemoteAccentCyan,
            modifier = Modifier.size(34.dp),
        )
        Text(
            text = target.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "$deviceName — ${target.subtitle}",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )

        if (target.requiresPinInput) {
            val isTextEntry = target == PairingTarget.SONY_PSK ||
                target == PairingTarget.ANDROID_TV_PIN ||
                target == PairingTarget.SHARP_LOGIN
            OutlinedTextField(
                value = pin,
                onValueChange = { if (it.length <= if (isTextEntry) 48 else 8) pin = it },
                placeholder = { Text(target.pinPlaceholder) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (isTextEntry) KeyboardType.Text else KeyboardType.Number,
                ),
                modifier = Modifier.width(if (isTextEntry) 220.dp else 160.dp),
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Waiting for approval on TV...",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            Text(
                text = errorMessage,
                fontSize = 12.sp,
                color = RemoteAccentRed,
                textAlign = TextAlign.Center,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onCancel) {
                Text("Cancel")
            }
            if (target.requiresPinInput) {
                val minLen = when (target) {
                    PairingTarget.SONY_PSK, PairingTarget.SHARP_LOGIN -> 1
                    PairingTarget.ANDROID_TV_PIN -> 6
                    else -> 4
                }
                Button(
                    onClick = { onSubmitPin(pin) },
                    enabled = pin.trim().length >= minLen && !isSubmitting,
                ) {
                    Text(if (isSubmitting) "Verifying..." else "Pair")
                }
            }
        }
    }
}
