package com.ioniq.auto

import com.ioniq.ble.ObdTransport
import com.ioniq.bluelink.TelemetrySource
import com.ioniq.data.model.ChargingState
import com.ioniq.data.model.VehicleTelemetry
import kotlin.math.abs

/**
 * Pure, JVM-testable view-model builder for the Android Auto telemetry dashboard.
 *
 * Mirrors the phone's Material 3 Expressive telemetry dashboard sections as visual
 * gauge widget cards (`GridTemplate`) and structured drill-down detail panes
 * (`PaneTemplate`) without coupling to Android Canvas or CarContext internals.
 */
internal object AutoDashboardModel {

    const val TAB_OVERVIEW = "tab_overview"
    const val TAB_PACK = "tab_pack"
    const val TAB_TIRES_AUX = "tab_tires_aux"

    const val TILE_SOC = "soc"
    const val TILE_POWER = "power"
    const val TILE_HEALTH = "health"
    const val TILE_CELLS = "cells"
    const val TILE_THERMAL = "thermal"
    const val TILE_TIRES = "tires"
    const val TILE_AUX12V = "aux12v"
    const val TILE_LIFETIME = "lifetime"

    const val TILE_TIRE_FL = "tire_fl"
    const val TILE_TIRE_FR = "tire_fr"
    const val TILE_TIRE_RL = "tire_rl"
    const val TILE_TIRE_RR = "tire_rr"

    enum class AccentTone { CYAN, GOOD, WARN, BAD, NEUTRAL }

    enum class GaugeVisual {
        RING,
        BAR,
        CELL_SPREAD,
        FOUR_CORNER_TIRES
    }

    data class TireCorner(
        val code: String,
        val psi: Float?,
        val tempC: Float?,
        val tone: AccentTone
    )

    data class DashboardTile(
        val id: String,
        val gridTitle: String,
        val gridSubtitle: String,
        val badgeLabel: String,
        val heroValue: String,
        val heroUnit: String,
        val footerText: String,
        val fraction: Float,
        val tone: AccentTone,
        val visual: GaugeVisual,
        val corners: List<TireCorner> = emptyList(),
        val minMv: Int? = null,
        val maxMv: Int? = null
    )

    data class PaneRowSpec(
        val title: String,
        val line1: String,
        val line2: String? = null,
        val tone: AccentTone = AccentTone.CYAN
    )

    data class DetailPaneSpec(
        val headerTitle: String,
        val heroTile: DashboardTile,
        val rows: List<PaneRowSpec>
    )

    fun headerTitle(
        telemetry: VehicleTelemetry?,
        connState: ObdTransport.ConnectionState,
        source: TelemetrySource
    ): String {
        val srcTag = when {
            connState == ObdTransport.ConnectionState.CONNECTED -> "LIVE OBD-II"
            connState == ObdTransport.ConnectionState.CONNECTING -> "CONNECTING"
            telemetry != null && source == TelemetrySource.HOME_ASSISTANT -> "HOME ASSISTANT"
            telemetry != null && source == TelemetrySource.BLUELINK_CLOUD -> "BLUELINK CLOUD"
            telemetry != null && source == TelemetrySource.LOCAL_CACHE -> "CACHED"
            else -> "DISCONNECTED"
        }
        val socPart = telemetry?.soc?.let { " · %.0f%%".format(it) } ?: ""
        return "IONIQ 5 · $srcTag$socPart"
    }

