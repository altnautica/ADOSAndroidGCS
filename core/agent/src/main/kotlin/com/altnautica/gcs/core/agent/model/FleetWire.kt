package com.altnautica.gcs.core.agent.model

import com.altnautica.gcs.core.agent.model.api.RouterView
import com.altnautica.gcs.core.model.FleetBearer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// The ground station's fleet routes (`/api/v1/ground-station/fleet/...`) and a drone's
// `/api/video/tier`, decoded by hand. A value the agent could not read is null, never zero.

/** `GET /fleet/members`: every hotspot and every registered drone, rebuilt once a second. */
@Serializable
data class FleetMembersWire(
    val v: Int = 0,
    /** The drone the station's own cockpit, controller and front panel follow; null with several and none chosen. */
    val selected: String? = null,
    val summary: FleetSummaryWire = FleetSummaryWire(),
    val hotspots: List<HotspotWire> = emptyList(),
    /** The operator's Wi-Fi router drones reach the station over; null while it is off. */
    val router: RouterView? = null,
    /** Every registered drone, in slot order. */
    val members: List<FleetMemberWire> = emptyList(),
    /** The slots of removed drones that did not confirm, in slot order. */
    val reserved: List<ReservedSlotWire> = emptyList(),
)

/** The slot of a removed drone that did not confirm: it may still answer on it, so no new drone gets the slot. */
@Serializable
data class ReservedSlotWire(
    @SerialName("device_id") val deviceId: String,
    val slot: Int,
    val name: String = "",
    /** Why it did not confirm, in words for the operator. */
    val reason: String = "",
)

@Serializable
data class FleetSummaryWire(
    val drones: Int = 0,
    val wifi: Int = 0,
    val rtl: Int = 0,
    val offline: Int = 0,
    @SerialName("focus_used") val focusUsed: Int = 0,
    @SerialName("focus_max") val focusMax: Int = 0,
)

/** One hotspot radio as the fleet view reports it. */
@Serializable
data class HotspotWire(
    val id: String,
    val iface: String? = null,
    val bssid: String? = null,
    val channel: Int? = null,
    @SerialName("width_mhz") val widthMhz: Int? = null,
    val standard: String? = null,
    val up: Boolean = false,
    /** Why the radio is not up. */
    val error: String? = null,
    val stations: Int? = null,
    @SerialName("max_stations") val maxStations: Int? = null,
    @SerialName("busy_pct") val busyPct: Double? = null,
)

/** One drone of the fleet. */
@Serializable
data class FleetMemberWire(
    @SerialName("device_id") val deviceId: String,
    val slot: Int,
    val name: String = "",
    /** `wifi`, `rtl` or `none`. */
    val bearer: String? = null,
    @SerialName("ap_id") val apId: String? = null,
    /** Its Wi-Fi link runs over the station's router, not one of its hotspots. */
    @SerialName("via_router") val viaRouter: Boolean = false,
    val group: String? = null,
    @SerialName("signal_dbm") val signalDbm: Int? = null,
    @SerialName("rx_mbps") val rxMbps: Double? = null,
    @SerialName("retry_pct") val retryPct: Double? = null,
    /** `main`, `grid`, `low` or `thumb`. */
    val tier: String? = null,
    @SerialName("tier_pinned") val tierPinned: Boolean = false,
    val focus: Boolean = false,
    val armed: Boolean? = null,
    /** Charge left, 0-100. */
    @SerialName("battery_pct") val batteryPct: Double? = null,
    @SerialName("system_id_conflict") val systemIdConflict: Boolean = false,
    @SerialName("detections_hz") val detectionsHz: Double? = null,
    /** Unix milliseconds on the ground station's clock. */
    @SerialName("last_seen_ms") val lastSeenMs: Long? = null,
    /** What an operator should know about its link, in the station's words. */
    @SerialName("link_note") val linkNote: String? = null,
    val video: MemberVideoWire = MemberVideoWire(),
) {
    /** The link that carries it now. */
    val link: FleetBearer
        get() = when (bearer) {
            "wifi" -> if (viaRouter) FleetBearer.Router else FleetBearer.Wifi
            "rtl" -> FleetBearer.Radio
            else -> FleetBearer.None
        }
}

/** What of a drone's video reaches the ground station; the paths are `/whep` camera names. */
@Serializable
data class MemberVideoWire(
    @SerialName("grid_path") val gridPath: String? = null,
    @SerialName("main_path") val mainPath: String? = null,
    @SerialName("grid_kbps") val gridKbps: Double? = null,
    @SerialName("main_kbps") val mainKbps: Double? = null,
    @SerialName("last_frame_age_ms") val lastFrameAgeMs: Long? = null,
)

/** `POST /fleet/focus`: raise [deviceId] to full quality while [holder] keeps renewing. */
@Serializable
data class FocusRequestWire(
    @SerialName("device_id") val deviceId: String,
    val holder: String,
    @SerialName("ttl_s") val ttlS: Int,
)

@Serializable
data class FocusResultWire(
    @SerialName("device_id") val deviceId: String,
    val granted: Boolean,
    val tier: String? = null,
    /** Why it was refused, in words for the operator. */
    val reason: String? = null,
    /** The drones that lost focus to make room. */
    val released: List<String> = emptyList(),
)

@Serializable
data class FocusReleasedWire(val released: Boolean = false)

/** `POST /fleet/select`: put the station's own controls on [deviceId]; [confirm] takes them off an armed drone. */
@Serializable
data class SelectRequestWire(
    @SerialName("device_id") val deviceId: String,
    val confirm: Boolean,
)

@Serializable
data class SelectResultWire(@SerialName("device_id") val deviceId: String? = null)

/** `POST /api/video/tier`: with a [holder] a lease of [ttlS] seconds, without one the base tier. */
@Serializable
data class VideoTierRequest(
    val tier: String,
    val holder: String? = null,
    @SerialName("ttl_s") val ttlS: Int? = null,
)

/** What a drone's encoder applied, as every `/api/video/tier` call answers. */
@Serializable
data class VideoTierState(
    val tier: String,
    @SerialName("base_tier") val baseTier: String? = null,
    /** The drone always runs its full-quality stream; the tier sets only its second one. */
    val dual: Boolean = false,
    val width: Int? = null,
    val height: Int? = null,
    val fps: Int? = null,
    @SerialName("bitrate_kbps") val bitrateKbps: Int? = null,
    val leases: List<VideoTierLease> = emptyList(),
)

@Serializable
data class VideoTierLease(
    val holder: String,
    val tier: String,
    @SerialName("expires_in_s") val expiresInS: Double? = null,
)
