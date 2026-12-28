package com.altnautica.gcs.feature.node.groundstation

import com.altnautica.gcs.core.agent.model.FleetMembersWire
import com.altnautica.gcs.core.agent.model.ReservedSlotWire
import com.altnautica.gcs.core.agent.model.api.RouterView
import com.altnautica.gcs.core.model.FleetBearer
import com.altnautica.gcs.feature.node.common.arr
import com.altnautica.gcs.feature.node.common.bool
import com.altnautica.gcs.feature.node.common.double
import com.altnautica.gcs.feature.node.common.int
import com.altnautica.gcs.feature.node.common.long
import com.altnautica.gcs.feature.node.common.obj
import com.altnautica.gcs.feature.node.common.objects
import com.altnautica.gcs.feature.node.common.str
import com.altnautica.gcs.feature.node.common.strings
import kotlinx.serialization.json.JsonObject

/** One fleet slot on the ground station: a drone it carries (`GET /api/wfb/pair` `slots[]`). */
data class CarriedSlot(
    val slot: Int,
    val deviceId: String,
    val pairedAtMs: Long?,
    val systemIdConflict: Boolean,
    val relayCredential: String?,
)

/** A carried drone's relayed status row (`GET .../relayed/status` `peers[]`). */
data class RelayedPeer(
    val deviceId: String,
    val name: String?,
    val agentVersion: String?,
    val statusFresh: Boolean,
    val statusAgeS: Double?,
)

data class CarriedDrones(
    val slots: List<CarriedSlot>,
    /** Null when the station publishes no relayed status. */
    val peers: List<RelayedPeer>?,
    val primaryDroneId: String?,
    /** The drone the station's own controls are on, when it reports one. */
    val selectedId: String? = null,
    /** The link of each drone the fleet table lists, by device id. */
    val links: Map<String, FleetBearer> = emptyMap(),
    /** What the station says of a drone's link, by device id; only where there is something to say. */
    val linkNotes: Map<String, String> = emptyMap(),
    /** Removed drones that did not confirm; each keeps its slot. */
    val reserved: List<ReservedSlotWire> = emptyList(),
) {
    companion object {
        fun parse(pair: JsonObject?, relayed: JsonObject?, status: JsonObject?, fleet: FleetMembersWire? = null): CarriedDrones = CarriedDrones(
            slots = pair?.arr("slots")?.objects().orEmpty().mapNotNull { s ->
                val id = s.str("device_id") ?: return@mapNotNull null
                CarriedSlot(
                    slot = s.int("slot") ?: 0,
                    deviceId = id,
                    pairedAtMs = s.long("paired_at_ms"),
                    // The slot table hears the radio alone, so it only speaks for a drone the fleet table does not list.
                    systemIdConflict = fleet?.members?.firstOrNull { it.deviceId == id }?.systemIdConflict ?: (s.bool("system_id_conflict") == true),
                    relayCredential = s.str("relay_credential"),
                )
            }.sortedBy { it.slot },
            peers = relayed?.arr("peers")?.objects()?.mapNotNull { p ->
                val id = p.str("device_id") ?: return@mapNotNull null
                RelayedPeer(id, p.str("name"), p.str("agent_version"), p.bool("status_fresh") == true, p.double("status_age_s"))
            },
            primaryDroneId = status?.obj("paired_drone")?.str("device_id"),
            selectedId = fleet?.selected,
            links = fleet?.members.orEmpty().associate { it.deviceId to it.link },
            linkNotes = fleet?.members.orEmpty().mapNotNull { m -> m.linkNote?.takeIf { it.isNotBlank() }?.let { m.deviceId to it } }.toMap(),
            reserved = fleet?.reserved.orEmpty(),
        )
    }
}