    fun buildOverviewTiles(
        telemetry: VehicleTelemetry?,
        connState: ObdTransport.ConnectionState,
        source: TelemetrySource
    ): List<DashboardTile> {
        if (telemetry == null) {
            val statusSub = when (connState) {
                ObdTransport.ConnectionState.CONNECTED -> "Waiting for first BMS reading…"
                ObdTransport.ConnectionState.CONNECTING -> "Connecting to OBD-II adapter…"
                else -> "Connect OBD-II or sync remote telemetry"
            }
            val tone = if (connState == ObdTransport.ConnectionState.CONNECTING) AccentTone.WARN else AccentTone.NEUTRAL
            return listOf(
                DashboardTile(
                    id = TILE_SOC,
                    gridTitle = "State of Charge",
                    gridSubtitle = statusSub,
                    badgeLabel = connState.name,
                    heroValue = "—",
                    heroUnit = "%",
                    footerText = statusSub,
                    fraction = 0f,
                    tone = tone,
                    visual = GaugeVisual.RING
                )
            )
        }

        val soc = telemetry.soc ?: telemetry.bmsSoc
        val socTone = resolveSocTone(soc)
        val chargeLabel = chargingShortLabel(telemetry.chargingState)
        val rangeLabel = telemetry.clusterRange?.let { "$it km" }
            ?: telemetry.remainingEnergyKwh?.let { "%.1f kWh".format(it) }
            ?: source.badgeLabel

        val kw = telemetry.chargePower
        val v = telemetry.batteryVoltage
        val a = telemetry.batteryCurrent
        val powerTone = when {
            kw == null -> AccentTone.NEUTRAL
            kw > 0.2f -> AccentTone.GOOD
            else -> AccentTone.CYAN
        }

        val soh = telemetry.soh
        val remKwh = telemetry.remainingEnergyKwh
        val capKwh = telemetry.usableCapacityKwh ?: 77.4f
        val iso = telemetry.isolationResistanceKohm
        val healthTone = when {
            iso != null && iso < 100 -> AccentTone.BAD
            soh != null && soh < 85f -> AccentTone.WARN
            soh != null || remKwh != null -> AccentTone.GOOD
            else -> AccentTone.CYAN
        }

        val minMv = telemetry.cellVoltageMin
        val maxMv = telemetry.cellVoltageMax
        val deltaMv = if (minMv != null && maxMv != null) (maxMv - minMv).coerceAtLeast(0) else null
        val cellTone = when {
            deltaMv == null -> AccentTone.NEUTRAL
            deltaMv < 50 -> AccentTone.GOOD
            deltaMv < 100 -> AccentTone.WARN
            else -> AccentTone.BAD
        }

        val packMax = telemetry.batteryTempMax
        val packMin = telemetry.batteryTempMin
        val thermalTone = resolveTempTone(packMax)

        val corners = buildTireCorners(telemetry)
        val activeTires = corners.mapNotNull { it.psi }
        val tiresTone = when {
            corners.any { it.tone == AccentTone.BAD } -> AccentTone.BAD
            corners.any { it.tone == AccentTone.WARN } -> AccentTone.WARN
            activeTires.isNotEmpty() -> AccentTone.GOOD
            else -> AccentTone.NEUTRAL
        }

        val auxV = telemetry.auxBatteryVoltage
        val auxSoc = telemetry.auxBatterySoc
        val auxCur = telemetry.auxBatteryCurrent
        val auxTone = when {
            auxV == null -> AccentTone.NEUTRAL
            auxV < 12.0f || (auxSoc != null && auxSoc < 40f) -> AccentTone.BAD
            auxV < 12.5f || (auxSoc != null && auxSoc < 65f) -> AccentTone.WARN
            else -> AccentTone.GOOD
        }

        val odo = telemetry.odometer
        val acSessions = telemetry.acChargeCount
        val dcSessions = telemetry.dcChargeCount

        return listOf(
            // 1. Hero State of Charge Ring
            DashboardTile(
                id = TILE_SOC,
                gridTitle = soc?.let { "SOC %.1f%%".format(it) } ?: "State of Charge",
                gridSubtitle = listOfNotNull(
                    chargeLabel,
                    telemetry.clusterRange?.let { "$it km" }
                        ?: telemetry.remainingEnergyKwh?.let { "%.1f kWh".format(it) }
                ).joinToString(" · "),
                badgeLabel = chargeLabel.uppercase(),
                heroValue = soc?.let { "%.0f".format(it) } ?: "—",
                heroUnit = "%",
                footerText = rangeLabel,
                fraction = ((soc ?: 0f) / 100f).coerceIn(0f, 1f),
                tone = socTone,
                visual = GaugeVisual.RING
            ),
            // 2. 800V Bus & Pack Power
            DashboardTile(
                id = TILE_POWER,
                gridTitle = kw?.let { "%+.1f kW".format(it) } ?: "800V Pack Bus",
                gridSubtitle = listOfNotNull(
                    v?.let { "%.1f V".format(it) },
                    a?.let { "%.1f A".format(it) }
                ).ifEmpty { listOf("Waiting for BMS bus") }.joinToString(" · "),
                badgeLabel = "800V PACK",
                heroValue = kw?.let { "%+.1f".format(it) } ?: (v?.let { "%.0f".format(it) } ?: "—"),
                heroUnit = if (kw != null) "kW" else "V",
                footerText = v?.let { "%.1f V".format(it) } ?: "E-GMP Bus",
                fraction = kw?.let { (abs(it) / 240f).coerceIn(0.05f, 1f) }
                    ?: ((v ?: 0f) / 840f).coerceIn(0f, 1f),
                tone = powerTone,
                visual = GaugeVisual.BAR
            ),
            // 3. Battery Health & Remaining Energy
            DashboardTile(
                id = TILE_HEALTH,
                gridTitle = remKwh?.let { "Energy %.1f kWh".format(it) }
                    ?: (soh?.let { "SOH %.1f%%".format(it) } ?: "Health & Energy"),
                gridSubtitle = listOfNotNull(
                    soh?.let { "SOH %.1f%%".format(it) },
                    iso?.let { "Iso %,d kΩ".format(it) },
                    telemetry.bmsSoc?.let { "BMS %.1f%%".format(it) }
                ).ifEmpty { listOf("Waiting for DID 0105") }.joinToString(" · "),
                badgeLabel = "PACK HEALTH",
                heroValue = remKwh?.let { "%.1f".format(it) }
                    ?: (soh?.let { "%.0f".format(it) } ?: "—"),
                heroUnit = if (remKwh != null) "kWh" else "%",
                footerText = soh?.let { "SOH %.1f%%".format(it) } ?: "800V Pack",
                fraction = remKwh?.let { (it / capKwh).coerceIn(0.04f, 1f) }
                    ?: ((soh ?: 0f) / 100f).coerceIn(0f, 1f),
                tone = healthTone,
                visual = GaugeVisual.BAR
            ),
            // 4. Cell Balance & Equilibrium
            DashboardTile(
                id = TILE_CELLS,
                gridTitle = deltaMv?.let { "Cells Δ $it mV" } ?: "Cell Balance",
                gridSubtitle = if (minMv != null && maxMv != null) {
                    "$minMv–$maxMv mV · ${cellHealthWord(deltaMv ?: 0)}"
                } else {
                    "Waiting for cell block scan"
                },
                badgeLabel = "CELL SPREAD",
                heroValue = deltaMv?.let { "$it" } ?: "—",
                heroUnit = "mV Δ",
                footerText = if (minMv != null && maxMv != null) "$minMv–$maxMv mV" else "192 Cells",
                fraction = deltaMv?.let { (1f - (it / 120f)).coerceIn(0.08f, 1f) } ?: 0.5f,
                tone = cellTone,
                visual = GaugeVisual.CELL_SPREAD,
                minMv = minMv,
                maxMv = maxMv
            ),
            // 5. Pack, Cabin & Motor Thermal
            DashboardTile(
                id = TILE_THERMAL,
                gridTitle = when {
                    packMin != null && packMax != null -> "Pack %.0f–%.0f°C".format(packMin, packMax)
                    packMax != null -> "Pack %.0f°C".format(packMax)
                    else -> "Temperatures"
                },
                gridSubtitle = listOfNotNull(
                    telemetry.hvacCabinTemp?.let { "Cabin %.1f°C".format(it) },
                    telemetry.inletTemp?.let { "Inlet %.0f°C".format(it) },
                    telemetry.motorStatorTemp?.let { "Motor %.0f°C".format(it) }
                ).ifEmpty { listOf("Thermal sensors nominal") }.joinToString(" · "),
                badgeLabel = "THERMAL",
                heroValue = packMax?.let { "%.0f".format(it) }
                    ?: (telemetry.hvacCabinTemp?.let { "%.1f".format(it) } ?: "—"),
                heroUnit = "°C",
                footerText = telemetry.hvacCabinTemp?.let { "Cabin %.1f°C".format(it) } ?: "Pack Temp",
                fraction = ((packMax ?: 20f) + 20f).div(80f).coerceIn(0.05f, 1f),
                tone = thermalTone,
                visual = GaugeVisual.BAR
            ),
            // 6. 4-Corner Tires (TPMS)
            DashboardTile(
                id = TILE_TIRES,
                gridTitle = if (activeTires.isNotEmpty()) {
                    "Tires %.1f psi".format(activeTires.average().toFloat())
                } else {
                    "Tires (TPMS)"
                },
                gridSubtitle = corners.joinToString(" · ") { c ->
                    "${c.code} ${c.psi?.let { "%.0f".format(it) } ?: "—"}"
                },
                badgeLabel = "TPMS PSI",
                heroValue = if (activeTires.isNotEmpty()) "%.1f".format(activeTires.average().toFloat()) else "—",
                heroUnit = "psi",
                footerText = "${activeTires.size}/4 awake",
                fraction = if (activeTires.isNotEmpty()) {
                    ((activeTires.average().toFloat() - 25f) / 20f).coerceIn(0.08f, 1f)
                } else 0f,
                tone = tiresTone,
                visual = GaugeVisual.FOUR_CORNER_TIRES,
                corners = corners
            ),
            // 7. 12V Auxiliary Battery
            DashboardTile(
                id = TILE_AUX12V,
                gridTitle = auxV?.let { "12V %.2f V".format(it) } ?: "12V Aux Battery",
                gridSubtitle = listOfNotNull(
                    auxSoc?.let { "SOC %.0f%%".format(it) },
                    auxCur?.let { "%+.1f A".format(it) },
                    telemetry.auxBatteryTemp?.let { "%.0f°C".format(it) }
                ).ifEmpty { listOf("ICCU LDC monitor") }.joinToString(" · "),
                badgeLabel = "12V AUX",
                heroValue = auxV?.let { "%.2f".format(it) } ?: "—",
                heroUnit = "V",
                footerText = auxSoc?.let { "AUX SOC %.0f%%".format(it) } ?: "LDC Output",
                fraction = auxV?.let { ((it - 11.0f) / 4.0f).coerceIn(0.05f, 1f) } ?: 0f,
                tone = auxTone,
                visual = GaugeVisual.BAR
            ),
            // 8. Odometer & Lifetime Charging
            DashboardTile(
                id = TILE_LIFETIME,
                gridTitle = odo?.let { "%,.0f km".format(it) }
                    ?: (acSessions?.let { "$it AC · ${dcSessions ?: 0} DC" } ?: "Energy & Trips"),
                gridSubtitle = listOfNotNull(
                    telemetry.acChargeEnergyKwh?.let { "AC %,d kWh".format(it) },
                    telemetry.dcChargeEnergyKwh?.let { "DC %,d kWh".format(it) },
                    telemetry.cumulativeEnergyDischarged?.let { "Out %,.0f kWh".format(it) }
                ).ifEmpty { listOf("Cumulative energy counters") }.joinToString(" · "),
                badgeLabel = "LIFETIME",
                heroValue = odo?.let { "%,.0f".format(it) }
                    ?: (acSessions?.toString() ?: "—"),
                heroUnit = if (odo != null) "km" else "chg",
                footerText = if (acSessions != null) "$acSessions AC / ${dcSessions ?: 0} DC" else "Odometer",
                fraction = 0.65f,
                tone = AccentTone.CYAN,
                visual = GaugeVisual.BAR
            )
        )
    }

