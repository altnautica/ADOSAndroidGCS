package com.altnautica.gcs.feature.home

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.altnautica.gcs.core.agent.node.LanNodeSource
import com.altnautica.gcs.core.data.home.SelectedVehicleStore
import com.altnautica.gcs.core.demo.DemoSettings
import com.altnautica.gcs.core.link.node.NodeRepository
import com.altnautica.gcs.core.link.vehicle.VehicleRepository
import com.altnautica.gcs.core.link.node.NodeVitals
import com.altnautica.gcs.core.link.node.NodeVitalsRepository
import com.altnautica.gcs.core.link.node.canFly
import com.altnautica.gcs.core.model.BlockReason
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.FcVariant
import com.altnautica.gcs.core.model.Liveness
import com.altnautica.gcs.core.model.NodeProfile
import com.altnautica.gcs.core.model.NodeSummary
import com.altnautica.gcs.core.model.Reach
import com.altnautica.gcs.core.model.VideoSource
import com.altnautica.gcs.core.model.hasOwnPairing
import com.altnautica.gcs.core.video.FleetPreviews
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class FleetCard(
    val node: NodeSummary,
    val vitals: NodeVitals,
    /** The node can open a cockpit: a drone, or a ground station carrying one, on a usable link. */
    val canFly: Boolean,
    /** A live drone whose agent can serve a video still. */
    val showThumbnail: Boolean,
    /** A live drone of a ground station's fleet that sends video: the station serves its small stream. */
    val showLiveVideo: Boolean,
    /** This phone was paired with the node, so it can be unpaired. */
    val canUnpair: Boolean,
    /**
     * The node's vitals can only come from its direct flight-controller link, and that link is
     * closed: nothing is connecting, so Home shows no vitals and no "Connecting…".
     */
    val directLinkClosed: Boolean,
    /**
     * Set when [vitals] are the last reading kept after the direct link closed: when that
     * reading was last heard (`elapsedRealtime`). Kept vitals carry no arm state.
     */
    val keptHeardAtMs: Long? = null,
    /**
     * The node is seen on the network but this phone holds no key for it (it is paired to
     * another GCS, or not claimed yet): nothing can reach its agent until it is paired here.
     */
    val needsPairing: Boolean = false,
    /** The node's agent refuses the key this phone holds: it was paired again elsewhere or reset. */
    val keyRefused: Boolean = false,
)

