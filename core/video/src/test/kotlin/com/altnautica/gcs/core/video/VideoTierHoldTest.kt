package com.altnautica.gcs.core.video

import com.altnautica.gcs.core.agent.http.AgentError
import com.altnautica.gcs.core.agent.http.AgentResult
import com.altnautica.gcs.core.agent.model.VideoTierState
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.VideoTier
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.SocketTimeoutException

@OptIn(ExperimentalCoroutinesApi::class)
class VideoTierHoldTest {

    private val drone = DeviceId("drone-1")
    private val url = "http://drone.local:8080/"
    private val holder = "android:0123456789abcdef"
    private val lease = "POST main $holder 30"

    /** An agent that records each call as a line; queued errors answer the next calls of that kind. */
    private class FakeAgent(
        var tier: String = "grid",
        val dual: Boolean = false,
    ) : VideoTierAgent {
        val calls = mutableListOf<String>()
        val readErrors = ArrayDeque<AgentError>()
        val setErrors = ArrayDeque<AgentError>()

        override suspend fun videoTier(): AgentResult<VideoTierState> {
            calls += "read"
            readErrors.removeFirstOrNull()?.let { return AgentResult.Err(it) }
            return AgentResult.Ok(VideoTierState(tier, dual = dual))
        }

        /** How long each POST takes to answer, in virtual ms. */
        var setLatencyMs = 0L

        /** Virtual time at which each POST started. */
        val setStartedAt = mutableListOf<Long>()

        override suspend fun holdVideoTier(tier: VideoTier, holder: String, ttlS: Int): AgentResult<VideoTierState> {
            calls += "POST ${tier.wire} $holder $ttlS"
            setStartedAt += currentCoroutineContext()[TestCoroutineScheduler]!!.currentTime
            if (setLatencyMs > 0) delay(setLatencyMs)
            setErrors.removeFirstOrNull()?.let { return AgentResult.Err(it) }
            return AgentResult.Ok(VideoTierState(tier.wire))
        }

        override suspend fun releaseVideoTier(holder: String): AgentResult<VideoTierState> {
            calls += "DELETE $holder"
            return AgentResult.Ok(VideoTierState("grid"))
        }
    }

    private fun TestScope.hold(agent: FakeAgent) = VideoTierHold(backgroundScope, holder) { agent }

    private val tooMany = AgentError.Server(429, "too many requests")
    private val starting = AgentError.Server(503, "video service starting")
    private val timedOut = AgentError.Network(SocketTimeoutException("timeout"))

    @Test
    fun `acquiring promotes the drone with a lease under the app's holder id`() = runTest {
        val agent = FakeAgent()
        hold(agent).acquire(drone, url)
        runCurrent()
        assertEquals(listOf("read", lease), agent.calls)
    }

    @Test
    fun `the lease is renewed every 10 s while held`() = runTest {
        val agent = FakeAgent()
        hold(agent).acquire(drone, url)
        runCurrent()
        advanceTimeBy(9_999)
        assertEquals("no renewal before a third of the lease", 1, agent.calls.count { it == lease })
        advanceTimeBy(2)
        assertEquals("renewed at a third of the lease", 2, agent.calls.count { it == lease })
        advanceTimeBy(10_000)
        assertEquals(3, agent.calls.count { it == lease })
    }

    @Test
    fun `renewals keep a fixed cadence from each request's start, however slow the answer`() = runTest {
        val agent = FakeAgent()
        hold(agent).acquire(drone, url)
        runCurrent()
        agent.setLatencyMs = 6_000
        advanceTimeBy(40_001)
        assertEquals("renewals start at 10, 20, 30 and 40 s", listOf(0L, 10_000L, 20_000L, 30_000L, 40_000L), agent.setStartedAt)
    }

    @Test
    fun `a failed or timed-out renewal is retried within 2 s, then with backoff`() = runTest {
        val agent = FakeAgent()
        hold(agent).acquire(drone, url)
        runCurrent()
        agent.setErrors += listOf(timedOut, starting)
        advanceTimeBy(18_001)
        assertEquals(
            "renewal at 10 s fails, retried at 12 s, fails, retried at 16 s and accepted",
            listOf(0L, 10_000L, 12_000L, 16_000L),
            agent.setStartedAt,
        )
        advanceTimeBy(2_000)
        assertEquals("the schedule carries on at 20 s", 20_000L, agent.setStartedAt.last())
    }