    fun buildTiresAndAuxTiles(telemetry: VehicleTelemetry?): List<DashboardTile> {
        val corners = buildTireCorners(telemetry)
        val tireTiles = corners.map { corner ->
            val id = when (corner.code) {
                "FL" -> TILE_TIRE_FL
                "FR" -> TILE_TIRE_FR
                "RL" -> TILE_TIRE_RL
                else -> TILE_TIRE_RR
            }
            val fullName = when (corner.code) {
                "FL" -> "Front Left"
                "FR" -> "Front Right"
                "RL" -> "Rear Left"
                else -> "Rear Right"
            }
            DashboardTile(
                id = id,
                gridTitle = "$fullName (${corner.code})",
                gridSubtitle = listOfNotNull(
                    corner.psi?.let { "%.1f psi".format(it) } ?: "Sensor sleeping",
                    corner.tempC?.let { "%.0f°C".format(it) }
                ).joinToString(" · "),
                badgeLabel = "TIRE ${corner.code}",
                heroValue = corner.psi?.let { "%.1f".format(it) } ?: "—",
                heroUnit = "psi",
                footerText = corner.tempC?.let { "%.0f°C".format(it) } ?: "Drive to wake",
                fraction = corner.psi?.let { ((it - 25f) / 20f).coerceIn(0.08f, 1f) } ?: 0f,
                tone = corner.tone,
                visual = GaugeVisual.RING
            )
        }

        val auxV = telemetry?.auxBatteryVoltage
        val auxSoc = telemetry?.auxBatterySoc
        val auxCur = telemetry?.auxBatteryCurrent
        val auxTemp = telemetry?.auxBatteryTemp
        val auxTone = when {
            auxV == null -> AccentTone.NEUTRAL
            auxV < 12.0f || (auxSoc != null && auxSoc < 40f) -> AccentTone.BAD
            auxV < 12.5f -> AccentTone.WARN
            else -> AccentTone.GOOD
        }

        val auxTile = DashboardTile(
            id = TILE_AUX12V,
            gridTitle = auxV?.let { "12V Aux · %.2f V".format(it) } ?: "12V Aux Battery",
            gridSubtitle = listOfNotNull(
                auxSoc?.let { "SOC %.0f%%".format(it) },
                auxCur?.let { "%+.1f A".format(it) },
                auxTemp?.let { "%.0f°C".format(it) }
            ).ifEmpty { listOf("Waiting for ICCU read") }.joinToString(" · "),
            badgeLabel = "12V AUX",
            heroValue = auxV?.let { "%.2f".format(it) } ?: "—",
            heroUnit = "V",
            footerText = auxSoc?.let { "SOC %.0f%%".format(it) } ?: "12V Lead/AGM",
            fraction = auxV?.let { ((it - 11.0f) / 4.0f).coerceIn(0.05f, 1f) } ?: 0f,
            tone = auxTone,
            visual = GaugeVisual.BAR
        )

        return tireTiles + auxTile
    }

