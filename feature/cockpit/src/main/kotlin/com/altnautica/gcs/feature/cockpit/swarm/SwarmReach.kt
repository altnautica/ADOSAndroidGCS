package com.altnautica.gcs.feature.cockpit.swarm

import com.altnautica.gcs.core.agent.AgentClientFactory
import com.altnautica.gcs.core.agent.http.AgentResult
import com.altnautica.gcs.core.link.node.NodeRepository
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.NodeProfile
import com.altnautica.gcs.core.model.Reach
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** A way to [node]'s agent: its own address, or the relay of the ground station [via]. */
data class SwarmLane(val node: DeviceId, val via: DeviceId? = null)

/** The ground stations this app knows, and which of them carry the flown drone. */
data class SwarmStations(val all: Set<DeviceId> = emptySet(), val carriers: Set<DeviceId> = emptySet())

/** The agents a swarm stop can be sent to. */
interface SwarmReach {
    fun stations(flown: DeviceId): Flow<SwarmStations>

    /** One request over [lane]; null when nothing here leads that way. */
    suspend fun request(lane: SwarmLane, method: String, path: String, body: JsonObject? = null): AgentResult<JsonElement>?
}

class AgentSwarmReach @Inject constructor(
    private val nodes: NodeRepository,
    private val clients: AgentClientFactory,
) : SwarmReach {
    override fun stations(flown: DeviceId): Flow<SwarmStations> = nodes.nodes.filterNotNull().map { list ->
        val carriers = list.firstOrNull { it.id == flown }?.reaches.orEmpty().mapNotNull { (it as? Reach.ViaGround)?.groundId }.toSet()
        SwarmStations(carriers + list.filter { it.profile == NodeProfile.GroundStation }.map { it.id }, carriers)
    }.distinctUntilChanged()

    override suspend fun request(lane: SwarmLane, method: String, path: String, body: JsonObject?): AgentResult<JsonElement>? {
        val client = if (lane.via == null) clients.forNode(lane.node) else clients.forCarried(lane.via, lane.node)
        return client?.requestJson(method, path, body)
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SwarmReachModule {
    @Binds
    abstract fun bindSwarmReach(impl: AgentSwarmReach): SwarmReach
}
