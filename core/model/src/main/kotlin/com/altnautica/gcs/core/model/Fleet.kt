package com.altnautica.gcs.core.model

/** How much video a drone sends, from least to most; [wire] is the agent's word for it. */
enum class VideoTier(val wire: String) {
    Thumb("thumb"),
    Low("low"),
    Grid("grid"),
    Main("main"),
    ;

    companion object {
        /** The tier named [wire], or null for a word this build does not know. */
        fun of(wire: String?): VideoTier? = entries.firstOrNull { it.wire == wire }
    }
}

/** The link that carries a fleet drone's traffic to its ground station. */
enum class FleetBearer {
    /** The station's own hotspot. */
    Wifi,

    /** The Wi-Fi of the operator's router, which the station is wired to. */
    Router,

    /** The long-range radio. */
    Radio,
    None,
}

/**
 * A drone's place in a ground station's fleet, as the station reports it. The app reaches the
 * drone only through [groundId]; the drone holds no key of this phone.
 */
data class FleetMembership(
    val groundId: DeviceId,
    val slot: Int,
    val bearer: FleetBearer,
    val signalDbm: Int?,
    val tier: VideoTier?,
    /** The station's `/whep` camera name of the always-on stream; null while there is none. */
    val gridPath: String?,
    /** The `/whep` camera name of the full-quality stream. */
    val mainPath: String?,
    /**
     * Another drone of the fleet uses the same MAVLink system id. Nothing here is held back for it:
     * the station keeps the two apart. Programs that address drones by that id are refused there.
     */
    val systemIdConflict: Boolean,
    /** Null while the station does not know. */
    val armed: Boolean?,
    /** What the operator should know about its link, in the station's words; null when there is nothing to say. */
    val linkNote: String? = null,
)

/**
 * [station]'s fleet table lists this drone. Only such a station keeps one drone's traffic apart
 * from the others'; one without a table would take a drone's name for nothing and mix them.
 */
fun NodeSummary.inFleetOf(station: DeviceId): Boolean = fleet?.groundId == station

/**
 * This phone was paired with the node itself, so there is a pairing to undo. A drone listed
 * only because a ground station carries it was never paired here.
 */
val NodeSummary.hasOwnPairing: Boolean
    get() = Reach.Lan in reaches || (fleet == null && reaches.any { it is Reach.ViaGround })