/** The radio block of the ground station `/status` (`link`) plus its `/wfb` read. */
data class RadioLink(
    val state: String?,
    val diagnosis: String?,
    val rssiDbm: Double?,
    val snrDb: Double?,
    val noiseDbm: Double?,
    val bitrateMbps: Double?,
    val fecRecovered: Long?,
    val fecLost: Long?,
    val packetsReceived: Long?,
    val packetsLost: Long?,
    val lossPercent: Double?,
    val channel: Int?,
    val txPowerDbm: Double?,
    /** The agent's TX power ceiling (`tx_power_max_dbm`); it refuses anything above. */
    val txPowerMaxDbm: Int,
    val mcsIndex: Int?,
    val role: String?,
    /** `GET /api/v1/radio/adapters`; null when the agent does not serve it. */
    val adapters: RadioAdapters? = null,
    /** Whether `/status` carries the `uplink` field at all (an older agent does not). */
    val uplinkReported: Boolean = false,
    /** The uplink handover; null while the radio service is not reporting it. */
    val uplink: StationUplink? = null,
    /**
     * The station is re-pairing because its drone is on the air with a different key: the agent's
     * auto-pair re-arm (`link.pair_rearm`) is running with cause `mis_keyed`, the cockpit spec's
     * `gs_repairing` alert.
     */
    val repairing: Boolean = false,
    /** The radio path from `/wfb`: `kernel` or `userspace`; null before the radio reports it. */
    val backend: String? = null,
    /** The userspace radio driver's version from `/wfb`. */
    val radiodVersion: String? = null,
) {
    companion object {
        fun parse(status: JsonObject, wfb: JsonObject?): RadioLink {
            val link = status.obj("link") ?: JsonObject(emptyMap())
            return RadioLink(
                state = link.str("state"),
                diagnosis = link.str("link_diag"),
                rssiDbm = link.double("rssi_dbm"),
                snrDb = link.double("snr_db"),
                noiseDbm = link.double("noise_dbm"),
                bitrateMbps = link.double("bitrate_mbps"),
                fecRecovered = link.long("fec_recovered"),
                fecLost = link.long("fec_lost"),
                packetsReceived = link.long("packets_received"),
                packetsLost = link.long("packets_lost"),
                lossPercent = link.double("loss_percent"),
                channel = wfb?.int("channel") ?: link.int("channel"),
                txPowerDbm = wfb?.double("tx_power_dbm") ?: link.double("tx_power_dbm"),
                txPowerMaxDbm = (wfb?.double("tx_power_max_dbm") ?: link.double("tx_power_max_dbm"))
                    ?.toInt()?.takeIf { it >= 1 } ?: DEFAULT_TX_MAX_DBM,
                mcsIndex = link.int("mcs_index"),
                role = status.obj("role")?.str("current"),
                uplinkReported = status.containsKey("uplink"),
                uplink = StationUplink.parse(status.obj("uplink")),
                repairing = link.obj("pair_rearm")?.let { it.bool("active") == true && it.str("cause") == "mis_keyed" } == true,
                backend = wfb?.str("backend"),
                radiodVersion = wfb?.str("radiod_version"),
            )
        }

        /** The agent's ceiling when its config sets none. */
        const val DEFAULT_TX_MAX_DBM = 15

        /** The stepper's start value: the current power, held inside the ceiling. */
        fun txPowerStart(current: Double?, max: Int): Int = (current?.toInt() ?: minOf(5, max)).coerceIn(1, max)
    }
}

/**
 * The uplink handover of a ground station (`/status` `uplink`): `transmitting`,
 * or `standby` while a phone holds the fleet's uplink.
 */
data class StationUplink(
    val state: String,
    val holderDeviceId: String?,
    val holderName: String?,
    val sinceMs: Long?,
    /** When the box's presence watcher last heard the holder, unix ms. */
    val lastBeaconMs: Long?,
) {
    val standby: Boolean get() = state == "standby"

    companion object {
        fun parse(o: JsonObject?): StationUplink? {
            o ?: return null
            return StationUplink(
                state = o.str("state") ?: return null,
                holderDeviceId = o.str("holder_device_id"),
                holderName = o.str("holder_name"),
                sinceMs = o.long("since_ms"),
                lastBeaconMs = o.obj("watcher")?.long("last_beacon_ms"),
            )
        }
    }
}

/** One radio of the access point. Every radio uses the same name and passphrase. */
data class ApRadio(
    val id: String,
    /** The adapter it is tied to, by MAC address or USB port; empty is automatic. */
    val match: String,
    /** The interface it runs on; null without an adapter. */
    val iface: String?,
    val channel: Int,
    val widthMhz: Int,
    val standard: String,
    val maxStations: Int,
    val up: Boolean,
    /** Why it is not on the air, in the station's own words. */
    val error: String?,
    /** Null while the station cannot ask the radio. */
    val clients: Int?,
) {
    companion object {
        fun parse(o: JsonObject): ApRadio? = ApRadio(
            id = o.str("id") ?: return null,
            match = o.str("match").orEmpty(),
            iface = o.str("iface"),
            channel = o.int("channel") ?: return null,
            widthMhz = o.int("width_mhz") ?: return null,
            standard = o.str("standard") ?: return null,
            maxStations = o.int("max_stations") ?: return null,
            up = o.bool("up") == true,
            error = o.str("error"),
            clients = o.arr("clients")?.size,
        )
    }
}

data class AccessPoint(
    val enabled: Boolean?,
    val running: Boolean?,
    val ssid: String?,
    val radios: List<ApRadio>,
    val clients: Int,
    val standingDown: Boolean,
)

data class WifiClient(val connected: Boolean?, val ssid: String?, val signal: Int?, val ip: String?)

data class Modem(val enabled: Boolean?, val apn: String?, val capMb: Int?, val dataUsedMb: Int?, val state: String?)

