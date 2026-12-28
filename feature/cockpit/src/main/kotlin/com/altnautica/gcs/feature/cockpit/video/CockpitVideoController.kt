package com.altnautica.gcs.feature.cockpit.video

import com.altnautica.gcs.core.agent.AgentEndpoints
import com.altnautica.gcs.core.agent.http.AgentResult
import com.altnautica.gcs.core.agent.video.StreamCatalog
import com.altnautica.gcs.core.agent.video.StreamSwitchOutcome
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.NodeSummary
import com.altnautica.gcs.core.model.Reach
import com.altnautica.gcs.core.model.StreamDescriptor
import com.altnautica.gcs.core.model.StreamSwitchKind
import com.altnautica.gcs.core.model.VideoSource
import com.altnautica.gcs.core.model.VideoState
import com.altnautica.gcs.core.video.RecordingState
import com.altnautica.gcs.core.video.FleetFocusHold
import com.altnautica.gcs.core.video.FocusState
import com.altnautica.gcs.core.video.ShownSource
import com.altnautica.gcs.core.video.VideoSessionManager
import com.altnautica.gcs.core.video.VideoSourceSelector
import com.altnautica.gcs.core.video.VideoTierHold
import com.altnautica.gcs.core.video.afterTakeOver
import com.altnautica.gcs.core.video.swapping
import com.altnautica.gcs.feature.cockpit.CockpitEvent
import com.altnautica.gcs.feature.cockpit.UI_STOP_MS
import com.altnautica.gcs.feature.cockpit.VideoUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** The app-wide video services the cockpit's [CockpitVideoController] plays through. */
class CockpitVideoServices @Inject constructor(
    internal val selector: VideoSourceSelector,
    internal val sessions: VideoSessionManager,
    internal val tierHold: VideoTierHold,
    internal val focusHold: FleetFocusHold,
    internal val endpoints: AgentEndpoints,
    internal val streamCatalog: StreamCatalog,
)

