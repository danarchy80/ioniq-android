package com.ioniq.bluelink

object WakeCooldownGuard {
    const val COOLDOWN_MS: Long = 15L * 60L * 1000L
    const val MIN_AUX_SOC_PCT: Float = 40.0f
    const val MIN_AUX_VOLTAGE_V: Float = 12.0f

    sealed interface Decision {
        data object Allowed : Decision
        data class CooldownActive(val remainingSeconds: Int) : Decision
        data class LowAuxBattery(val reason: String) : Decision
    }

    fun evaluate(
        nowMs: Long,
        lastWakeMs: Long,
        auxSoc: Float?,
        auxVoltage: Float?
    ): Decision {
        if (auxSoc != null && auxSoc < MIN_AUX_SOC_PCT) {
            return Decision.LowAuxBattery("12V battery low (${auxSoc.toInt()}% < 40%) — car wake blocked")
        }
        if (auxVoltage != null && auxVoltage < MIN_AUX_VOLTAGE_V) {
            return Decision.LowAuxBattery("12V voltage low (${
                "%.1f".format(auxVoltage)
            }V < 12.0V) — car wake blocked")
        }
        if (lastWakeMs > 0L) {
            val elapsed = nowMs - lastWakeMs
            if (elapsed in 0 until COOLDOWN_MS) {
                val remSec = ((COOLDOWN_MS - elapsed + 999L) / 1000L).toInt()
                return Decision.CooldownActive(remSec)
            }
        }
        return Decision.Allowed
    }
}