    @Test
    fun `the lease is released once the grace after the last holder ends, and renewals stop`() = runTest {
        val agent = FakeAgent()
        val release = hold(agent).acquire(drone, url)
        runCurrent()
        release()
        advanceTimeBy(VideoTierHold.RELEASE_GRACE_MS - 1)
        assertEquals("nothing released inside the grace", 0, agent.calls.count { it.startsWith("DELETE") })
        assertEquals("only the promotion and its renewals inside the grace", listOf("read"), agent.calls.filter { it != lease })
        advanceTimeBy(2)
        assertEquals("DELETE $holder", agent.calls.last())
        val settled = agent.calls.size
        advanceTimeBy(60_000)
        assertEquals("no renewal after the release", settled, agent.calls.size)
    }

    @Test
    fun `viewers of one agent share one lease`() = runTest {
        val agent = FakeAgent()
        val hold = hold(agent)
        val first = hold.acquire(drone, url)
        val second = hold.acquire(drone, url)
        runCurrent()
        assertEquals("two holds, one promotion", listOf("read", lease), agent.calls)
        first()
        first()
        advanceTimeBy(10_000)
        assertEquals("one viewer still holds it", 0, agent.calls.count { it.startsWith("DELETE") })
        second()
        advanceTimeBy(VideoTierHold.RELEASE_GRACE_MS + 1)
        assertEquals("one release", 1, agent.calls.count { it.startsWith("DELETE") })
        assertEquals(1, agent.calls.count { it == "read" })
    }

    @Test
    fun `re-acquiring inside the grace keeps the lease without a second promotion`() = runTest {
        val agent = FakeAgent()
        val hold = hold(agent)
        hold.acquire(drone, url)()
        runCurrent()
        advanceTimeBy(VideoTierHold.RELEASE_GRACE_MS - 1_000)
        hold.acquire(drone, url)
        advanceTimeBy(VideoTierHold.RELEASE_GRACE_MS * 2)
        assertEquals("one promotion", 1, agent.calls.count { it == "read" })
        assertEquals("then only renewals, never a release", listOf("read"), agent.calls.filter { it != lease })
    }

    @Test
    fun `a drone that always sends full quality needs no lease`() = runTest {
        val agent = FakeAgent(tier = "grid", dual = true)
        hold(agent).acquire(drone, url)()
        advanceTimeBy(60_000)
        assertEquals(listOf("read"), agent.calls)
    }

    @Test
    fun `a rate-limited promotion is retried after 1, 2 and 4 s`() = runTest {
        val agent = FakeAgent()
        agent.readErrors += tooMany
        agent.setErrors += listOf(tooMany, tooMany)
        hold(agent).acquire(drone, url)
        runCurrent()
        assertEquals(listOf("read"), agent.calls)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals("first retry after 1 s", listOf("read", "read", lease), agent.calls)
        advanceTimeBy(1_999)
        assertEquals("second retry not before 2 s", 3, agent.calls.size)
        advanceTimeBy(2)
        assertEquals(5, agent.calls.size)
        advanceTimeBy(4_000)
        runCurrent()
        assertEquals("third retry after 4 s takes the lease", listOf("read", "read", lease, "read", lease, "read", lease), agent.calls)
        advanceTimeBy(VideoTierHold.RENEW_MS)
        assertEquals("the won lease renews", lease, agent.calls.last())
    }

    @Test
    fun `failed promotions keep retrying every 15 s while held and stop once the hold is dropped`() = runTest {
        val agent = FakeAgent()
        repeat(100) { agent.readErrors += tooMany }
        hold(agent).acquire(drone, url)
        advanceTimeBy(60_000)
        assertEquals("tries at 0, 1, 3, 7, 15, 30 and 45 s", 7, agent.calls.size)

        val released = FakeAgent()
        repeat(100) { released.readErrors += tooMany }
        hold(released).acquire(drone, url)()
        advanceTimeBy(60_000)
        assertEquals("retried at 1, 3, 7 and 15 s inside the grace, then dropped when it ends", 5, released.calls.size)
    }

    @Test
    fun `a failing promotion resumes when the view returns inside the grace`() = runTest {
        val agent = FakeAgent()
        repeat(2) { agent.readErrors += starting }
        val hold = hold(agent)
        val first = hold.acquire(drone, url)
        runCurrent()
        advanceTimeBy(500)
        first()
        advanceTimeBy(1_000)
        assertEquals("the retry at 1 s ran while nobody held the drone", listOf("read", "read"), agent.calls)
        hold.acquire(drone, url)
        advanceTimeBy(2_000)
        assertEquals("the retry at 3 s takes the lease", listOf("read", "read", "read", lease), agent.calls)
        advanceTimeBy(VideoTierHold.RENEW_MS)
        assertEquals("the lease is taken once, then renewed", 2, agent.calls.count { it == lease })
        assertEquals(0, agent.calls.count { it.startsWith("DELETE") })
    }