data class HomeUiState(
    val vehicles: List<FleetCard> = emptyList(),
    /** The stored selection when it is listed, otherwise the first vehicle. */
    val selected: FleetCard? = null,
    val loading: Boolean = true,
    /**
     * True while the phone's stored node keys cannot be read: paired nodes may be
     * missing, so Home says so and offers a retry rather than presenting them as never paired.
     */
    val savedNodesUnreadable: Boolean = false,
    val demoEnabled: Boolean = false,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    nodeRepository: NodeRepository,
    private val vitalsRepository: NodeVitalsRepository,
    private val lanNodes: LanNodeSource,
    private val selectedStore: SelectedVehicleStore,
    private val demoSettings: DemoSettings,
    vehicleRepository: VehicleRepository,
    private val previews: FleetPreviews,
) : ViewModel() {

    private val nodes = nodeRepository.nodes

    /** `elapsedRealtime`, the clock kept vitals are stamped with. */
    internal var clock: () -> Long = SystemClock::elapsedRealtime

    private val openLinks: Flow<Set<DeviceId>> = vehicleRepository.openVehicles.map { it.keys }.distinctUntilChanged()

    /** Vitals depend only on a node's id and reaches, so liveness ticks do not restart them. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val vitals: Flow<Map<DeviceId, ShownVitals>> = nodes
        .map { list -> list?.map { it.id to it.reaches } }
        .distinctUntilChanged()
        .flatMapLatest { keys ->
            if (keys.isNullOrEmpty()) {
                flowOf(emptyMap())
            } else {
                val current = nodes.value.orEmpty().associateBy { it.id }
                combine(
                    keys.map { (id, reaches) ->
                        val node = current[id] ?: placeholder(id, reaches)
                        val live = vitalsRepository.vitals(node).onStart { emit(NodeVitals.UNKNOWN) }
                        // A direct link reports nothing once closed: keep what it last reported, marked as kept.
                        val shown = if (vitalsNeedOpenLink(node)) {
                            live.keptWhileClosed(openLinks.map { id in it }.distinctUntilChanged()) { clock() }
                        } else {
                            live.map { ShownVitals(it) }
                        }
                        shown.map { id to it }
                    },
                ) { pairs -> pairs.toMap() }
            }
        }

    private val cards: Flow<List<FleetCard>?> = combine(nodes, vitals.onStart { emit(emptyMap()) }, openLinks) { list, v, open ->
        list?.sortedWith(FLEET_RANK)?.map {
            val shown = v[it.id]
            card(it, shown?.vitals ?: NodeVitals.UNKNOWN, linkOpen = it.id in open, keptHeardAtMs = shown?.keptHeardAtMs)
        }
    }

    val uiState: StateFlow<HomeUiState> = combine(
        cards,
        selectedStore.selected.onStart { emit(null) },
        lanNodes.savedNodesUnreadable,
        demoSettings.enabled.onStart { emit(false) },
    ) { list, stored, unreadable, demo ->
        HomeUiState(
            vehicles = list.orEmpty(),
            selected = list?.let { l -> pickSelected(l, stored) { it.node.id } },
            loading = list == null,
            savedNodesUnreadable = unreadable,
            demoEnabled = demo,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_GRACE_MS), HomeUiState())

    fun select(id: DeviceId) {
        viewModelScope.launch { selectedStore.select(id) }
    }

    /** Moves the selection [delta] vehicles along the row, wrapping at either end. */
    fun selectNext(delta: Int) {
        val state = uiState.value
        val list = state.vehicles
        if (list.isEmpty()) return
        val index = list.indexOfFirst { it.node.id == state.selected?.node?.id }.coerceAtLeast(0)
        select(list[(index + delta).mod(list.size)].node.id)
    }

    /** Turns demo mode on and selects the demo vehicle. */
    fun enableDemo() {
        viewModelScope.launch { selectedStore.select(demoSettings.enable()) }
    }

    fun retrySavedNodes() {
        viewModelScope.launch { lanNodes.retrySavedNodes() }
    }

    /** Where to pair [id] from (`host:port` as discovery last saw it), or null to pick it on the Connect screen. */
    fun pairingHost(id: DeviceId): String? = lanNodes.discoveredHost(id)

    /** Video stills for one vehicle; collected only while it is on screen. */
    fun thumbnails(id: DeviceId): Flow<ByteArray?> = vitalsRepository.thumbnails(id)

    /** The live video Home shows of a fleet drone, or null while there is none. */
    suspend fun preview(node: NodeSummary): VideoSource? = previews.source(node)

    companion object {
        private const val STOP_GRACE_MS = 5_000L

        /**
         * Order of the vehicle row: liveness first (as merged), then profile so
         * flyable vehicles lead and infrastructure trails. The sort is stable,
         * so the merger's alphabetical order holds inside each group.
         */
        internal val FLEET_RANK = compareBy<NodeSummary>({ it.liveness.ordinal }, { profileRank(it.profile) })

        /** Drone 0, Visor 1, Workstation 2, Ground station 3, unknown last. */
        fun profileRank(profile: NodeProfile): Int = when (profile) {
            NodeProfile.Drone -> 0
            NodeProfile.Visor -> 1
            NodeProfile.Workstation -> 2
            NodeProfile.GroundStation -> 3
            NodeProfile.Unknown -> 4
        }

        /**
         * [linkOpen] says whether the node's vehicle link is open now; it matters only for a node
         * whose vitals come from that link alone (see [vitalsNeedOpenLink]). [keptHeardAtMs] marks
         * [vitals] as a reading kept after that link closed.
         */
        fun card(node: NodeSummary, vitals: NodeVitals, linkOpen: Boolean, keptHeardAtMs: Long? = null): FleetCard {
            val agentReach = node.reaches.any { it == Reach.Lan || it is Reach.ViaGround }
            val liveDrone = node.profile == NodeProfile.Drone && node.liveness == Liveness.Live
            val fleet = node.fleet
            return FleetCard(
                node = node,
                // Without a word from the drone itself, what its station hears now.
                vitals = if (vitals.armed == null && liveDrone) vitals.copy(armed = fleet?.armed) else vitals,
                canFly = node.canFly(),
                showThumbnail = liveDrone && fleet == null && agentReach,
                showLiveVideo = liveDrone && fleet?.gridPath != null,
                canUnpair = node.hasOwnPairing,
                directLinkClosed = vitalsNeedOpenLink(node) && !linkOpen,
                keptHeardAtMs = keptHeardAtMs,
                needsPairing = NOT_PAIRED in node.reaches && node.reaches.all { it is Reach.Blocked },
                keyRefused = KEY_REFUSED in node.reaches,
            )
        }

        private val NOT_PAIRED = Reach.Blocked(BlockReason.NotPaired)
        private val KEY_REFUSED = Reach.Blocked(BlockReason.KeyRefused)

        /** No agent reports this node's vitals; they arrive only while its direct flight-controller link is open. */
        fun vitalsNeedOpenLink(node: NodeSummary): Boolean =
            node.reaches.none { it == Reach.Lan || it is Reach.ViaGround } && node.reaches.firstOrNull() == Reach.DirectFc

        /** The stored vehicle when it is in [items], otherwise the first one. */
        internal fun <T> pickSelected(items: List<T>, stored: DeviceId?, id: (T) -> DeviceId): T? =
            items.firstOrNull { id(it) == stored } ?: items.firstOrNull()

        internal fun placeholder(id: DeviceId, reaches: List<Reach>) = NodeSummary(
            id = id, name = id.value, profile = NodeProfile.Unknown, reaches = reaches, liveness = Liveness.Offline,
            agentVersion = null, fcVariant = FcVariant.Unknown, carriedDroneId = null, lastSeenMs = null,
        )
    }
}
