package com.altnautica.gcs.feature.cockpit.video

import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.NodeSummary
import com.altnautica.gcs.core.model.VideoSource
import com.altnautica.gcs.core.video.FocusState

/** The agent the flight view holds on the full-quality tier. */
internal data class TierTarget(val node: DeviceId, val baseUrl: String)

/**
 * The drone to hold on the `main` tier while the flight view is [shown]: the flown [node]'s own
 * WHEP endpoint among the video [candidates], whichever source is on screen or failing right
 * now. A drone reached only through a ground station or the phone's own radio holds nothing here.
 */
internal fun tierTarget(node: NodeSummary?, candidates: List<VideoSource>, shown: Boolean): TierTarget? {
    if (!shown || node == null) return null
    val whep = candidates.firstOrNull { it is VideoSource.AgentWhep && it.node == node.id } as? VideoSource.AgentWhep
    return whep?.let { TierTarget(it.node, it.baseUrl) }
}

/** A drone of [ground]'s fleet that the flight view keeps in focus. */
internal data class FocusTarget(val ground: DeviceId, val drone: DeviceId)

/** The fleet drone to focus while the flight view is [shown] and plays it through its station first. */
internal fun focusTarget(candidates: List<VideoSource>, shown: Boolean): FocusTarget? {
    val first = candidates.firstOrNull() as? VideoSource.AgentWhep
    return first?.member?.takeIf { shown }?.let { FocusTarget(first.node, it) }
}

/** The fleet drone a source shows, or null for any other source. */
internal val VideoSource.fleetMember: DeviceId? get() = (this as? VideoSource.AgentWhep)?.member

/**
 * The [candidates] that may play now. A fleet drone's full-quality stream, the first of its
 * two, costs its whole channel, so it plays only once the station granted the [focus].
 */
internal fun playableSources(candidates: List<VideoSource>, focus: FocusState): List<VideoSource> {
    if (focus == FocusState.Granted) return candidates
    val streams = candidates.filter { it.fleetMember != null }
    return if (streams.size > 1) candidates - streams.first() else candidates
}