    fun buildPackPaneSpec(
        telemetry: VehicleTelemetry?,
        connState: ObdTransport.ConnectionState,
        source: TelemetrySource
    ): DetailPaneSpec {
        val overview = buildOverviewTiles(telemetry, connState, source)
        val hero = overview.firstOrNull { it.id == TILE_CELLS && telemetry?.cellVoltageMin != null }
            ?: overview.first()
        if (telemetry == null) {
            return DetailPaneSpec(
                headerTitle = "Pack & Cells",
                heroTile = hero,
                rows = listOf(
                    PaneRowSpec(
                        title = "HV Battery Pack",
                        line1 = hero.gridSubtitle,
                        line2 = "Source: ${source.badgeLabel}",
                        tone = hero.tone
                    )
                )
            )
        }

        val minMv = telemetry.cellVoltageMin
        val maxMv = telemetry.cellVoltageMax
        val deltaMv = if (minMv != null && maxMv != null) maxMv - minMv else null

        val rows = listOf(
            PaneRowSpec(
                title = "State of Charge & Energy",
                line1 = listOfNotNull(
                    telemetry.soc?.let { "Display %.1f%%".format(it) },
                    telemetry.bmsSoc?.let { "BMS %.1f%%".format(it) },
                    telemetry.remainingEnergyKwh?.let { "%.1f kWh left".format(it) }
                ).ifEmpty { listOf("No SOC data") }.joinToString(" · "),
                line2 = listOfNotNull(
                    chargingShortLabel(telemetry.chargingState),
                    telemetry.chargeTimeRemainingMin?.let { "${it}m remaining" },
                    telemetry.usableCapacityKwh?.let { "Cap %.1f kWh".format(it) }
                ).joinToString(" · "),
                tone = resolveSocTone(telemetry.soc)
            ),
            PaneRowSpec(
                title = "800V Bus & Power Limits",
                line1 = listOfNotNull(
                    telemetry.batteryVoltage?.let { "%.1f V".format(it) },
                    telemetry.batteryCurrent?.let { "%.1f A".format(it) },
                    telemetry.chargePower?.let { "%+.1f kW".format(it) }
                ).ifEmpty { listOf("Waiting for BMS 0101") }.joinToString(" · "),
                line2 = listOfNotNull(
                    telemetry.maxChargePowerKw?.let { "Max In %.0f kW".format(it) },
                    telemetry.maxDischargePowerKw?.let { "Max Out %.0f kW".format(it) }
                ).ifEmpty { null }?.joinToString(" · "),
                tone = AccentTone.CYAN
            ),
            PaneRowSpec(
                title = "Cell Balance & HV Isolation",
                line1 = if (minMv != null && maxMv != null && deltaMv != null) {
                    "$minMv–$maxMv mV · Δ $deltaMv mV (${cellHealthWord(deltaMv)})"
                } else {
                    "Waiting for 192-cell scan"
                },
                line2 = listOfNotNull(
                    telemetry.isolationResistanceKohm?.let { "Isolation %,d kΩ".format(it) },
                    telemetry.soh?.let { "SOH %.1f%%".format(it) }
                ).ifEmpty { null }?.joinToString(" · "),
                tone = if (deltaMv != null && deltaMv >= 100) AccentTone.BAD else AccentTone.GOOD
            ),
            PaneRowSpec(
                title = "Pack, Motor & Cabin Temperatures",
                line1 = listOfNotNull(
                    if (telemetry.batteryTempMin != null && telemetry.batteryTempMax != null)
                        "Pack %.0f–%.0f°C".format(telemetry.batteryTempMin, telemetry.batteryTempMax)
                    else telemetry.batteryTempMax?.let { "Pack %.0f°C".format(it) },
                    telemetry.inletTemp?.let { "Inlet %.0f°C".format(it) }
                ).ifEmpty { listOf("No pack thermal data") }.joinToString(" · "),
                line2 = listOfNotNull(
                    telemetry.hvacCabinTemp?.let { "Cabin %.1f°C".format(it) },
                    telemetry.motorStatorTemp?.let { "Motor %.0f°C".format(it) },
                    telemetry.motorInverterTemp?.let { "Inverter %.0f°C".format(it) }
                ).ifEmpty { null }?.joinToString(" · "),
                tone = resolveTempTone(telemetry.batteryTempMax)
            )
        )
        return DetailPaneSpec(
            headerTitle = "Pack & Cells",
            heroTile = hero,
            rows = rows
        )
    }