    @Test
    fun `a promotion refused while the video service starts, or timed out, is retried`() = runTest {
        val agent = FakeAgent()
        agent.readErrors += starting
        agent.setErrors += timedOut
        hold(agent).acquire(drone, url)
        runCurrent()
        advanceTimeBy(3_001)
        assertEquals(
            "503 retried after 1 s, the timed-out POST after 2 s more",
            listOf("read", "read", lease, "read", lease),
            agent.calls,
        )
        advanceTimeBy(VideoTierHold.RENEW_MS)
        assertEquals("the won lease renews 10 s after it was taken", 3, agent.calls.count { it == lease })
    }

    @Test
    fun `a refusal of the caller or the route is not retried`() = runTest {
        val agent = FakeAgent()
        agent.readErrors += AgentError.Unauthorized
        hold(agent).acquire(drone, url)
        advanceTimeBy(60_000)
        assertEquals(listOf("read"), agent.calls)

        val noRoute = FakeAgent()
        noRoute.setErrors += AgentError.FeatureAbsent
        hold(noRoute).acquire(drone, url)
        advanceTimeBy(60_000)
        assertEquals(listOf("read", lease), noRoute.calls)
    }

    @Test
    fun `a drone that moves to another address keeps its lease there when the old address is released`() = runTest {
        val atA = FakeAgent()
        val atB = FakeAgent()
        var reachable = atA
        val hold = VideoTierHold(backgroundScope, holder) { reachable }
        val releaseA = hold.acquire(drone, url)
        runCurrent()
        assertEquals(listOf("read", lease), atA.calls)

        reachable = atB
        hold.acquire(drone, "http://192.168.1.50:8080/")
        runCurrent()
        assertEquals("the lease is renewed at the new address at once", listOf(lease), atB.calls)
        releaseA()
        advanceTimeBy(VideoTierHold.RELEASE_GRACE_MS + 1)
        assertEquals("the old address gets no release and no further renewal", listOf("read", lease), atA.calls)
        assertEquals("the new address only renews, never releases", listOf(lease), atB.calls.distinct())
        val renewed = atB.calls.size
        advanceTimeBy(VideoTierHold.RENEW_MS)
        assertEquals("renewals carry on at the new address", renewed + 1, atB.calls.size)
    }

    /** A hold whose clock is the test scheduler's, and the virtual time [VideoTierHold.awaitReady] returned at. */
    private fun TestScope.readyAt(agent: FakeAgent, acquire: Boolean = true): () -> Long {
        val hold = VideoTierHold(backgroundScope, holder, { testScheduler.currentTime }) { agent }
        if (acquire) hold.acquire(drone, url)
        var at = -1L
        backgroundScope.launch {
            hold.awaitReady(drone)
            at = testScheduler.currentTime
        }
        return { at }
    }

    @Test
    fun `ready waits for a promotion that respawned the encoder, then for it to settle`() = runTest {
        val agent = FakeAgent()
        agent.setLatencyMs = 400
        val at = readyAt(agent)
        advanceTimeBy(VideoTierHold.READY_MAX_WAIT_MS + 1)
        assertEquals("promoted at 0.4 s, then the settle", 400L + VideoTierHold.ENCODER_SETTLE_MS, at())
    }

    @Test
    fun `ready does not wait for a settle when the drone was already on full quality`() = runTest {
        val agent = FakeAgent(tier = "main")
        val at = readyAt(agent)
        runCurrent()
        assertEquals(0L, at())
    }

    @Test
    fun `ready gives up looking for a hold that never comes`() = runTest {
        val at = readyAt(FakeAgent(), acquire = false)
        advanceTimeBy(VideoTierHold.READY_MAX_WAIT_MS + 1)
        assertEquals(VideoTierHold.HOLD_LOOKUP_MS, at())
    }

    @Test
    fun `ready never waits past its ceiling for a promotion that keeps failing`() = runTest {
        val agent = FakeAgent()
        repeat(100) { agent.readErrors += tooMany }
        val at = readyAt(agent)
        advanceTimeBy(VideoTierHold.READY_MAX_WAIT_MS + 1)
        assertEquals(VideoTierHold.READY_MAX_WAIT_MS, at())
    }
}
