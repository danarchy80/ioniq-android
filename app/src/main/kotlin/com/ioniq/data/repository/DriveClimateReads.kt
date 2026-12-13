package com.ioniq.data.repository

import com.ioniq.ble.ObdTransport
import com.ioniq.obd.EcuConfig
import com.ioniq.obd.IoniqPids
import com.ioniq.obd.VehicleParsers
import com.ioniq.obd.withEcu

internal data class DriveClimateReads(
    val vcu: VehicleParsers.VcuStatus?,
    val motor: VehicleParsers.MotorData?,
    val hvac: VehicleParsers.HvacData?
)

internal suspend fun ObdTransport.readDriveClimate(): DriveClimateReads = DriveClimateReads(
    vcu = withEcu(EcuConfig.VCU) {
        readPid(IoniqPids.Vcu.DRIVE_STATUS)?.let(VehicleParsers::parseVcu)
    },
    motor = withEcu(EcuConfig.MOTOR) {
        readPid(IoniqPids.Motor.MOTOR_DATA)?.let(VehicleParsers::parseMotor)
            ?: readPid(IoniqPids.Motor.MOTOR_DATA_ALT)?.let(VehicleParsers::parseMotor)
    },
    hvac = withEcu(EcuConfig.HVAC) { readPid(IoniqPids.Hvac.CLIMATE)?.let(VehicleParsers::parseHvac) }
)