/**
 * Cockpit video: source selection with failover, stream tabs and switching,
 * picture-in-picture and recording for the flown vehicle's feed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class CockpitVideoController(
    private val scope: CoroutineScope,
    vehicleNode: StateFlow<NodeSummary?>,
    private val videoSelector: VideoSourceSelector,
    private val videoSessions: VideoSessionManager,
    private val tierHold: VideoTierHold,
    private val focusHold: FleetFocusHold,
    private val endpoints: AgentEndpoints,
    private val streamCatalog: StreamCatalog,
    private val events: MutableSharedFlow<CockpitEvent>,
) {
    private val baseUrls: StateFlow<Map<DeviceId, String>> = vehicleNode.map { n ->
        if (n == null) return@map emptyMap()
        val ids = listOf(n.id) + n.reaches.filterIsInstance<Reach.ViaGround>().map { it.groundId }
        ids.mapNotNull { id -> endpoints.endpointFor(id)?.let { id to it.baseUrl.toString() } }.toMap()
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    private val selectedStream = MutableStateFlow<String?>(null)
    private val switchingStream = MutableStateFlow<String?>(null)
    private val failedSources = MutableStateFlow<Set<VideoSource>>(emptySet())
    private val pipVisible = MutableStateFlow(false)
    private val flightViewShown = MutableStateFlow(false)

    /** The leg the PiP shows when it can: the one swapped out of the main view. */
    private val pipPreferred = MutableStateFlow<String?>(null)

    private val candidates: StateFlow<List<VideoSource>> = combine(vehicleNode, baseUrls, selectedStream) { n, urls, stream ->
        if (n == null) emptyList() else videoSelector.candidates(n, stream) { urls[it] }.filter(videoSessions::canPlay)
    }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * Whether the ground station of a fleet drone raised it to full quality for this view. The
     * focus lasts while the flight view shows the drone, and is given back after.
     */
    private val focus: StateFlow<FocusState> = combine(candidates, flightViewShown, ::focusTarget).distinctUntilChanged()
        .flatMapLatest { target -> if (target == null) flowOf(FocusState.Pending) else focusHold.hold(target.ground, target.drone) }
        .stateIn(scope, SharingStarted.Eagerly, FocusState.Pending)

    private val playable: StateFlow<List<VideoSource>> = combine(candidates, focus, ::playableSources)
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** First playable source that has not failed; on failure the next one is tried. */
    private val mainSource: StateFlow<VideoSource?> = combine(playable, failedSources) { list, failed ->
        list.firstOrNull { it !in failed } ?: list.firstOrNull()
    }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * The agent whose own cameras the main source plays. None for a fleet drone: its station
     * serves it, and the cameras that station lists are not the drone's.
     */
    private val cameraNode: Flow<DeviceId?> = mainSource
        .map { src -> (src as? VideoSource.AgentWhep)?.takeIf { it.member == null }?.node }.distinctUntilChanged()

    /** The vehicle reports no camera at all (pipeline error, empty roster). */
    private val noCamera: StateFlow<Boolean> = cameraNode.flatMapLatest { node ->
        if (node != null) streamCatalog.noCamera(node) else flowOf(false)
    }.stateIn(scope, SharingStarted.Eagerly, false)

    /**
     * False while the drone the main source plays from is being raised to full quality, or its
     * encoder is settling after that respawn: a dial made then is dropped.
     */
    private val tierReady: StateFlow<Boolean> = cameraNode
        .transformLatest { node ->
            emit(node == null)
            if (node != null) {
                tierHold.awaitReady(node)
                emit(true)
            }
        }.stateIn(scope, SharingStarted.Eagerly, false)

    /**
     * The source on screen with its state: none while the vehicle has no camera, so no stale
     * frame stays up, and none until its drone's tier is ready. The two travel together, so a
     * new source never carries the failure of the one it replaced. The live latency is left
     * out: that figure changes every second and nothing on the flight screen shows it, so
     * carrying it would recompose every reader of the state (video stage, layers, top band)
     * once a second for nothing.
     */
    private val shownState: StateFlow<Pair<VideoSource?, VideoState>> = videoSessions.swapping(
        combine(mainSource, noCamera, tierReady) { src, none, ready -> src.takeUnless { none || !ready } },
    ).flatMapLatest<ShownSource, Pair<VideoSource?, VideoState>> { shown ->
        val src = shown.source ?: return@flatMapLatest flowOf(null to VideoState.NoSource)
        val state = videoSessions.state(src)
        (if (shown.tookOver) state.afterTakeOver() else state).map { src to if (it is VideoState.Live) LIVE else it }
    }.stateIn(scope, SharingStarted.Eagerly, null to VideoState.NoSource)

    private val shownSource: StateFlow<VideoSource?> = shownState.map { it.first }
        .stateIn(scope, SharingStarted.Eagerly, null)

    val videoState: StateFlow<VideoState> = shownState.map { it.second }
        .stateIn(scope, SharingStarted.Eagerly, VideoState.NoSource)

    private val streams: StateFlow<List<StreamDescriptor>> = cameraNode.flatMapLatest { node ->
        if (node != null) streamCatalog.streams(node) else flowOf(emptyList())
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val selection = combine(selectedStream, pipPreferred) { s, p -> s to p }

    val video: StateFlow<VideoUi> = combine(shownSource, streams, selection, switchingStream, pipVisible) { main, list, (sel, pref), switching, pip ->
        val selected = sel ?: list.firstOrNull { it.live }?.id
        val pipStream = if (pip && main is VideoSource.AgentWhep) pickPip(list, selected, pref) else null
        VideoUi(
            main = main,
            pip = pipStream?.let { (main as VideoSource.AgentWhep).copy(streamId = it.id) },
            streams = list,
            selectedStreamId = selected,
            switchingStreamId = switching,
        )
    }.stateIn(scope, SharingStarted.Eagerly, VideoUi(null, null, emptyList(), null, null))

    init {
        scope.launch {
            shownState.collect { (src, state) ->
                if (src != null && state is VideoState.Failed && playable.value.any { it !in failedSources.value && it != src }) {
                    failedSources.update { it + src }
                    if (src.fleetMember != null) retryLater(src)
                }
            }
        }
        // While the flight view is shown for a drone it can reach over the LAN, hold that drone
        // on its full-quality tier; a radio drone otherwise stays on a low tier.
        // The hold follows the view, not the stream: a tier change can respawn the encoder and
        // drop the stream, and letting go then would bounce the drone between tiers.
        scope.launch {
            combine(vehicleNode, candidates, flightViewShown, ::tierTarget).distinctUntilChanged().collectLatest { target ->
                if (target == null) return@collectLatest
                val release = tierHold.acquire(target.node, target.baseUrl)
                try {
                    awaitCancellation()
                } finally {
                    release()
                }
            }
        }
        scope.launch {
            focus.collect { if (it is FocusState.Refused) events.tryEmit(CockpitEvent.FullQualityUnavailable(it.reason)) }
        }
        // Granted, but its picture does not come: the small stream stays up, and the pilot is told.
        scope.launch {
            combine(mainSource, shownSource) { wanted, now -> now?.fleetMember != null && wanted != now }
                .distinctUntilChanged()
                .collectLatest { waiting ->
                    if (!waiting) return@collectLatest
                    delay(FULL_QUALITY_WAIT_MS)
                    if (focus.value == FocusState.Granted) events.tryEmit(CockpitEvent.FullQualityUnavailable(null))
                }
        }
    }

    /** A fleet drone's stream stopped and its other one plays; this one is tried again after a while. */
    private fun retryLater(src: VideoSource) {
        scope.launch {
            delay(FULL_QUALITY_RETRY_MS)
            failedSources.update { it - src }
        }
    }

    /**
     * Dials the video again after it failed: every source is eligible again, and the
     * session of the source on screen restarts from scratch.
     */
    fun retry() {
        val src = mainSource.value
        failedSources.value = emptySet()
        val handle = src?.let(videoSessions::running) ?: return
        scope.launch {
            handle.stop()
            handle.start()
        }
    }

    private var switchJob: Job? = null

    fun selectStream(streamId: String) {
        val list = streams.value
        val target = list.firstOrNull { it.id == streamId } ?: return
        val node = (mainSource.value as? VideoSource.AgentWhep)?.node ?: return
        switchJob?.cancel()
        switchJob = null
        switchingStream.value = null
        val previous = video.value.selectedStreamId
        if (target.id == previous) return
        if (target.switchKind == StreamSwitchKind.Concurrent) {
            selectedStream.value = target.id
            return
        }
        switchingStream.value = target.id
        switchJob = scope.launch {
            val result = withTimeoutOrNull(SWITCH_TIMEOUT_MS) { streamCatalog.switch(node, target.id) }
            ensureActive()
            switchingStream.value = null
            when (result) {
                is AgentResult.Ok -> selectedStream.value = when (val o = result.value) {
                    is StreamSwitchOutcome.UseCameraQuery -> o.cameraId
                    StreamSwitchOutcome.Switched -> target.id
                }
                else -> {
                    selectedStream.value = previous
                    events.tryEmit(CockpitEvent.StreamSwitchFailed)
                }
            }
        }
    }

    fun cycleStream(delta: Int) {
        val list = streams.value.filter { it.live }
        if (list.size < 2) return
        val current = list.indexOfFirst { it.id == video.value.selectedStreamId }.coerceAtLeast(0)
        selectStream(list[(current + delta).mod(list.size)].id)
    }

    /** Swaps the main video and the PiP: the PiP leg becomes main and the old main goes into the PiP. */
    fun swapPip() {
        val v = video.value
        val pipId = (v.pip as? VideoSource.AgentWhep)?.streamId ?: return
        pipPreferred.value = v.selectedStreamId
        selectStream(pipId)
    }

    fun selectStreamIndex(index: Int) {
        streams.value.getOrNull(index)?.let { selectStream(it.id) }
    }

    fun togglePip() {
        pipVisible.update { !it }
    }

    /** The flight view is on screen and started ([shown]), or it left or the app went to the background. */
    fun setFlightViewShown(shown: Boolean) {
        flightViewShown.value = shown
    }

    val recording: StateFlow<RecordingState?> = mainSource.flatMapLatest { src ->
        if (src == null) flowOf(null)
        else videoSessions.state(src).map { videoSessions.running(src)?.recording }.distinctUntilChanged()
            .flatMapLatest { rec -> rec?.state ?: flowOf(null) }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    /** True when the current feed can record. */
    val canRecord: StateFlow<Boolean> = recording.map { it != null }.stateIn(scope, SharingStarted.WhileSubscribed(UI_STOP_MS), false)

    /** True while the current feed records; quick settings read this rather than the whole band. */
    val recordingActive: StateFlow<Boolean> = recording.map { it is RecordingState.Recording }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.WhileSubscribed(UI_STOP_MS), false)

    fun toggleRecording() {
        val src = mainSource.value ?: return
        val rec = videoSessions.running(src)?.recording ?: return
        scope.launch {
            val result = if (rec.state.value is RecordingState.Recording) rec.stop() else rec.start()
            if (result.isFailure) events.tryEmit(CockpitEvent.RecordingFailed)
        }
    }

    /** Cancels an in-flight stream switch. */
    fun cancel() {
        switchJob?.cancel()
    }

    private companion object {
        const val SWITCH_TIMEOUT_MS = 3_000L

        /** How long full quality may take to deliver a picture before the pilot is told. */
        const val FULL_QUALITY_WAIT_MS = 5_000L

        /** The wait before a fleet drone's full-quality stream that stopped is tried again. */
        const val FULL_QUALITY_RETRY_MS = 5_000L
    }
}

/**
 * The PiP leg: [preferred] (the leg last swapped out of the main view) when it is a live
 * concurrent leg other than [selected], else the first such leg.
 */
internal fun pickPip(list: List<StreamDescriptor>, selected: String?, preferred: String?): StreamDescriptor? {
    val eligible = list.filter { it.id != selected && it.live && it.switchKind == StreamSwitchKind.Concurrent }
    return eligible.firstOrNull { it.id == preferred } ?: eligible.firstOrNull()
}

/** A live video as the flight screen sees it: no latency figure. */
private val LIVE = VideoState.Live(null)
