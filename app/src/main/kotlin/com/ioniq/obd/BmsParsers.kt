package com.ioniq.obd

import com.ioniq.data.model.ChargingState
import timber.log.Timber
import kotlin.math.abs

/**
 * Parsers for the Battery Management System ECUs (hdr 7E4 → rx 7EC).
 *
 * Byte offsets are payload-relative: they index the message AFTER the
 * 3-byte `62 <DID hi> <DID lo>` header is stripped. All multi-byte values
 * are big-endian unless noted.
 */
object BmsParsers {

    // BMS 220101 statusFlags (payload byte 9) bit definitions (Hyundai E-GMP):
    private const val FLAG_CHARGING_ACTIVE = 0x80
    private const val FLAG_DC_PLUGGED = 0x40
    private const val FLAG_AC_PLUGGED = 0x20

    // ---- BMS Main (DID 0101 @ 7E4) ----

    data class BmsMain(
        val socBms: Float?,                 // % (byte 4 ÷ 2)
        val requestedChargeCurrentA: Float?,// A (bytes 7-8 ÷ 10)
        val statusFlags: Int?,              // raw flags (byte 9)
        val currentA: Float?,               // A signed, negative = charging (bytes 10-11 ÷ 10)
        val voltageV: Float?,               // V (bytes 12-13 ÷ 10)
        val tempMaxC: Float?,               // °C (byte 14, signed)
        val tempMinC: Float?,               // °C (byte 15, signed)
        val packTempsC: List<Float>,        // T01–T05 (bytes 16-20, signed)
        val cellMaxV: Float?,               // V (byte 23 ÷ 50)
        val cellMaxNumber: Int?,            // byte 24
        val cellMinV: Float?,               // V (byte 25 ÷ 50)
        val cellMinNumber: Int?,            // byte 26
        val cellCount: Int?,                // byte 28 (valid range 136–215)
        val auxVoltage12V: Float?,          // V (byte 29 × 0.1)
        val cumulativeChargeAh: Float?,     // bytes 30-33 ÷ 10
        val cumulativeDischargeAh: Float?,  // bytes 34-37 ÷ 10
        val cumulativeChargeKwh: Float?,    // bytes 38-41 ÷ 10
        val cumulativeDischargeKwh: Float?, // bytes 42-45 ÷ 10
        val operatingTimeHours: Float?,     // bytes 46-49 ÷ 3600
        val capVoltage: Int?,               // bytes 51-52 (u16)
        val rpmRear: Int?,                  // bytes 53-54 (i16)
        val rpmFront: Int?,                 // bytes 55-56 (i16)
        val insulationResistanceKohm: Int?  // bytes 57-58 (u16, kΩ)
    )

    /** DID 0101 @ 7E4 — main battery block. */
    fun parseMain(raw: String?): BmsMain? {
        val d = udsData(raw, expectedDid = 0x0101) ?: return null
        if (d.size < 59) {
            Timber.d("BMS main response too short: %d bytes", d.size)
            return null
        }
        // Note: d[27] is battery fan status and d[28] is fan feedback (Hz) per OBDb IONIQ 5 v3;
        // individual cell blocks (0102..010C) determine populated cell count via valid byte range.
        val cellMaxRaw = d[23].takeIf { it in 50..240 }
        val cellMinRaw = d[25].takeIf { it in 50..240 }
        return BmsMain(
            socBms = d[4].takeIf { it in 0..210 }?.let { it / 2f },
            requestedChargeCurrentA = getUint16(d, 7) / 10f,
            statusFlags = d[9],
            currentA = getInt16(d, 10) / 10f,
            voltageV = getUint16(d, 12) / 10f,
            tempMaxC = getSignedByte(d, 14),
            tempMinC = getSignedByte(d, 15),
            packTempsC = (16..20).map { getSignedByte(d, it) },
            cellMaxV = cellMaxRaw?.let { it / 50f },
            cellMaxNumber = d[24].takeIf { cellMaxRaw != null },
            cellMinV = cellMinRaw?.let { it / 50f },
            cellMinNumber = d[26].takeIf { cellMinRaw != null },
            cellCount = null,
            auxVoltage12V = d[29].takeIf { it in 50..200 }?.let { it * 0.1f },
            cumulativeChargeAh = getUint32(d, 30) / 10f,
            cumulativeDischargeAh = getUint32(d, 34) / 10f,
            cumulativeChargeKwh = getUint32(d, 38) / 10f,
            cumulativeDischargeKwh = getUint32(d, 42) / 10f,
            operatingTimeHours = getUint32(d, 46) / 3600f,
            capVoltage = getUint16(d, 51),
            rpmRear = getInt16(d, 53),
            rpmFront = getInt16(d, 55),
            insulationResistanceKohm = getUint16(d, 57)
        )
    }

    // ---- BMS Status (DID 0105 @ 7E4) ----

