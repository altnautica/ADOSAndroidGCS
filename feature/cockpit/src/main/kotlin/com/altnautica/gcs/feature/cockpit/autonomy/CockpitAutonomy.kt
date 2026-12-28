package com.altnautica.gcs.feature.cockpit.autonomy

import com.altnautica.gcs.core.skills.hud.freshPilot
import com.altnautica.gcs.feature.cockpit.band.freshHeartbeatArmed
import com.altnautica.gcs.core.agent.http.AgentResult
import com.altnautica.gcs.core.agent.nav.AutonomyControlApi
import com.altnautica.gcs.core.agent.node.LocalNodeApis
import com.altnautica.gcs.core.data.cockpit.CockpitSettingsRepository
import com.altnautica.gcs.core.extensions.data.ApiResult
import com.altnautica.gcs.core.extensions.data.ExtensionRepository
import com.altnautica.gcs.core.extensions.data.PerceptionFeed
import com.altnautica.gcs.core.link.services.VehicleServices
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.GpsFix
import com.altnautica.gcs.core.model.MissionState
import com.altnautica.gcs.core.model.PilotState
import com.altnautica.gcs.core.model.Skill
import com.altnautica.gcs.core.model.VehicleTelemetry
import com.altnautica.gcs.core.model.VideoSource
import com.altnautica.gcs.core.skills.MonotonicClock
import com.altnautica.gcs.core.skills.builtin.EkfSourceSetSkill
import com.altnautica.gcs.core.skills.builtin.SkillArgs
import com.altnautica.gcs.feature.cockpit.CockpitEvent
import com.altnautica.gcs.feature.cockpit.UI_STOP_MS
import com.altnautica.gcs.feature.cockpit.VideoUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import com.altnautica.gcs.feature.cockpit.hud.layers.ArRules
import com.altnautica.gcs.feature.cockpit.hud.layers.LayerController
import com.altnautica.gcs.feature.cockpit.hud.layers.VisionChange
import com.altnautica.gcs.feature.cockpit.hud.layers.VisionEngine
import com.altnautica.gcs.feature.cockpit.hud.layers.visionError
import com.altnautica.gcs.feature.cockpit.hud.layers.visionRestart
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Minimap frame: the tile map, or the local north/east frame. */
enum class MinimapFrame { Map, Local }

