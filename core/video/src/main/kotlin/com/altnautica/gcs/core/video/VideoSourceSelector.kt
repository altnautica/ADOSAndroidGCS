package com.altnautica.gcs.core.video

import androidx.annotation.StringRes
import com.altnautica.gcs.core.model.BlockReason
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.Liveness
import com.altnautica.gcs.core.model.NodeSummary
import com.altnautica.gcs.core.model.Reach
import com.altnautica.gcs.core.model.VideoSource
import javax.inject.Inject

/**
 * The video fallback order for one node, and what to say when none of it works.
 *
 * Video prefers a different order from commands: the phone's own radio first
 * (lowest latency, no network), then the agent's WHEP endpoint (on the LAN, or
 * through the ground station that carries the drone). A registered factory may claim a
 * node outright through [VideoSourceFactory.candidates]. Otherwise pure: the
 * caller supplies agent base URLs, so a JVM test drives the whole decision.
 */
class VideoSourceSelector @Inject constructor(
    private val factories: Set<@JvmSuppressWildcards VideoSourceFactory>,
) {

    /**
     * Sources worth trying for [node], best first. [agentBaseUrl] answers the
     * `http://host:8080/` of an agent, or null when it is not known; for a
     * drone reached via a ground station the ground station's own `/whep` is
     * used, keyed by the ground station's id. A drone of the station's fleet
     * has two streams there, full quality first; [streamId] picks a camera of
     * any other drone.
     */
    fun candidates(
        node: NodeSummary,
        streamId: String?,
        agentBaseUrl: (DeviceId) -> String?,
    ): List<VideoSource> {
        factories.firstNotNullOfOrNull { f -> f.candidates(node, streamId).takeIf { it.isNotEmpty() } }?.let { return it }
        val reaches = node.reaches
        val out = ArrayList<VideoSource>(4)
        if (reaches.any { it is Reach.PhoneRadio }) out += VideoSource.PhoneRadio(node.id)
        if (reaches.any { it is Reach.Lan }) {
            agentBaseUrl(node.id)?.let { out += VideoSource.AgentWhep(node.id, it, streamId) }
        }
        reaches.filterIsInstance<Reach.ViaGround>().forEach { via ->
            val url = agentBaseUrl(via.groundId) ?: return@forEach
            // The station's own default stream may show another drone, so a fleet drone never plays it.
            out += if (node.fleet != null) fleetSources(node, via.groundId, url).orEmpty() else listOf(VideoSource.AgentWhep(via.groundId, url, streamId))
        }
        return out.distinct()
    }

    /**
     * The small stream a list shows of a fleet drone, which its ground station always has at
     * hand; null for a drone that is in no fleet, or sends no video now.
     */
    fun listSource(node: NodeSummary, agentBaseUrl: (DeviceId) -> String?): VideoSource? {
        val grid = node.fleet?.gridPath ?: return null
        return candidates(node, null, agentBaseUrl).firstOrNull { it is VideoSource.AgentWhep && it.member == node.id && it.streamId == grid }
    }

    /**
     * Why [node] has no video, specific enough to act on. A bare "no video"
     * sends operators looking for a fault that is not there: an unpaired node
     * needs pairing, an offline one needs a network, anything else had a
     * source that failed.
     */
    @StringRes
    fun noSourceReason(node: NodeSummary): Int {
        val blocked = node.reaches.filterIsInstance<Reach.Blocked>().map { it.reason }
        val usable = node.reaches.any { it !is Reach.Blocked }
        return when {
            !usable && BlockReason.NotPaired in blocked -> R.string.video_no_source_needs_pairing
            !usable || node.liveness == Liveness.Offline -> R.string.video_no_source_no_network
            else -> R.string.video_no_source_all_failed
        }
    }
}

/**
 * The streams the ground station [ground] at [baseUrl] serves of [node], full quality first,
 * then the small one it always has at hand; null when [node] is not in its fleet.
 */
fun fleetSources(node: NodeSummary, ground: DeviceId, baseUrl: String): List<VideoSource>? {
    val fleet = node.fleet?.takeIf { it.groundId == ground } ?: return null
    return listOfNotNull(fleet.mainPath, fleet.gridPath).map { VideoSource.AgentWhep(ground, baseUrl, it, node.id) }
}
