package com.altnautica.gcs.core.skills.builtin

import com.altnautica.gcs.core.model.CommandResult
import com.altnautica.gcs.core.model.FlightMode
import com.altnautica.gcs.core.model.Vehicle
import com.altnautica.gcs.core.model.VehicleCommand

/** Firmware modes that hold position, best first, for the vehicle class. */
private fun holdCandidates(cls: VehicleClass): List<String> = when (cls) {
    VehicleClass.Multirotor, VehicleClass.Unknown -> listOf("BRAKE", "LOITER", "POSHOLD")
    VehicleClass.FixedWing -> listOf("LOITER")
    VehicleClass.Vtol -> listOf("QLOITER", "QHOVER", "LOITER")
    VehicleClass.Rover -> listOf("HOLD", "LOITER")
    VehicleClass.Sub -> listOf("POSHOLD")
}

/** The mode among [modes] that holds a vehicle of [cls] where it is, or null when it has none. */
internal fun holdMode(modes: List<FlightMode>, cls: VehicleClass): FlightMode? =
    holdCandidates(cls).firstNotNullOfOrNull { wanted -> modes.firstOrNull { it.name.equals(wanted, ignoreCase = true) } }

/**
 * Pause straight on [vehicle]'s flight controller, for when no agent answers: a running mission
 * pauses in place, anything else brakes into the vehicle's hold mode.
 */
suspend fun pauseOnFlightController(vehicle: Vehicle, missionRunning: Boolean): CommandResult {
    val beat = vehicle.telemetry.heartbeat.value
    val hold = if (missionRunning) null else holdMode(vehicle.control.availableModes.value, vehicleClass(beat?.vehicleType, beat?.mode?.name))
    return vehicle.control.run(hold?.let { VehicleCommand.SetMode(it) } ?: VehicleCommand.PauseMission)
}