/**
 * Host-side autonomy state for the cockpit: the feeds, the designated target, the
 * re-acquire mode toggle, the nav-source chip and the minimap frame. The resolver and
 * every drawing read from here; nothing here draws.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class CockpitAutonomy(
    private val scope: CoroutineScope,
    private val clock: MonotonicClock,
    private val node: StateFlow<DeviceId?>,
    private val telemetry: StateFlow<VehicleTelemetry?>,
    services: StateFlow<VehicleServices?>,
    private val video: StateFlow<VideoUi>,
    skills: StateFlow<List<Skill>>,
    tick: StateFlow<Long>,
    private val repository: ExtensionRepository,
    perception: PerceptionFeed,
    localApis: Set<LocalNodeApis>,
    private val settings: CockpitSettingsRepository,
    private val events: MutableSharedFlow<CockpitEvent>,
    private val activate: (String, Map<String, Any?>) -> Unit,
    /** The onboard pilot's state as the flight-state chip reads it. */
    private val pilotState: StateFlow<PilotState?>,
    /** Where the feed parses stream frames ([AutonomyFeed]). */
    parseContext: CoroutineContext = EmptyCoroutineContext,
) {
    /** The video data layers: frames, flags, view and compute leases. */
    val layers: LayerController = LayerController(
        scope, node, settings,
        engine = object : VisionEngine {
            override suspend fun demand(node: DeviceId, body: kotlinx.serialization.json.JsonObject) {
                val api = engineApi(node) ?: return
                // Detection is the one demand that names no kind.
                if (!api.detectionHeldByStream || "kind" in body) api.visionDemand(body)
            }

            override suspend fun status(node: DeviceId) = (engineApi(node)?.visionStatus() as? AgentResult.Ok)?.value

            override suspend fun setDetector(node: DeviceId, modelId: String) = engineApi(node)?.setDetector(modelId) is AgentResult.Ok

            override suspend fun enabled(node: DeviceId) = engineApi(node)?.visionEnabled()?.getOrNull()

            override suspend fun turnOn(node: DeviceId): VisionChange {
                val api = engineApi(node) ?: return VisionChange.Failed(null)
                when (val w = api.setVisionEnabled(true)) {
                    null -> return VisionChange.Failed(null)
                    is AgentResult.Err -> return VisionChange.Failed(visionError(w.error))
                    is AgentResult.Ok -> Unit
                }
                return restart(node)
            }

            override suspend fun restart(node: DeviceId): VisionChange = visionRestart(engineApi(node)?.restartVision())

            override suspend fun restartAgent(node: DeviceId): VisionChange = when (val r = engineApi(node)?.restartAgent()) {
                null -> VisionChange.Failed(null)
                is AgentResult.Ok -> VisionChange.Ok
                is AgentResult.Err -> VisionChange.Failed(visionError(r.error))
            }
        },
        now = clock::nowMs,
        // Only a fresh pilot frame decides armed; an old one falls back to a fresh heartbeat,
        // and an unknown arm state (no fresh source) counts as possibly armed and airborne.
        previewAllowed = {
            val pilot = freshPilot(feed.pilot.value, clock.nowMs())
            if (pilot != null) {
                pilot.armed == false || pilot.owner == com.altnautica.gcs.core.model.PilotOwner.Pilot || pilot.owner == com.altnautica.gcs.core.model.PilotOwner.FcMode
            } else {
                fcArmed() == false
            }
        },
        armed = { (freshPilot(feed.pilot.value, clock.nowMs())?.armed ?: fcArmed()) != false },
    )

    /** The flight controller's arm state from a fresh heartbeat; null when unknown. */
    private fun fcArmed(): Boolean? = freshHeartbeatArmed(telemetry.value?.heartbeat?.value, clock.nowMs())

    val feed: AutonomyFeed = AutonomyFeed(scope, clock, node, repository, perception, localApis, layers.store, layers.outbound, ::etaCamera, parseContext, layers.detecting)

    /**
     * Whether the cockpit is started (on screen). The chip's ETA lease, like every overlay
     * lease, is held only while it is: hidden, no `?view=` poll goes out and the agent drops
     * the lease once its TTL runs out.
     */
    @Volatile
    var shown: Boolean = false

    /**
     * The camera the chip reads the mission ETA from while the cockpit is shown and a mission
     * runs or is paused, else null: the vehicle's first leg that does not look down, whichever
     * camera the overlay follows. The agent puts the ETA on the next waypoint only where it is
     * in frame, which a belly leg rarely has.
     */
    private fun etaCamera(): String? {
        if (!shown) return null
        val state = freshPilot(pilotState.value, clock.nowMs())?.mission?.state
        if (state != MissionState.Active && state != MissionState.Paused) return null
        return video.value.streams.firstOrNull { it.role != ROLE_DOWN }?.id ?: PRIMARY_CAMERA
    }

    /**
     * Seconds to the next waypoint for the flight-state chip: from the overlay's `ar` frame
     * when its camera carries it, else from the chip's own ETA lease ([AutonomyFeed.etaAr]).
     */
    fun missionEtaS(): Float? {
        val now = clock.nowMs()
        val ar = layers.store.ar
        return ArRules.nextWaypointEtaS(ar.cur, ar.ageMs(now)) ?: ArRules.nextWaypointEtaS(feed.etaAr.cur, feed.etaAr.ageMs(now))
    }

    /** The node's vision routes: in-process for a simulated node, else its agent. */
    private suspend fun engineApi(id: DeviceId): com.altnautica.gcs.core.agent.nav.AutonomyFeedApi? = feed.local(id) ?: repository.api(id)

    /** The clock every feed timestamp is on. */
    fun nowMs(): Long = clock.nowMs()

    /** The waiting prompt a fresh follow state asks for (`holding-await-operator`), or null. */
    fun followPrompt(): FollowPrompt? =
        feed.follow.value?.takeIf { clock.nowMs() - it.atMs <= TargetState.FOLLOW_STALE_MS }?.let { FollowPrompts.of(it.value) }

    /** Camera of the main video; the agent's primary camera when no tab is selected. */
    fun mainCamera(v: VideoUi = video.value): String = v.selectedStreamId ?: PRIMARY_CAMERA

    /** Camera of the picture-in-picture video, or null without one. */
    fun pipCamera(v: VideoUi = video.value): String? = (v.pip as? VideoSource.AgentWhep)?.streamId

    /** True when [cameraId] is a down-looking leg (no off-frame arrows there). */
    fun isDownCamera(cameraId: String): Boolean = video.value.streams.firstOrNull { it.id == cameraId }?.role == ROLE_DOWN

    private val _designation = MutableStateFlow<Designation?>(null)
    val designation: StateFlow<Designation?> = _designation.asStateFlow()

    /** True when follow-me's skill is installed on the flown node. */
    val followInstalled: StateFlow<Boolean> = skills.map { list -> list.any { it.id == FOLLOW_SKILL_ID } }
        .distinctUntilChanged().stateIn(scope, SharingStarted.WhileSubscribed(UI_STOP_MS), false)

    /** The flown node's manifest parameters of [pluginId] named in [keys], in [keys] order: a skill's Tweak panel. */
    fun pluginParameters(pluginId: String, keys: List<String>): kotlinx.coroutines.flow.Flow<List<com.altnautica.gcs.core.extensions.parameters.PluginParameter>> =
        node.flatMapLatest { id ->
            if (id == null || keys.isEmpty()) {
                kotlinx.coroutines.flow.flowOf(emptyList())
            } else {
                repository.extensions(id).map { s ->
                    val ext = (s as? com.altnautica.gcs.core.extensions.data.ExtensionsState.Loaded)?.extensions?.firstOrNull { it.pluginId == pluginId }
                    val byKey = ext?.contributions?.parameters.orEmpty().associateBy { it.key }
                    keys.mapNotNull { byKey[it] }
                }
            }
        }

    // ---- Target memory (waiting mark rect, prediction ghost) ---------------------------

    private var lastFollowedRect: Box? = null
    private var lastFollowedAtMs: Long? = null
    private var lostAtMs: Long? = null
    private var lastPhase: FollowPhase? = null
    private val feet = ArrayDeque<Triple<Long, Float, Float>>()
    private var ghost: List<Pair<Float, Float>> = emptyList()

    /** What hid the subject in the current recovery (`narrow` or `wide`), for the re-acquired toast. */
    private var recoveryOccluder: String? = null

    /** Leg geometry from the agent's camera roster: horizontal FOV and mount pitch, by camera id. */
    private val legs = MutableStateFlow<Map<String, Pair<Float?, Float?>>>(emptyMap())

    private fun loadLegs() {
        scope.launch {
            node.collectLatest { id ->
                legs.value = emptyMap()
                if (id == null || feed.local(id) != null) return@collectLatest
                while (true) {
                    val r = repository.api(id)?.cameras() as? ApiResult.Ok
                    if (r != null) {
                        legs.value = r.value.associate { it.id to (it.fovDeg to it.mountPitchDeg) }
                        return@collectLatest
                    }
                    delay(LEGS_RETRY_MS)
                }
            }
        }
    }

    /** HUD v2 §4 for [cameraId] at [nowMs]; reads the latest feed values. */
    fun resolve(cameraId: String, nowMs: Long, videoLost: Boolean, vehicleYawDeg: Float?): List<DrawItem> {
        val f = feed.follow.value
        val batch = feed.batches.value[cameraId]
        val (hfov, pitch) = legs.value[cameraId] ?: (null to null)
        return TargetState.resolveTargets(
            batch = batch,
            cameraId = cameraId,
            designated = _designation.value,
            follow = f?.value,
            followAgeMs = f?.let { nowMs - it.atMs } ?: Long.MAX_VALUE,
            events = feed.events.value,
            nowMs = nowMs,
            opts = ResolveOptions(
                videoLost = videoLost,
                vehicleYawDeg = vehicleYawDeg,
                cameraIsDown = isDownCamera(cameraId),
                lastFollowedRect = lastFollowedRect,
                lastFollowedAtMs = lastFollowedAtMs,
                lostAtMs = lostAtMs,
                ghost = ghost,
                cameraHfovDeg = hfov,
                cameraVfovDeg = hfov?.let { h -> batch?.let { HudGeometry.verticalFov(h, it.frameWidth, it.frameHeight) } },
                cameraPitchDeg = pitch ?: 0f,
            ),
        )
    }

    private fun observeTargets() {
        scope.launch {
            feed.batches.collect { all ->
                val d = _designation.value ?: return@collect
                val box = all[d.cameraId]?.items?.firstOrNull { it.trackId != null && it.trackId == d.trackId }?.box ?: return@collect
                val now = clock.nowMs()
                lastFollowedRect = box
                lastFollowedAtMs = now
                feet.addLast(Triple(now, box.cx, box.bottom))
                while (feet.isNotEmpty() && (now - feet.first().first > GHOST_WINDOW_MS || feet.size > GHOST_MAX)) feet.removeFirst()
            }
        }
        scope.launch {
            feed.follow.collect { stamped ->
                val f = stamped?.value ?: return@collect
                val now = clock.nowMs()
                if (f.phase.recovering && lastPhase?.recovering != true) recoveryOccluder = null
                if (f.phase.recovering) f.occluder?.let { recoveryOccluder = it.kind }
                if (f.phase == FollowPhase.Idle) recoveryOccluder = null
                if (f.phase != lastPhase) {
                    if (f.phase == FollowPhase.Predicting) ghost = feet.map { it.second to it.third }
                    // Holding for the operator keeps the designation: searching again seeks the
                    // same subject, and picking a target replaces it.
                    if (f.phase == FollowPhase.HoldingAwaitOperator) lostAtMs = now
                    lastPhase = f.phase
                }
                // Follow-me designates on the agent; the host store mirrors its track.
                val tracking = f.phase in MIRRORED_PHASES && f.trackId != null
                if (tracking && _designation.value?.trackId != f.trackId) {
                    _designation.value = Designation(f.predicted?.cameraId ?: mainCamera(), f.trackId, null)
                }
                followSettings.settleEchoed(f)
            }
        }
        scope.launch {
            var seen = emptySet<FollowEvent>()
            feed.events.collect { list ->
                for (e in list - seen) when (e) {
                    is FollowEvent.Reacquired -> {
                        _designation.value = Designation(_designation.value?.cameraId ?: mainCamera(), e.trackId, null)
                        events.tryEmit(CockpitEvent.Reacquired(e.trackId, e.similarity, e.gapS, recoveryOccluder))
                    }
                    is FollowEvent.Lost -> {
                        lostAtMs = e.atMs
                        if (!e.awaitingOperator) _designation.value = null
                    }
                    is FollowEvent.Stopped -> _designation.value = null
                }
                seen = list.toSet()
            }
        }
    }

    // ---- Designation ----------------------------------------------------------------

    /** Locks [item]'s detection on [cameraId]: `POST /api/vision/designate` with its frame-px box. */
    fun lock(item: DrawItem, cameraId: String) {
        item.detection?.let { lockDetection(it, cameraId) }
    }

    /**
     * The controller's designate (touchpad click): locks the detection under the centre
     * reticle of [cameraId]'s latest batch, else the one nearest it. With nothing detected
     * it says so rather than doing nothing.
     */
    fun designateCentre(cameraId: String) {
        val batch = feed.batches.value[cameraId]
        val d = batch?.let { centreDetection(it) }
        if (d == null) {
            events.tryEmit(CockpitEvent.TargetRefused(REASON_NO_TARGET))
            return
        }
        lockDetection(d, cameraId)
    }

    /**
     * Locks the likely match a waiting follow asks about, on its own track only. Its newest
     * detection says where it is now; the follow's own box does while the batch lacks it.
     */
    fun confirmCandidate() {
        val f = feed.follow.value?.value ?: return
        val seen = f.candidate ?: return
        val track = f.candidateTrackId ?: return
        val live = feed.batches.value[seen.cameraId]?.items?.firstOrNull { it.trackId == track }
        lockDetection(live ?: Detection(seen.box, classLabel = "", confidence = 0f, trackId = track, lockState = null), seen.cameraId)
    }

    private fun lockDetection(d: Detection, cameraId: String) {
        scope.launch {
            val refused = designate(designateBody(d, cameraId))
            if (refused == null) _designation.value = Designation(cameraId, d.trackId, d.box.takeIf { d.trackId == null })
            else events.tryEmit(CockpitEvent.TargetRefused(refused))
        }
    }

    /** Releases the host designation (the what's-locked chip `×`). */
    fun release() {
        _designation.value = null
    }

    /** Null once the agent took the designation, else the reason key of its refusal. */
    private suspend fun designate(body: JsonObject): String? {
        val id = node.value ?: return REASON_REFUSED
        val local = feed.local(id)
        return if (local != null) localRefusal((local as? AutonomyControlApi)?.designate(body)) else nodeRefusal(repository.api(id)?.designate(body))
    }

    // ---- Follow-me settings (re-acquire mode, when unsure, predictive search) ---------

    private val followSettings = FollowSettings(scope, node, feed, repository, events)

    /** Written follow-me settings not yet echoed by `follow.state` ([FollowSettings.pending]). */
    val followSettingsPending: StateFlow<Map<String, JsonPrimitive>> get() = followSettings.pending

    /** Writes follow-me setting [key] = [value] ([FollowSettings.set]). */
    fun setFollowSetting(key: String, value: JsonPrimitive) = followSettings.set(key, value)

    /** Writes one follow-me config key on the flown node; true once the node took it. */
    suspend fun writeFollowConfig(key: String, value: JsonPrimitive): Boolean = followSettings.write(key, value)

    // ---- Nav source -------------------------------------------------------------------

    private val commandedSet = MutableStateFlow<Int?>(null)

    /** EK3_SRC params of the flown vehicle, by name. */
    val ekfParams: StateFlow<Map<String, Int>> = services.flatMapLatest { s ->
        s?.params?.snapshot?.map { snap ->
            snap.values.filterKeys { it.startsWith("EK3_SRC") }.mapValues { it.value.value.toInt() }
        } ?: flowOf(emptyMap())
    }.distinctUntilChanged().stateIn(scope, SharingStarted.WhileSubscribed(UI_STOP_MS), emptyMap())

    /** The nav chip's inputs ([navInputsOnTick]). */
    val navInputsState: StateFlow<NavInputs?> = navInputsOnTick(scope, clock, telemetry, feed.nav, tick, commandedSet, ekfParams, pilotState)

    val navChip: StateFlow<NavChip?> = navInputsState.map { it?.let(NavSource::resolve) }
        .distinctUntilChanged().stateIn(scope, SharingStarted.WhileSubscribed(UI_STOP_MS), null)

    /** Switches EKF source set [set] through the hold-to-confirm skill. */
    fun useSourceSet(set: Int) {
        commandedSet.value = set
        activate(EkfSourceSetSkill.id, mapOf(SkillArgs.EKF_SOURCE_SET to set))
    }

    // ---- Minimap frame ----------------------------------------------------------------

    val minimapPin: StateFlow<String> = node.flatMapLatest { id ->
        id?.let { settings.minimapMode(it.value) } ?: flowOf(CockpitSettingsRepository.MINIMAP_AUTO)
    }.stateIn(scope, SharingStarted.WhileSubscribed(UI_STOP_MS), CockpitSettingsRepository.MINIMAP_AUTO)

    fun setMinimapPin(mode: String) {
        val id = node.value ?: return
        scope.launch { settings.setMinimapMode(id.value, mode) }
    }

    private var noFixSinceMs: Long? = null

    val minimapFrame: StateFlow<MinimapFrame> = combine(navInputsState, minimapPin) { inputs, pin ->
        val now = clock.nowMs()
        val noFix = (inputs?.gpsFixType ?: 0) < 3
        noFixSinceMs = if (noFix) noFixSinceMs ?: now else null
        val posxy = inputs?.let { it.params[NavSource.param(NavSource.activeSet(it), "POSXY")] }
        when (pin) {
            CockpitSettingsRepository.MINIMAP_LOCAL -> MinimapFrame.Local
            CockpitSettingsRepository.MINIMAP_MAP -> MinimapFrame.Map
            else -> if ((noFixSinceMs?.let { now - it > NO_FIX_LOCAL_MS } == true) || posxy == NavSource.SRC_EXTNAV || posxy == NavSource.SRC_NONE) {
                MinimapFrame.Local
            } else {
                MinimapFrame.Map
            }
        }
    }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, MinimapFrame.Map)

    init {
        feed.start()
        observeTargets()
        loadLegs()
        scope.launch {
            var previous = MinimapFrame.Map
            minimapFrame.collect { frame ->
                if (frame == MinimapFrame.Local && previous == MinimapFrame.Map && minimapPin.value == CockpitSettingsRepository.MINIMAP_AUTO) {
                    events.tryEmit(CockpitEvent.MinimapLocal)
                }
                previous = frame
            }
        }
    }

    companion object {
        const val PRIMARY_CAMERA = "main"
        const val ROLE_DOWN = "down"
        const val FOLLOW_PLUGIN_ID = "com.altnautica.follow-me"
        const val FOLLOW_SKILL_ID = "$FOLLOW_PLUGIN_ID:follow-me"
        const val REACQUIRE_KEY = "reacquire_mode"
        const val UNCERTAIN_KEY = "uncertain_mode"
        const val PREDICTIVE_KEY = "predictive_search"
        const val STRICT = "strict"
        const val SMART = "smart"
        const val ECHO_TIMEOUT_MS = 3_000L
        const val NO_FIX_LOCAL_MS = 2_000L
        const val GHOST_WINDOW_MS = 1_000L
        const val GHOST_MAX = 30
        const val LEGS_RETRY_MS = 10_000L
        const val REASON_REFUSED = "commandRejected"

        /** Designate found no detection in view. */
        const val REASON_NO_TARGET = "noTargetInView"

        /** The detection whose box holds the frame centre (the smallest, if several), else the nearest box centre. */
        fun centreDetection(batch: DetectionBatch): Detection? {
            val cx = batch.frameWidth / 2
            val cy = batch.frameHeight / 2
            val under = batch.items.filter { cx in it.box.x..it.box.right && cy in it.box.y..it.box.bottom }
            if (under.isNotEmpty()) return under.minBy { it.box.w * it.box.h }
            return batch.items.minByOrNull { (it.box.cx - cx) * (it.box.cx - cx) + (it.box.cy - cy) * (it.box.cy - cy) }
        }
        private val MIRRORED_PHASES = setOf(
            FollowPhase.Acquiring, FollowPhase.Following, FollowPhase.Holding,
            FollowPhase.Predicting, FollowPhase.Repositioning, FollowPhase.Searching, FollowPhase.HoldingAwaitOperator,
        )

        fun fixType(f: GpsFix): Int = when (f) {
            GpsFix.NoGps -> 0
            GpsFix.NoFix -> 1
            GpsFix.Fix2D -> 2
            GpsFix.Fix3D -> 3
            GpsFix.DGps -> 4
            GpsFix.RtkFloat -> 5
            GpsFix.RtkFixed -> 6
        }
    }
}
