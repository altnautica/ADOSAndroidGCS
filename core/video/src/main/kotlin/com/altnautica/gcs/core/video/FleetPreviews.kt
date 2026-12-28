package com.altnautica.gcs.core.video

import com.altnautica.gcs.core.agent.AgentEndpoints
import com.altnautica.gcs.core.model.NodeSummary
import com.altnautica.gcs.core.model.VideoSource
import javax.inject.Inject
import javax.inject.Singleton

/** The small live picture a list shows of a fleet drone, played from its ground station. */
@Singleton
class FleetPreviews @Inject constructor(
    private val selector: VideoSourceSelector,
    private val sessions: VideoSessionManager,
    private val endpoints: AgentEndpoints,
) {
    /** Null for a node in no fleet, one that sends no video now, or while its station's address is unknown. */
    suspend fun source(node: NodeSummary): VideoSource? {
        val ground = node.fleet?.groundId ?: return null
        val url = endpoints.endpointFor(ground)?.baseUrl?.toString()
        return selector.listSource(node) { id -> url.takeIf { id == ground } }?.takeIf(sessions::canPlay)
    }
}
