package com.ioniq.data.repository

import com.ioniq.ble.ObdTransport
import com.ioniq.data.model.ChargingState
import com.ioniq.data.model.VehicleTelemetry
import com.ioniq.obd.BmsParsers
import com.ioniq.obd.IoniqPids
import com.ioniq.obd.ObdPids
import com.ioniq.obd.UdsFrameParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import timber.log.Timber
import kotlin.math.roundToInt

/**
 * Rapid (2 s) BMS snapshot read from ECU 7E4:
 *  - DID 0101 (`BmsMain`): BMS SOC, pack V/A, pack temps, cell min/max, cumulative kWh, HV isolation
 *  - DID 0105 (`BmsStatus`): displayed SOC, SOH, power limits, remaining kWh, heater state
 */
internal data class RapidBmsReads(
    val main: BmsParsers.BmsMain?,
    val status: BmsParsers.BmsStatus?
) {
    val hasAnyData: Boolean get() = main != null || status != null
}

/**
 * Single-DID wake probe against BMS (7E4 → 220101) used while the vehicle is
 * asleep or unreachable so we don't pay multi-ECU timeouts until the bus wakes.
 */
internal suspend fun ObdTransport.probeBmsAwake(): Boolean =
    try {
        sendCommand(ObdPids.HDR_BMS, timeoutMs = 2000)
        val raw = readPid(IoniqPids.Bms.MAIN)
        UdsFrameParser.extractUdsPayload(raw, expectedDid = 0x0101) != null
    } catch (e: TimeoutCancellationException) {
        Timber.d("BMS wake probe timed out: ${e.message}")
        false
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.d("BMS wake probe failed: ${e.message}")
        false
    } finally {
        runCatching { sendCommand(ObdPids.HDR_DEFAULT, timeoutMs = 2000) }
    }

/**
 * Read the two primary BMS DIDs (0101 + 0105 @ 7E4) and restore the default
 * functional header afterwards.
 */
internal suspend fun ObdTransport.readRapidBms(): RapidBmsReads {
    var main: BmsParsers.BmsMain? = null
    var status: BmsParsers.BmsStatus? = null
    try {
        sendCommand(ObdPids.HDR_BMS, timeoutMs = 2000)
        main = try {
            readPid(IoniqPids.Bms.MAIN)?.let(BmsParsers::parseMain)
        } catch (e: TimeoutCancellationException) {
            Timber.d("BMS main rapid read timed out: ${e.message}")
            null
        }
        status = try {
            readPid(IoniqPids.Bms.STATUS)?.let(BmsParsers::parseStatus)
        } catch (e: TimeoutCancellationException) {
            Timber.d("BMS status rapid read timed out: ${e.message}")
            null
        }
    } catch (e: TimeoutCancellationException) {
        Timber.d("Rapid BMS header switch timed out: ${e.message}")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.d("Rapid BMS read failed: ${e.message}")
    } finally {
        runCatching { sendCommand(ObdPids.HDR_DEFAULT, timeoutMs = 2000) }
    }
    return RapidBmsReads(main = main, status = status)
}

/**
 * Merge a newly-polled [VehicleRepository.UdsRead] into the carried-forward
 * snapshot so 30 s extended fields (TPMS, 12V aux, 192 cells, HVAC, VCU, motor,
 * cluster, doors, lifetime stats) remain populated across 2 s rapid ticks.
 *
 * Charge-controller fields (`session`, `evse`, `targets`) are cleared immediately
 * once [charging] becomes false.
 */
internal fun VehicleRepository.UdsRead.mergeWith(
    newer: VehicleRepository.UdsRead,
    charging: Boolean
): VehicleRepository.UdsRead = VehicleRepository.UdsRead(
    cells = newer.cells ?: this.cells,
    aux = newer.aux ?: this.aux,
    tpms = newer.tpms ?: this.tpms,
    session = if (charging) (newer.session ?: this.session) else null,
    evse = if (charging) (newer.evse ?: this.evse) else null,
    targets = if (charging) (newer.targets ?: this.targets) else null,
    lifetime = newer.lifetime ?: this.lifetime,
    isolationKohm = newer.isolationKohm ?: this.isolationKohm,
    bmsMain = newer.bmsMain ?: this.bmsMain,
    bmsStatus = newer.bmsStatus ?: this.bmsStatus,
    vcu = newer.vcu ?: this.vcu,
    motor = newer.motor ?: this.motor,
    hvac = newer.hvac ?: this.hvac,
    cluster = newer.cluster ?: this.cluster,
    clusterTrips = newer.clusterTrips ?: this.clusterTrips,
    doors = newer.doors ?: this.doors,
    esc = newer.esc ?: this.esc,
    usableCapacityKwh = newer.usableCapacityKwh ?: this.usableCapacityKwh
)

/**
 * Assemble a complete [VehicleTelemetry] snapshot from the latest 2 s [rapid]
 * BMS read and the carried-forward 30 s [uds] extended ECU snapshot.
 */
