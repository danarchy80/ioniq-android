package com.ioniq.obd

import com.ioniq.data.model.CellReading
import com.ioniq.data.model.ChargingState
import timber.log.Timber

/**
 * Parses ELM327 AT command responses into structured telemetry values.
 *
 * All parse methods accept nullable String and return null on empty/error input.
 * Internal byte arrays are List<Int> (0..255) for safe bitwise operations.
 */
object ObdParser {

    data class PidResponse(
        val pid: String,
        val rawHex: String,
        val value: Float? = null,
        val error: String? = null
    )

    fun parseResponse(pid: String, raw: String): PidResponse {
        val hexBytes = UdsFrameParser.extractObdPayload(raw, pid)
            ?: return PidResponse(pid, raw, error = raw.trim())
        val value = parsePidValue(pid, hexBytes)
        return PidResponse(pid, raw, value = value)
    }

    // ---- Public parse methods (nullable-safe) ----

    fun parseSoc(raw: String?): Float? {
        val bytes = UdsFrameParser.extractObdPayload(raw, "220105") ?: return null
        return twoByteTenth(bytes, 0)
    }

    fun parseBatteryVoltage(raw: String?): Float? {
        val bytes = UdsFrameParser.extractObdPayload(raw, "22010C") ?: return null
        return twoByteTenth(bytes, 0)
    }

    fun parseBatteryCurrent(raw: String?): Float? {
        val bytes = UdsFrameParser.extractObdPayload(raw, "22010D") ?: return null
        return twoByteSignedTenth(bytes, 0)
    }

    fun parseBatteryTemp(raw: String?): List<Float> {
        val bytes = UdsFrameParser.extractObdPayload(raw, "220110") ?: return emptyList()
        return bytes.map { (it - 40).toFloat() }
    }

    fun parseInletTemp(raw: String?): Float? {
        val bytes = UdsFrameParser.extractObdPayload(raw, "220112") ?: return null
        return bytes.firstOrNull()?.let { it - 40f }
    }

    fun parseAmbientTemp(raw: String?): Float? {
        val bytes = UdsFrameParser.extractObdPayload(raw, "220113") ?: return null
        return bytes.firstOrNull()?.let { it - 40f }
    }

    fun parseChargingState(raw: String?): ChargingState {
        val bytes = UdsFrameParser.extractObdPayload(raw, "220111") ?: return ChargingState.NOT_CHARGING
        return when (bytes.firstOrNull()) {
            1 -> ChargingState.CHARGING_AC
            2 -> ChargingState.CHARGING_DC
            3 -> ChargingState.CHARGING_COMPLETE
            else -> ChargingState.NOT_CHARGING
        }
    }

    fun parseCumulativeEnergy(raw: String?): Float? {
        val bytes = UdsFrameParser.extractUdsPayload(raw) ?: return null
        return twoByteTenth(bytes, 0)
    }

    fun parseCellVoltages(timestamp: Long, telemetryId: Long, raw: String?): List<CellReading> {
        val bytes = UdsFrameParser.extractUdsPayload(raw) ?: return emptyList()
        return bytes.chunked(2).mapIndexedNotNull { index, pair ->
            if (pair.size < 2) return@mapIndexedNotNull null
            val voltage = ((pair[0] shl 8) or pair[1]).toFloat()
            if (voltage > 0f) CellReading(telemetryId = telemetryId, cellIndex = index, voltage = voltage) else null
        }
    }

    fun parseCellVoltageMin(raw: String?): Int? {
        val bytes = UdsFrameParser.extractObdPayload(raw, "22010E") ?: return null
        if (bytes.size < 2) return null
        return (bytes[0] shl 8) or bytes[1]
    }

    fun parseCellVoltageMax(raw: String?): Int? {
        val bytes = UdsFrameParser.extractObdPayload(raw, "22010F") ?: return null
        if (bytes.size < 2) return null
        return (bytes[0] shl 8) or bytes[1]
    }

    // ---- UDS DID parsers (OBDb signal set formats) ----