    fun buildDetailSpec(
        tileId: String,
        telemetry: VehicleTelemetry?,
        connState: ObdTransport.ConnectionState,
        source: TelemetrySource
    ): DetailPaneSpec {
        if (telemetry == null) {
            return buildPackPaneSpec(null, connState, source)
        }
        val allTiles = buildOverviewTiles(telemetry, connState, source) + buildTiresAndAuxTiles(telemetry)
        val tile = allTiles.firstOrNull { it.id == tileId } ?: allTiles.first()

        return when (tileId) {
            TILE_TIRES, TILE_TIRE_FL, TILE_TIRE_FR, TILE_TIRE_RL, TILE_TIRE_RR -> {
                val corners = buildTireCorners(telemetry)
                DetailPaneSpec(
                    headerTitle = "Tire Pressures & Temperatures",
                    heroTile = allTiles.firstOrNull { it.id == TILE_TIRES } ?: tile,
                    rows = corners.map { c ->
                        val name = when (c.code) {
                            "FL" -> "Front Left (FL)"
                            "FR" -> "Front Right (FR)"
                            "RL" -> "Rear Left (RL)"
                            else -> "Rear Right (RR)"
                        }
                        PaneRowSpec(
                            title = name,
                            line1 = c.psi?.let { "%.1f psi".format(it) } ?: "Sensor asleep (drive >25 km/h to wake)",
                            line2 = c.tempC?.let { "Tire Temp %.0f°C · Target 34–36 psi".format(it) },
                            tone = c.tone
                        )
                    }
                )
            }
            TILE_AUX12V -> DetailPaneSpec(
                headerTitle = "12V Auxiliary Battery & LDC",
                heroTile = tile,
                rows = listOf(
                    PaneRowSpec(
                        title = "12V Bus Voltage & State of Charge",
                        line1 = listOfNotNull(
                            telemetry.auxBatteryVoltage?.let { "%.2f V".format(it) },
                            telemetry.auxBatterySoc?.let { "SOC %.0f%%".format(it) }
                        ).ifEmpty { listOf("No 12V reading") }.joinToString(" · "),
                        line2 = if ((telemetry.auxBatteryVoltage ?: 13f) >= 13.2f) "ICCU DC-DC actively maintaining 12V bus"
                        else "Resting 12V battery voltage",
                        tone = tile.tone
                    ),
                    PaneRowSpec(
                        title = "Current & Temperature",
                        line1 = listOfNotNull(
                            telemetry.auxBatteryCurrent?.let { "%+.2f A".format(it) },
                            telemetry.auxBatteryTemp?.let { "%.0f°C".format(it) }
                        ).ifEmpty { listOf("Waiting for ICCU DID E011/E101") }.joinToString(" · "),
                        line2 = "Remote wake floor: ≥ 40% SOC and ≥ 12.0 V",
                        tone = AccentTone.CYAN
                    )
                )
            )
            TILE_THERMAL -> DetailPaneSpec(
                headerTitle = "Thermal Management",
                heroTile = tile,
                rows = listOf(
                    PaneRowSpec(
                        title = "HV Battery Pack",
                        line1 = listOfNotNull(
                            telemetry.batteryTempMin?.let { "Min %.0f°C".format(it) },
                            telemetry.batteryTempMax?.let { "Max %.0f°C".format(it) },
                            telemetry.inletTemp?.let { "Inlet/Heater %.0f°C".format(it) }
                        ).ifEmpty { listOf("No pack temperature") }.joinToString(" · "),
                        line2 = telemetry.heaterPowerKw?.takeIf { it > 0f }?.let { "Battery Heater %.1f kW".format(it) },
                        tone = tile.tone
                    ),
                    PaneRowSpec(
                        title = "Drive Motor & Inverter",
                        line1 = listOfNotNull(
                            telemetry.motorStatorTemp?.let { "Stator %.0f°C".format(it) },
                            telemetry.motorInverterTemp?.let { "Inverter %.0f°C".format(it) }
                        ).ifEmpty { listOf("Motor ECU idle / parked") }.joinToString(" · "),
                        line2 = telemetry.vcuMotorRpm?.let { "Motor Speed $it RPM" },
                        tone = AccentTone.GOOD
                    ),
                    PaneRowSpec(
                        title = "Cabin & Exterior Climate",
                        line1 = listOfNotNull(
                            telemetry.hvacCabinTemp?.let { "Cabin %.1f°C".format(it) },
                            telemetry.ambientTemp?.let { "Outside %.1f°C".format(it) }
                        ).ifEmpty { listOf("HVAC off / sleeping") }.joinToString(" · "),
                        line2 = listOfNotNull(
                            telemetry.hvacCoolantIn?.let { "Coolant In %.0f°C".format(it) },
                            telemetry.hvacCoolantOut?.let { "Out %.0f°C".format(it) }
                        ).ifEmpty { null }?.joinToString(" · "),
                        tone = AccentTone.CYAN
                    )
                )
            )
            TILE_LIFETIME -> DetailPaneSpec(
                headerTitle = "Lifetime Charging & Cumulative Energy",
                heroTile = tile,
                rows = listOf(
                    PaneRowSpec(
                        title = "Odometer & Range",
                        line1 = listOfNotNull(
                            telemetry.odometer?.let { "%,.0f km".format(it) },
                            telemetry.clusterRange?.let { "Est. Range $it km" }
                        ).ifEmpty { listOf("Cluster asleep (turn ignition ON for odometer)") }.joinToString(" · "),
                        line2 = listOfNotNull(
                            telemetry.tripADistance?.let { "Trip A %.1f km".format(it) },
                            telemetry.tripBDistance?.let { "Trip B %.1f km".format(it) }
                        ).ifEmpty { null }?.joinToString(" · "),
                        tone = AccentTone.CYAN
                    ),
                    PaneRowSpec(
                        title = "AC & DC Charging Sessions (BMS 0111)",
                        line1 = "AC: ${telemetry.acChargeCount ?: "—"} sessions · ${telemetry.acChargeEnergyKwh?.let { "%,d kWh".format(it) } ?: "—"}",
                        line2 = "DC: ${telemetry.dcChargeCount ?: "—"} sessions · ${telemetry.dcChargeEnergyKwh?.let { "%,d kWh".format(it) } ?: "—"}",
                        tone = AccentTone.GOOD
                    ),
                    PaneRowSpec(
                        title = "BMS Cumulative Energy (BMS 0101)",
                        line1 = "Charged: ${telemetry.cumulativeEnergyCharged?.let { "%,.1f kWh".format(it) } ?: "—"}",
                        line2 = "Discharged: ${telemetry.cumulativeEnergyDischarged?.let { "%,.1f kWh".format(it) } ?: "—"}",
                        tone = AccentTone.WARN
                    )
                )
            )
            else -> buildPackPaneSpec(telemetry, connState, source).copy(
                headerTitle = tile.badgeLabel,
                heroTile = tile
            )
        }
    }

