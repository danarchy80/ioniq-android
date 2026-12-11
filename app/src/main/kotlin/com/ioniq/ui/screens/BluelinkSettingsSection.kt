package com.ioniq.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.ioniq.bluelink.*

@Composable
fun BluelinkSettingsCard(
    isConfigured: Boolean,
    currentRegion: BluelinkRegion,
    configuredEmail: String?,
    vehicles: List<BluelinkVehicle>,
    selectedVehicle: BluelinkVehicle?,
    otpChallenge: BluelinkOtpChallenge?,
    authError: String?,
    isBusy: Boolean,
    statusMessage: String?,
    onSignIn: (BluelinkRegion, String, String, String) -> Unit,
    onSendOtp: (String) -> Unit,
    onVerifyOtp: (String) -> Unit,
    onSelectVehicle: (String) -> Unit,
    onSignOut: () -> Unit
) {
    var region by remember(currentRegion) { mutableStateOf(currentRegion) }
    var email by remember(configuredEmail) { mutableStateOf(configuredEmail.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var otpCode by remember { mutableStateOf("") }
    var unlockRemove by remember { mutableStateOf(false) }

    IoniqCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SectionHeader("BLUELINK CLOUD")
            val badgeText = when {
                authError != null -> "AUTH ERROR"
                otpChallenge != null -> "OTP REQUIRED"
                isConfigured -> "${currentRegion.displayName} · READY"
                else -> "NOT SET"
            }
            val badgeColor = when {
                authError != null -> ChipBad
                otpChallenge != null -> ChipWarn
                isConfigured -> ChipGood
                else -> ChipLabel
            }
            Text(badgeText, style = MaterialTheme.typography.labelSmall, color = badgeColor, fontWeight = FontWeight.Bold)
        }

        Spacer(Modifier.height(8.dp))
        Text(
            "Out-of-car fallback when Bluetooth OBD-II and Home Assistant are unavailable. Stored encrypted on-device.",
            style = MaterialTheme.typography.bodySmall,
            color = ChipLabel
        )

        Spacer(Modifier.height(12.dp))

        // Region selector
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BluelinkRegion.entries.forEach { entry ->
                FilterChip(
                    selected = region == entry,
                    onClick = { region = entry },
                    label = { Text(entry.displayName) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Bluelink Email") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text(if (isConfigured) "Password (leave blank to keep stored)" else "Password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = pin,
            onValueChange = { pin = it },
            label = { Text(if (isConfigured) "Service PIN (leave blank to keep stored)" else "4-Digit Service PIN") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(12.dp))
        Button(
            onClick = {
                onSignIn(region, email, password, pin)
                password = ""
                pin = ""
            },
            enabled = !isBusy && email.isNotBlank() && (password.isNotBlank() || isConfigured),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text(if (isBusy) "Signing In…" else if (isConfigured) "Update & Verify Bluelink" else "Sign In to Bluelink")
        }

        // Inline MFA OTP step (Canada)
        if (otpChallenge != null) {
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(12.dp))
            Text("Two-Factor Verification Required", style = MaterialTheme.typography.titleSmall, color = ChipValue, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (otpChallenge.hasEmail) {
                    FilledTonalButton(
                        onClick = { onSendOtp("EMAIL") },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    ) { Text("Send Email Code") }
                }
                if (otpChallenge.hasSms) {
                    FilledTonalButton(
                        onClick = { onSendOtp("SMS") },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    ) { Text("Send SMS Code") }
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = otpCode,
                onValueChange = { otpCode = it },
                label = { Text("Verification Code") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    onVerifyOtp(otpCode)
                    otpCode = ""
                },
                enabled = !isBusy && otpCode.length >= 4,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Verify Code") }
        }

        // Vehicle selector when enrolled vehicles are loaded
        if (vehicles.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text("Active Vehicle", style = MaterialTheme.typography.labelMedium, color = ChipLabel)
            Spacer(Modifier.height(6.dp))
            vehicles.forEach { v ->
                FilterChip(
                    selected = selectedVehicle?.id == v.id,
                    onClick = { onSelectVehicle(v.id) },
                    label = { Text("${v.nickname} (${v.vin.takeLast(6)})") },
                    modifier = Modifier.padding(end = 6.dp)
                )
            }
        }

        if (!authError.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(authError, style = MaterialTheme.typography.labelSmall, color = ChipBad)
        } else if (!statusMessage.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(statusMessage, style = MaterialTheme.typography.labelSmall, color = ChipAccent)
        }

        // Guarded Account Removal
        if (isConfigured) {
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Unlock account removal", style = MaterialTheme.typography.labelSmall, color = ChipLabel)
                Switch(checked = unlockRemove, onCheckedChange = { unlockRemove = it })
            }
            OutlinedButton(
                onClick = {
                    unlockRemove = false
                    onSignOut()
                },
                enabled = unlockRemove && !isBusy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Remove Bluelink Credentials", color = if (unlockRemove) ChipBad else ChipLabel)
            }
        }
    }
}