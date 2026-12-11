package com.ioniq.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.Power
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.ioniq.data.model.ChargingState
import com.ioniq.ui.theme.IoniqSemanticColors
import com.ioniq.ui.theme.LocalIoniqSemanticColors

// ─────────────────── Dynamic M3 + Semantic Tokens ───────────────────
// Surfaces, text, borders, and accents follow MaterialTheme.colorScheme
// (updating dynamically with Android 12+ wallpaper colors and Light/Dark mode),
// while safety/health thresholds resolve through contrast-safe semantic colors.

internal val ChipBg: Color
    @Composable get() = MaterialTheme.colorScheme.surfaceContainer

internal val ChipLabel: Color
    @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant

internal val ChipValue: Color
    @Composable get() = MaterialTheme.colorScheme.onSurface

internal val ChipAccent: Color
    @Composable get() = MaterialTheme.colorScheme.primary

internal val ChipNeutral: Color
    @Composable get() = MaterialTheme.colorScheme.outline

internal val ChipGood: Color
    @Composable get() = LocalIoniqSemanticColors.current.good

internal val ChipWarn: Color
    @Composable get() = LocalIoniqSemanticColors.current.warn

internal val ChipBad: Color
    @Composable get() = LocalIoniqSemanticColors.current.bad

// ─────────────────── Format helpers ───────────────────

internal fun fmtPct(v: Float?) = v?.let { String.format("%.1f%%", it) } ?: "—"
internal fun fmtVolt(v: Float?) = v?.let { String.format("%.1f V", it) } ?: "—"
internal fun fmtAmp(v: Float?) = v?.let { String.format("%.1f A", it) } ?: "—"
internal fun fmtKw(v: Float?) = v?.let { String.format("%.2f kW", it) } ?: "—"
internal fun fmtTemp(v: Float?) = v?.let { String.format("%.1f °C", it) } ?: "—"
internal fun fmtMv(v: Int?) = v?.let { String.format("%d mV", it) } ?: "—"
internal fun fmtKm(v: Float?) = v?.let { String.format("%.0f km", it) } ?: "—"
internal fun fmtKwh(v: Float?) = v?.let { String.format("%.2f kWh", it) } ?: "—"

// ─────────────────── Pure + Composable Color Resolvers ───────────────────

internal fun resolveSocColor(
    soc: Float?,
    semantic: IoniqSemanticColors,
    neutral: Color
): Color = when {
    soc == null -> neutral
    soc >= 60f -> semantic.good
    soc >= 30f -> semantic.warn
    else -> semantic.bad
}

internal fun resolveTempColor(
    temp: Float?,
    semantic: IoniqSemanticColors,
    accent: Color,
    neutral: Color
): Color = when {
    temp == null -> neutral
    temp > 45f -> semantic.bad
    temp > 35f -> semantic.warn
    temp < 0f -> accent
    else -> semantic.good
}

internal fun resolveCellColor(
    mv: Int?,
    semantic: IoniqSemanticColors,
    neutral: Color
): Color = when {
    mv == null -> neutral
    mv >= 3500 -> semantic.good
    mv >= 3000 -> semantic.warn
    else -> semantic.bad
}

@Composable
internal fun socColor(soc: Float?): Color =
    resolveSocColor(soc, LocalIoniqSemanticColors.current, ChipNeutral)

@Composable
internal fun tempColor(temp: Float?): Color =
    resolveTempColor(temp, LocalIoniqSemanticColors.current, ChipAccent, ChipNeutral)

@Composable
internal fun cellColor(mv: Int?): Color =
    resolveCellColor(mv, LocalIoniqSemanticColors.current, ChipNeutral)

internal data class ChargingChipInfo(val label: String, val color: Color, val icon: ImageVector)

@Composable
internal fun chargingChip(state: ChargingState): ChargingChipInfo = when (state) {
    ChargingState.CHARGING_AC -> ChargingChipInfo("AC Charging", ChipAccent, Icons.Default.Bolt)
    ChargingState.CHARGING_DC -> ChargingChipInfo("DC Fast Charge", ChipGood, Icons.Default.ElectricBolt)
    ChargingState.NOT_CHARGING -> ChargingChipInfo("Not Charging", ChipNeutral, Icons.Default.Power)
    ChargingState.CHARGING_COMPLETE -> ChargingChipInfo("Charge Complete", ChipGood, Icons.Default.CheckCircle)
}