    private fun buildTireCorners(telemetry: VehicleTelemetry?): List<TireCorner> = listOf(
        makeCorner("FL", telemetry?.tpmsFlPsi, telemetry?.tpmsFlTemp),
        makeCorner("FR", telemetry?.tpmsFrPsi, telemetry?.tpmsFrTemp),
        makeCorner("RL", telemetry?.tpmsRlPsi, telemetry?.tpmsRlTemp),
        makeCorner("RR", telemetry?.tpmsRrPsi, telemetry?.tpmsRrTemp)
    )

    private fun makeCorner(code: String, psi: Float?, tempC: Float?): TireCorner {
        val tone = when {
            psi == null -> AccentTone.NEUTRAL
            psi < 30f || psi > 43f -> AccentTone.BAD
            psi < 32f -> AccentTone.WARN
            else -> AccentTone.GOOD
        }
        return TireCorner(code = code, psi = psi, tempC = tempC, tone = tone)
    }

    private fun resolveSocTone(soc: Float?): AccentTone = when {
        soc == null -> AccentTone.NEUTRAL
        soc < 15f -> AccentTone.BAD
        soc < 30f -> AccentTone.WARN
        else -> AccentTone.GOOD
    }

    private fun resolveTempTone(tempC: Float?): AccentTone = when {
        tempC == null -> AccentTone.NEUTRAL
        tempC > 48f || tempC < -10f -> AccentTone.BAD
        tempC > 38f || tempC < 2f -> AccentTone.WARN
        else -> AccentTone.GOOD
    }

    private fun chargingShortLabel(state: ChargingState): String = when (state) {
        ChargingState.CHARGING_DC -> "DC Fast"
        ChargingState.CHARGING_AC -> "AC Charge"
        ChargingState.CHARGING_COMPLETE -> "Complete"
        ChargingState.NOT_CHARGING -> "Ready"
    }

    private fun cellHealthWord(deltaMv: Int): String = when {
        deltaMv < 50 -> "Healthy"
        deltaMv < 100 -> "Watch"
        else -> "Alert"
    }
}