    /**
     * One 32-cell voltage block (DIDs 0102/0103/0104/010A/010B/010C @ 7E4).
     * Payload after `62 <DID>`: 4-byte presence bitmask (`bix 0..31`, bytes `0..3`,
     * typically `FF FF FF FF`) followed by 32 × 8-bit cell voltages (`bix 32..280`,
     * bytes `4..35`, `V = byte / 50`, `mV = byte * 20`).
     * Filters valid Li-ion range (`1000..4800 mV`, raw `50..240`) so unpopulated
     * `0x00` / `0xFF` (`5100 mV`) slots on 180-cell packs are excluded.
     */
    fun parseCellBlock(raw: String?): List<Int> {
        val bytes = udsData(raw) ?: return emptyList()
        if (bytes.size < 5) return emptyList()
        return bytes.drop(4).take(32)
            .filter { it in 50..240 }
            .map { it * 20 }
    }

    data class AuxBattery(
        val voltage: Float?,           // V
        val current: Float?,           // A (signed, + = charging)
        val soc: Float?,               // %
        val temp: Float?               // °C
    )

    /**
     * 12V aux battery block (DID E011 / E101, hdr 7E5 → rx 7ED).
     * Exact OBDb IONIQ 5 v3 payload offsets (after `62 <DID>`):
     *  - current @ bytes 18..19 (`bix 144`, u16 / 100 − 327.0 A)
     *  - SOC     @ byte  20     (`bix 160`, u8, valid 0..100 %)
     *  - voltage @ bytes 21..22 (`bix 168`, u16 / 1000 + 6.0 V, sentinel 0xFFFF → null)
     *  - temp    @ bytes 23..24 (`bix 184`, u16 / 2 − 40.0 °C, sentinel 0xFFFF → null)
     */
    fun parseAuxBattery(raw: String?): AuxBattery? {
        val d = udsData(raw) ?: return null
        if (d.size < 25) return null
        val curRaw = (d[18] shl 8) or d[19]
        val cur = curRaw.takeIf { it != 0xFFFF }
            ?.let { it / 100f - 327f }
            ?.takeIf { it in -327f..328.5f }
        val soc = d[20].takeIf { it in 0..100 }?.toFloat()
        val voltRaw = (d[21] shl 8) or d[22]
        val volt = voltRaw.takeIf { it in 1..14_000 }?.let { it / 1000f + 6f }
        val tempRaw = (d[23] shl 8) or d[24]
        val temp = tempRaw.takeIf { it != 0xFFFF }
            ?.let { it / 2f - 40f }
            ?.takeIf { it in -40f..125f }
        if (volt == null && cur == null && soc == null && temp == null) return null
        return AuxBattery(voltage = volt, current = cur, soc = soc, temp = temp)
    }

    data class Tpms(
        val flPsi: Float?, val frPsi: Float?, val rlPsi: Float?, val rrPsi: Float?,
        val flTemp: Float?, val frTemp: Float?, val rlTemp: Float?, val rrTemp: Float?
    )

    /**
     * TPMS block (DID C00B, hdr 7A0 → rx 7A8).
     * Exact OBDb IONIQ 5 v3 payload offsets (after `62 C0 0B`):
     *  - FL: pressure @ byte 4  (`bix 32`),  temp @ byte 5  (`bix 40`)
     *  - FR: pressure @ byte 9  (`bix 72`),  temp @ byte 10 (`bix 80`)
     *  - RL: pressure @ byte 14 (`bix 112`), temp @ byte 15 (`bix 120`)
     *  - RR: pressure @ byte 19 (`bix 152`), temp @ byte 20 (`bix 160`)
     * Pressure `psi = byte / 5f` (`0` or `0xFF` = sleeping/absent sensor → null);
     * Temperature `°C = byte − 50f` (valid when sensor pressure is active).
     */
    fun parseTpms(raw: String?): Tpms? {
        val d = udsData(raw, expectedDid = 0xC00B) ?: return null
        if (d.size < 21) return null
        fun psiAt(idx: Int): Float? = d[idx].takeIf { it in 1..254 }?.let { it / 5f }
        fun tempAt(pIdx: Int, tIdx: Int): Float? =
            if (d[pIdx] in 1..254 && d[tIdx] in 1..254) (d[tIdx] - 50f) else null
        return Tpms(
            flPsi = psiAt(4),  flTemp = tempAt(4, 5),
            frPsi = psiAt(9),  frTemp = tempAt(9, 10),
            rlPsi = psiAt(14), rlTemp = tempAt(14, 15),
            rrPsi = psiAt(19), rrTemp = tempAt(19, 20)
        )
    }

