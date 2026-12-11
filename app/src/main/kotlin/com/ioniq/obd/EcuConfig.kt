package com.ioniq.obd

import com.ioniq.ble.ObdTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import timber.log.Timber

/**
 * ECU addressing definitions for the Hyundai IONIQ 5 CAN network.
 *
 * Each ECU is reached by switching the ELM327 send header (`ATSH <tx>`) and,
 * for non-standard CAN arbitration IDs outside `7E0..7E7`, setting the explicit
 * CAN receive address (`ATCRA <rx>`) so ELM327/STN hardware accepts the response
 * before restoring automatic filtering (`ATAR`).
 */
data class EcuConfig(
    val name: String,
    val txHeader: String,  // e.g. "7E4"
    val rxHeader: String,  // e.g. "7EC"
    val description: String,
    val needsExtendedSession: Boolean = false
) {
    val atshCommand: String get() = "ATSH$txHeader"
    val atcraCommand: String get() = "ATCRA$rxHeader"

    /**
     * Standard OBD-II ECUs (`7E0..7E7` → `7E8..7EF`) match ELM327's default
     * `ATAR` auto-receive filter; non-7Ex ECUs (`7B3`, `7A0`, `7C6`, `770`,
     * `730`, `744`) require an explicit `ATCRA` filter to avoid `NO DATA`.
     */
    val requiresExplicitRxFilter: Boolean
        get() = !txHeader.startsWith("7E", ignoreCase = true)

    companion object {
        val VCU = EcuConfig("VCU", "7E2", "7EA", "Vehicle Control Unit")
        val BMS = EcuConfig("BMS", "7E4", "7EC", "Battery Management System")
        val ICCU = EcuConfig("ICCU", "7E5", "7ED", "Integrated Charging Control Unit")
        val MOTOR = EcuConfig("Motor", "7E3", "7EB", "Motor / Inverter ECU")
        val CLUSTER = EcuConfig("Cluster", "7C6", "7CE", "Instrument Cluster")
        val HVAC = EcuConfig("HVAC", "7B3", "7BB", "HVAC System")
        val BCM = EcuConfig("BCM", "7A0", "7A8", "Body Control Module")
        val ESC = EcuConfig("ESC", "730", "738", "Stability Control / Dynamics")
        val BODY = EcuConfig("Body", "770", "778", "Body Gateway / Lighting", needsExtendedSession = true)
        val VCMS = EcuConfig("VCMS", "744", "74C", "Vehicle Charging Management", needsExtendedSession = true)

        val ALL = listOf(VCU, BMS, ICCU, MOTOR, CLUSTER, HVAC, BCM, ESC, BODY, VCMS)
    }
}

/**
 * Fault-isolated ECU scope: sets `ATSH` (plus `ATCRA` for non-7Ex ECUs and
 * `1003` extended diagnostic session when required), executes [block], and
 * restores `ATAR` in `finally` whenever an explicit receive filter was installed.
 *
 * Preserves the polling exception ladder: timeouts/errors log and return null;
 * [CancellationException] rethrows after cleanup.
 */
internal suspend fun <T> ObdTransport.withEcu(
    ecu: EcuConfig,
    block: suspend ObdTransport.() -> T?
): T? =
    try {
        sendCommand(ecu.atshCommand, timeoutMs = 2000)
        if (ecu.requiresExplicitRxFilter) {
            sendCommand(ecu.atcraCommand, timeoutMs = 2000)
        }
        if (ecu.needsExtendedSession) {
            sendCommand(ObdPids.DIAG_SESSION_EXTENDED, timeoutMs = 2000)
            delay(300)
        }
        block()
    } catch (e: TimeoutCancellationException) {
        Timber.d("${ecu.name} read timed out: ${e.message}")
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.d("${ecu.name} read failed: ${e.message}")
        null
    } finally {
        if (ecu.requiresExplicitRxFilter) {
            runCatching { sendCommand(ObdPids.FILTER_AUTO, timeoutMs = 2000) }
        }
    }
