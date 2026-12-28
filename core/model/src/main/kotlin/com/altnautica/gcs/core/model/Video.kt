package com.altnautica.gcs.core.model

sealed interface VideoSource {
    /**
     * A stream of the agent [node], picked by [streamId] when it serves several. [member] is set
     * when [node] is a ground station and the stream shows that drone of its fleet.
     */
    data class AgentWhep(val node: DeviceId, val baseUrl: String, val streamId: String?, val member: DeviceId? = null) : VideoSource
    data class PhoneRadio(val node: DeviceId) : VideoSource
}

sealed interface VideoState {
    data object Idle : VideoState
    data object Connecting : VideoState
    data class Live(val latencyMs: Int?) : VideoState
    data class Frozen(val sinceMs: Long) : VideoState
    data class Failed(val reason: String) : VideoState
    data object NoSource : VideoState
}

/** Concurrent legs stream at once; switchable legs share one encoder. */
enum class StreamSwitchKind { Concurrent, Switchable }

data class StreamDescriptor(
    val id: String,
    val role: String,
    val codec: String,
    val live: Boolean,
    val switchKind: StreamSwitchKind,
)