    // ---- Charging session DIDs (E001–E003, hdr 744 → rx 74C) ----

    data class ChargeSession(
        val obcDcVoltage: Float?,     // V (on-board charger DC out)
        val obcDcCurrent: Float?,     // A
        val estimatedPowerKw: Float?  // kW
    )

    /**
     * E001 @ 744: OBC DC voltage @ bytes 19..20 (`bix 152`, /10),
     * OBC DC current @ bytes 21..22 (`bix 168`, /10),
     * estimated charge power @ bytes 28..29 (`bix 224`, `(u16 * 10 - 50) / 1000` kW).
     */
    fun parseChargeController(raw: String?): ChargeSession? {
        val d = udsData(raw, expectedDid = 0xE001) ?: return null
        if (d.size < 30) return null
        val estRaw = (d[28] shl 8) or d[29]
        return ChargeSession(
            obcDcVoltage = ((d[19] shl 8) or d[20]) / 10f,
            obcDcCurrent = ((d[21] shl 8) or d[22]) / 10f,
            estimatedPowerKw = ((estRaw * 10f) - 50f).coerceAtLeast(0f) / 1000f
        )
    }

    data class EvseInfo(
        val maxVoltage: Float?,       // V the EVSE offered
        val maxCurrent: Float?,       // A the EVSE offered
        val maxPowerKw: Float?,       // kW the EVSE offered
        val sessionEnergyKwh: Float?  // kWh delivered this session
    )

    /**
     * E002 @ 744: EVSE max V @ bytes 9..10 (`bix 72`, /10),
     * max A @ bytes 11..12 (`bix 88`, /10),
     * delivered kWh @ bytes 23..24 (`bix 184`, /100),
     * max W @ bytes 25..26 (`bix 200`, *10 W → /100 kW).
     */
    fun parseEvseInfo(raw: String?): EvseInfo? {
        val d = udsData(raw, expectedDid = 0xE002) ?: return null
        if (d.size < 27) return null
        return EvseInfo(
            maxVoltage = ((d[9] shl 8) or d[10]) / 10f,
            maxCurrent = ((d[11] shl 8) or d[12]) / 10f,
            maxPowerKw = ((d[25] shl 8) or d[26]) * 10f / 1000f,
            sessionEnergyKwh = ((d[23] shl 8) or d[24]) / 100f
        )
    }

    data class ChargeTargets(
        val hvTargetVoltage: Float?,  // V the BMS is requesting
        val hvTargetCurrent: Float?,  // A the BMS is requesting
        val acTimeRemainingMin: Int,  // min after plug-in (AC)
        val dcTimeRemainingMin: Int   // min after plug-in (DC)
    )

    /**
     * E003 @ 744: BMS target V @ bytes 24..25 (`bix 192`, /10),
     * target A @ bytes 26..27 (`bix 208`, /10),
     * AC time @ bytes 42..43 (`bix 336`, min),
     * DC time @ bytes 44..45 (`bix 352`, min).
     */
    fun parseChargeTargets(raw: String?): ChargeTargets? {
        val d = udsData(raw, expectedDid = 0xE003) ?: return null
        if (d.size < 46) return null
        return ChargeTargets(
            hvTargetVoltage = ((d[24] shl 8) or d[25]) / 10f,
            hvTargetCurrent = ((d[26] shl 8) or d[27]) / 10f,
            acTimeRemainingMin = (d[42] shl 8) or d[43],
            dcTimeRemainingMin = (d[44] shl 8) or d[45]
        )
    }

    // ---- Battery health / lifetime DIDs (0101, 0111 — hdr 7E4) ----