data class StationNetwork(
    val ap: AccessPoint?,
    val client: WifiClient?,
    val ethernetLink: Boolean?,
    val ethernetIp: String?,
    val modem: Modem?,
    val activeUplink: String?,
    val priority: List<String>,
    val shareUplink: Boolean?,
    /** The agent's config load error; its config-derived fields are then null. */
    val configError: String? = null,
    /** The Wi-Fi router the fleet runs over; null while it is off or the station does not know of one. */
    val router: RouterView? = null,
) {
    companion object {
        fun parse(o: JsonObject, router: RouterView? = null): StationNetwork = StationNetwork(
            ap = o.obj("ap")?.let { ap ->
                AccessPoint(
                    enabled = ap.bool("enabled"),
                    running = ap.bool("running"),
                    ssid = ap.str("ssid"),
                    radios = ap.arr("radios")?.objects().orEmpty().mapNotNull(ApRadio::parse),
                    clients = ap.arr("connected_clients")?.size ?: 0,
                    standingDown = ap.bool("standing_down") == true,
                )
            },
            client = o.obj("wifi_client")?.let { c -> WifiClient(c.bool("connected"), c.str("ssid"), c.int("signal"), c.str("ip")) },
            ethernetLink = o.obj("ethernet")?.bool("link"),
            ethernetIp = o.obj("ethernet")?.str("ip"),
            modem = o.obj("modem_4g")?.let { m -> Modem(m.bool("enabled"), m.str("apn"), m.int("cap_mb"), m.int("data_used_mb"), m.str("state")) },
            activeUplink = o.str("active_uplink"),
            priority = o.arr("priority")?.strings().orEmpty(),
            shareUplink = o.bool("share_uplink"),
            configError = o.str("configError"),
            router = router,
        )
    }
}

/** One row of `GET .../network/client/scan`. */
data class ScannedNetwork(val ssid: String, val signalDbm: Int?, val channel: Int?, val security: String?) {
    val open: Boolean get() = security.isNullOrBlank() || security.equals("open", ignoreCase = true) || security == "--"

    companion object {
        fun parse(o: JsonObject): List<ScannedNetwork> = o.arr("networks")?.objects().orEmpty()
            .mapNotNull { n -> n.str("ssid")?.takeIf { it.isNotBlank() }?.let { ScannedNetwork(it, n.int("signal"), n.int("channel"), n.str("security")) } }
            // Strongest access point first, then one row per network name.
            .sortedByDescending { it.signalDbm ?: Int.MIN_VALUE }
            .distinctBy { it.ssid }
    }
}

data class MeshNeighbor(val mac: String, val tq: Int?, val lastSeenMs: Long?)

data class MeshGateway(val mac: String, val tq: Int?, val selected: Boolean)

data class MeshState(
    val role: String?,
    val configuredRole: String?,
    /** The agent's config load error, reported in place of [configuredRole]. */
    val configError: String? = null,
    val supportedRoles: List<String>,
    /** Null on a direct node (`E_NOT_IN_MESH`) or when no snapshot is current. */
    val up: Boolean?,
    val partition: Boolean?,
    val meshId: String?,
    /** The carrier the mesh runs on (`raw` on the raw-injection carrier). */
    val carrier: String? = null,
    val neighbors: List<MeshNeighbor>,
    val gateways: List<MeshGateway>,
) {
    companion object {
        fun parse(role: JsonObject, mesh: JsonObject?): MeshState = MeshState(
            role = role.str("role") ?: role.str("current"),
            configuredRole = role.str("configured"),
            configError = role.str("configError"),
            supportedRoles = role.arr("supported")?.strings().orEmpty(),
            up = mesh?.bool("up"),
            partition = mesh?.bool("partition"),
            meshId = mesh?.str("mesh_id"),
            carrier = mesh?.str("carrier"),
            neighbors = mesh?.arr("neighbors")?.objects().orEmpty().mapNotNull { n ->
                n.str("mac")?.let { MeshNeighbor(it, n.int("tq"), n.long("last_seen_ms")) }
            },
            gateways = mesh?.arr("gateways")?.objects().orEmpty().mapNotNull { g ->
                g.str("mac")?.let { MeshGateway(it, g.int("tq"), g.bool("selected") == true) }
            },
        )
    }
}

/** The receiver's pairing window (`GET .../pair/pending`). */
data class PairWindow(
    val open: Boolean,
    val closesAtMs: Long?,
    val code: String?,
    val pending: List<String>,
    val approved: List<String>,
) {
    companion object {
        fun parse(o: JsonObject): PairWindow = PairWindow(
            open = o.bool("open") == true,
            closesAtMs = o.long("closes_at_ms"),
            code = o.str("code"),
            pending = o.arr("pending")?.objects().orEmpty().mapNotNull { it.str("device_id") },
            approved = o.obj("approvals")?.keys?.toList().orEmpty(),
        )
    }
}