    data class BmsStatus(
        val moduleTempC: Float?,            // byte 9 (signed)
        val availableChargePowerKw: Float?, // bytes 10-11 ÷ 10
        val maxChargePowerKw: Float?,       // bytes 16-17 ÷ 100
        val highTempMinutes: Int?,          // bytes 20-21 (u16, non-overlapping)
        val maxDischargePowerKw: Float?,    // bytes 18-19 ÷ 100
        val heaterTempC: Float?,            // byte 23 (signed)
        val soh: Float?,                    // bytes 25-26 ÷ 10 (%)
        val remainingEnergyKwh: Float?,     // bytes 28-29 × 2 ÷ 1000
        val displayedSoc: Float?,           // byte 31 ÷ 2 (%)
        val heaterPowerKw: Float?,          // bytes 36-37 ÷ 10
        val heaterStatus: Int?,             // byte 38
        val moduleTemp2C: Float?,           // byte 39 (signed)
        val fanStatus: Int?,                // byte 43
        val fanSpeed: Int?                  // byte 44
    )

    /**
     * DID 0105 @ 7E4 — battery status / power limits / thermal management.
     * Real E-GMP IONIQ 5 packs return 43 payload bytes (`0x02E` = 46 total bytes
     * including `62 01 05`); bytes 43..44 are optional on longer variants.
     */
    fun parseStatus(raw: String?): BmsStatus? {
        val d = udsData(raw, expectedDid = 0x0105) ?: return null
        if (d.size < 32) {
            Timber.d("BMS status response too short: %d bytes", d.size)
            return null
        }
        val sohRaw = getUint16(d, 25)
        val whRaw = getUint16(d, 28)
        return BmsStatus(
            moduleTempC = getSignedByte(d, 9),
            availableChargePowerKw = getUint16(d, 10) / 10f,
            maxChargePowerKw = getUint16(d, 16) / 100f,
            highTempMinutes = getUint16(d, 20),
            maxDischargePowerKw = getUint16(d, 18) / 100f,
            heaterTempC = getSignedByte(d, 23),
            soh = sohRaw.takeIf { it in 1..1100 }?.let { it / 10f },
            remainingEnergyKwh = whRaw.takeIf { it in 0..65534 }?.let { it * 2f / 1000f },
            displayedSoc = d[31].takeIf { it in 0..210 }?.let { it / 2f },
            heaterPowerKw = if (d.size >= 38) getUint16(d, 36) / 10f else null,
            heaterStatus = d.getOrNull(38),
            moduleTemp2C = if (d.size >= 40) getSignedByte(d, 39) else null,
            fanStatus = d.getOrNull(43),
            fanSpeed = d.getOrNull(44)
        )
    }

    /**
     * Net pack power in kW derived from BMS voltage × current.
     * Positive when energy flows INTO the pack (charging / regen),
     * negative when discharging. Normalized so tiny values don't render "-0.0".
     */
    fun computeBatteryPowerKw(main: BmsMain?): Float? {
        val v = main?.voltageV ?: return null
        val a = main.currentA ?: return null
        val kw = -(v * a) / 1000f
        return if (abs(kw) < 0.05f) 0f else kw
    }

    /**
     * Derive [ChargingState] from E-GMP BMS `220101` status flags (`byte 9`)
     * and signed battery current.
     */
    fun deriveChargingState(main: BmsMain?, status: BmsStatus? = null): ChargingState {
        if (main == null) return ChargingState.NOT_CHARGING
        val flags = main.statusFlags ?: 0
        val chargingBit = (flags and FLAG_CHARGING_ACTIVE) != 0
        val dcBit = (flags and FLAG_DC_PLUGGED) != 0
        val acBit = (flags and FLAG_AC_PLUGGED) != 0
        val powerKw = computeBatteryPowerKw(main) ?: 0f

        return when {
            chargingBit && dcBit -> ChargingState.CHARGING_DC
            chargingBit && acBit -> ChargingState.CHARGING_AC
            chargingBit -> if (powerKw > 20f) ChargingState.CHARGING_DC else ChargingState.CHARGING_AC
            (dcBit || acBit) && powerKw > 1.0f -> if (dcBit) ChargingState.CHARGING_DC else ChargingState.CHARGING_AC
            (dcBit || acBit) -> {
                val soc = status?.displayedSoc ?: main.socBms ?: 0f
                if (soc >= 49.5f) ChargingState.CHARGING_COMPLETE else ChargingState.NOT_CHARGING
            }
            else -> ChargingState.NOT_CHARGING
        }
    }

    // ---- Shared byte helpers (payload-relative, big-endian) ----

    internal fun getUint16(bytes: List<Int>, i: Int): Int =
        (bytes[i] shl 8) or bytes[i + 1]

    internal fun getInt16(bytes: List<Int>, i: Int): Int {
        val raw = getUint16(bytes, i)
        return if (raw > 32767) raw - 65536 else raw
    }

    /** Little-endian u16 — used only by the ESC parser. */
    internal fun getUint16le(bytes: List<Int>, i: Int): Int =
        (bytes[i + 1] shl 8) or bytes[i]

    internal fun getUint32(bytes: List<Int>, i: Int): Long =
        (bytes[i].toLong() shl 24) or (bytes[i + 1].toLong() shl 16) or
            (bytes[i + 2].toLong() shl 8) or bytes[i + 3].toLong()

    internal fun getSignedByte(bytes: List<Int>, i: Int): Float =
        (if (bytes[i] > 127) bytes[i] - 256 else bytes[i]).toFloat()

    /** Strip the `62 <DID hi> <DID lo>` header, returning payload bytes. */
    internal fun udsData(raw: String?, expectedDid: Int? = null): List<Int>? =
        UdsFrameParser.extractUdsPayload(raw, expectedDid)
}