    /** 0101 @7E4: HV isolation resistance @data57 (u16, kΩ — matches BmsParsers.parseMain). */
    fun parseIsolationResistance(raw: String?): Int? {
        val d = udsData(raw, expectedDid = 0x0101) ?: return null
        if (d.size < 59) return null
        return (d[57] shl 8) or d[58]
    }

    data class LifetimeCharging(
        val acCount: Long, val dcCount: Long,
        val acEnergyKwh: Long, val dcEnergyKwh: Long
    )

    /**
     * 0111 @ 7E4: 4-byte BMS bitmask (`bytes 0..3`), then:
     *  - AC count  @ bytes 4..7   (`bix 32`, u32)
     *  - DC count  @ bytes 8..11  (`bix 64`, u32)
     *  - AC energy @ bytes 12..15 (`bix 96`, u32 kWh)
     *  - DC energy @ bytes 16..19 (`bix 128`, u32 kWh)
     */
    fun parseLifetimeCharging(raw: String?): LifetimeCharging? {
        val d = udsData(raw, expectedDid = 0x0111) ?: return null
        if (d.size < 20) return null
        fun u32(i: Int) = ((d[i].toLong() shl 24) or (d[i + 1].toLong() shl 16) or
            (d[i + 2].toLong() shl 8) or d[i + 3].toLong())
        return LifetimeCharging(
            acCount = u32(4), dcCount = u32(8),
            acEnergyKwh = u32(12), dcEnergyKwh = u32(16)
        )
    }

    /**
     * VIN from a UDS response (e.g. DID F190 @ 7E2): strips the 62 <DID>
     * header, decodes payload bytes as ASCII, keeps only alphanumerics.
     */
    fun extractVin(raw: String?): String? {
        val d = udsData(raw, expectedDid = 0xF190) ?: return null
        val s = d.map { it.toChar() }.joinToString("").filter { it in 'A'..'Z' || it in '0'..'9' }
        return s.takeIf { it.isNotEmpty() }
    }

    /** Strip the 62 <DID hi> <DID lo> header, returning the payload bytes. */
    private fun udsData(raw: String?, expectedDid: Int? = null): List<Int>? =
        UdsFrameParser.extractUdsPayload(raw, expectedDid)

    private fun parsePidValue(pid: String, bytes: List<Int>): Float? = when (pid.uppercase()) {
        "010D" -> bytes.getOrNull(0)?.toFloat()
        "0105" -> bytes.getOrNull(0)?.let { it - 40f }
        "010F" -> bytes.getOrNull(0)?.let { it - 40f }
        "0142" -> if (bytes.size >= 2) ((bytes[0] shl 8) or bytes[1]) / 1000f else null
        "0104" -> bytes.getOrNull(0)?.let { it * 100f / 255f }
        "220105", "220106", "220108", "220109", "22010A", "22010C" -> twoByteTenth(bytes, 0)
        "22010B", "22010D", "220114" -> twoByteSignedTenth(bytes, 0)
        "22010E", "22010F" -> {
            if (bytes.size < 2) null else ((bytes[0] shl 8) or bytes[1]) * 1f
        }
        "220110" -> bytes.firstOrNull()?.let { it - 40f }
        "22B002" -> { if (bytes.size >= 2) ((bytes[0] shl 8) or bytes[1]).toFloat() else null }
        "220111" -> bytes.firstOrNull()?.toFloat()
        else -> { Timber.d("Unknown PID: $pid"); null }
    }

    private fun twoByteTenth(bytes: List<Int>, offset: Int): Float? {
        if (bytes.size < offset + 2) return null
        return ((bytes[offset] shl 8) or bytes[offset + 1]) / 10f
    }

    private fun twoByteSignedTenth(bytes: List<Int>, offset: Int): Float? {
        if (bytes.size < offset + 2) return null
        val raw = (bytes[offset] shl 8) or bytes[offset + 1]
        val signed = if (raw > 32767) raw - 65536 else raw
        return signed / 10f
    }

    fun initializationCommands(): List<String> = listOf(
        "ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP6", "0100"
    )
}