internal fun buildVehicleTelemetry(
    timestampMs: Long,
    rapid: RapidBmsReads,
    uds: VehicleRepository.UdsRead,
    chargingState: ChargingState
): VehicleTelemetry {
    val effMain = rapid.main ?: uds.bmsMain
    val effStatus = rapid.status ?: uds.bmsStatus
    val fullCells = uds.cells

    val cellMinMv = fullCells?.minOrNull()
        ?: effMain?.cellMinV?.let { (it * 1000f).roundToInt() }
    val cellMaxMv = fullCells?.maxOrNull()
        ?: effMain?.cellMaxV?.let { (it * 1000f).roundToInt() }

    return VehicleTelemetry(
        id = 0,
        timestamp = timestampMs,
        soc = effStatus?.displayedSoc ?: effMain?.socBms ?: uds.cluster?.displayedSoc,
        soh = effStatus?.soh,
        batteryVoltage = effMain?.voltageV,
        batteryCurrent = effMain?.currentA,
        batteryTempMin = effMain?.tempMinC,
        batteryTempMax = effMain?.tempMaxC,
        inletTemp = effStatus?.heaterTempC ?: uds.hvac?.coolantInTempC,
        ambientTemp = uds.hvac?.outsideTempC,
        cellVoltageMin = cellMinMv,
        cellVoltageMax = cellMaxMv,
        odometer = uds.cluster?.odometerKm?.toFloat(),
        chargingState = chargingState,
        chargePower = BmsParsers.computeBatteryPowerKw(effMain),
        cumulativeEnergyCharged = effMain?.cumulativeChargeKwh,
        cumulativeEnergyDischarged = effMain?.cumulativeDischargeKwh,
        auxBatteryVoltage = uds.aux?.voltage ?: effMain?.auxVoltage12V,
        auxBatteryCurrent = uds.aux?.current,
        auxBatterySoc = uds.aux?.soc,
        auxBatteryTemp = uds.aux?.temp,
        tpmsFlPsi = uds.tpms?.flPsi, tpmsFrPsi = uds.tpms?.frPsi,
        tpmsRlPsi = uds.tpms?.rlPsi, tpmsRrPsi = uds.tpms?.rrPsi,
        tpmsFlTemp = uds.tpms?.flTemp, tpmsFrTemp = uds.tpms?.frTemp,
        tpmsRlTemp = uds.tpms?.rlTemp, tpmsRrTemp = uds.tpms?.rrTemp,
        cellVoltagesCsv = fullCells?.joinToString(","),
        evseMaxVoltage = uds.evse?.maxVoltage,
        evseMaxCurrent = uds.evse?.maxCurrent,
        evseMaxPowerKw = uds.evse?.maxPowerKw,
        evseSessionEnergyKwh = uds.evse?.sessionEnergyKwh,
        bmsTargetVoltage = uds.targets?.hvTargetVoltage,
        bmsTargetCurrent = uds.targets?.hvTargetCurrent,
        chargeTimeRemainingMin = when (chargingState) {
            ChargingState.CHARGING_DC -> uds.targets?.dcTimeRemainingMin
            ChargingState.CHARGING_AC -> uds.targets?.acTimeRemainingMin
            else -> null
        },
        acChargeCount = uds.lifetime?.acCount,
        dcChargeCount = uds.lifetime?.dcCount,
        acChargeEnergyKwh = uds.lifetime?.acEnergyKwh,
        dcChargeEnergyKwh = uds.lifetime?.dcEnergyKwh,
        isolationResistanceKohm = effMain?.insulationResistanceKohm ?: uds.isolationKohm,
        // BMS main (DID 0101 @ 7E4)
        bmsSoc = effMain?.socBms,
        bmsCurrent = effMain?.currentA,
        bmsVoltage = effMain?.voltageV,
        // BMS status (DID 0105 @ 7E4)
        maxChargePowerKw = effStatus?.maxChargePowerKw,
        maxDischargePowerKw = effStatus?.maxDischargePowerKw,
        remainingEnergyKwh = effStatus?.remainingEnergyKwh,
        heaterStatus = effStatus?.heaterStatus,
        heaterPowerKw = effStatus?.heaterPowerKw,
        // VCU (Mode 21 PID 01 / DID 0101 @ 7E2) with HVAC VSS fallback
        vcuSpeed = uds.vcu?.speedKmh ?: uds.hvac?.vehicleSpeedKmh,
        vcuGear = uds.vcu?.gear,
        vcuReady = uds.vcu?.ready,
        vcuTorqueOutput = uds.vcu?.torqueOutputNm ?: uds.motor?.torqueNm,
        vcuMotorRpm = uds.vcu?.motorRpm ?: uds.motor?.rpm,
        // Motor / inverter (DID 0101 @ 7E3)
        motorStatorTemp = uds.motor?.statorTempC,
        motorInverterTemp = uds.motor?.inverterTempC,
        motorDcLinkVoltage = uds.motor?.dcLinkVoltageV,
        motorDcLinkCurrent = uds.motor?.dcLinkCurrentA,
        // HVAC (DID 0100 @ 7B3)
        hvacCabinTemp = uds.hvac?.cabinTempC,
        hvacOutsideTemp = uds.hvac?.outsideTempC,
        hvacCompressorSpeed = uds.hvac?.compressorRpm,
        hvacCoolantIn = uds.hvac?.coolantInTempC,
        hvacCoolantOut = uds.hvac?.coolantOutTempC,
        // Cluster (DIDs B002 / B00C @ 7C6)
        clusterDisplaySpeed = uds.cluster?.displaySpeedKmh,
        clusterRange = uds.cluster?.rangeKm,
        tripADistance = uds.clusterTrips?.tripADistanceKm,
        tripBDistance = uds.clusterTrips?.tripBDistanceKm,
        // Body (DID BC03 @ 770)
        doorDriverOpen = uds.doors?.driverOpen,
        doorPassengerOpen = uds.doors?.passengerOpen,
        doorRearLeftOpen = uds.doors?.rearLeftOpen,
        doorRearRightOpen = uds.doors?.rearRightOpen,
        hoodOpen = uds.doors?.hoodOpen,
        tailgateOpen = uds.doors?.tailgateOpen,
        // Calibrated usable capacity (CapacityCalibrator)
        usableCapacityKwh = uds.usableCapacityKwh
    )
}
