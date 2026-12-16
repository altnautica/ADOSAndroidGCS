package com.altnautica.gcs.core.agent.pairing

import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Hands a node opened from a share link to the connect screen. The link carries the
 * node's key, so it is held here in memory once instead of riding in saved navigation state.
 */
@Singleton
class SharedNodeInbox @Inject constructor() {
    private val pending = AtomicReference<SharedNode?>(null)

    fun offer(node: SharedNode) = pending.set(node)

    /** The waiting node, removed; null when none waits. */
    fun take(): SharedNode? = pending.getAndSet(null)
}
