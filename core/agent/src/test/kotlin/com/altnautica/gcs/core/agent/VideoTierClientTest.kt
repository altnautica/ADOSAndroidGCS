package com.altnautica.gcs.core.agent

import com.altnautica.gcs.core.agent.http.AgentEndpoint
import com.altnautica.gcs.core.agent.http.AgentError
import com.altnautica.gcs.core.agent.http.AgentHttp
import com.altnautica.gcs.core.agent.http.AgentResult
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.VideoTier
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** The `/api/video/tier` calls on the wire. */
class VideoTierClientTest {

    private val server = MockWebServer()

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.close()

    private fun client() = AgentClient(AgentEndpoint(DeviceId("drone-1"), server.url("/"), "node-key"), AgentHttp(okhttp3.OkHttpClient()), VersionCache())

    private fun respond(code: Int, body: String) = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    private val holder = "android:0123456789abcdef"

    @Test
    fun `every tier has the agent's word for it and a word this build does not know is no tier`() {
        assertEquals(listOf("main", "grid", "low", "thumb"), listOf(VideoTier.Main, VideoTier.Grid, VideoTier.Low, VideoTier.Thumb).map { it.wire })
        VideoTier.entries.forEach { assertEquals(it, VideoTier.of(it.wire)) }
        assertNull(VideoTier.of("ultra"))
        assertNull(VideoTier.of(null))
    }

    @Test
    fun `a lease posts the tier, holder and lifetime and reads the applied state`() = runBlocking {
        respond(
            200,
            """{"tier":"main","base_tier":"grid","dual":false,"width":1280,"height":720,"fps":30,"bitrate_kbps":4000,"ceiling_kbps":null,
              "ceiling_deferred":false,"encoder_respawns":1,"leases":[{"holder":"$holder","tier":"main","expires_in_s":29.9}]}""",
        )
        val applied = client().holdVideoTier(VideoTier.Main, holder, 30).getOrNull()!!
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/video/tier", request.url.encodedPath)
        assertEquals("""{"tier":"main","holder":"$holder","ttl_s":30}""", request.body?.utf8())
        assertEquals("main", applied.tier)
        assertEquals("grid", applied.baseTier)
        assertEquals(30, applied.fps)
        assertEquals(holder, applied.leases.single().holder)
    }

    @Test
    fun `release deletes with the holder in the query`() = runBlocking {
        respond(200, """{"tier":"grid","leases":[]}""")
        client().releaseVideoTier(holder)
        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/api/video/tier", request.url.encodedPath)
        assertEquals(holder, request.url.queryParameter("holder"))
    }

    @Test
    fun `a rate-limited answer surfaces as a 429`() = runBlocking {
        respond(429, """{"detail":"too many requests"}""")
        val err = (client().holdVideoTier(VideoTier.Main, holder, 30) as AgentResult.Err).error
        assertEquals(429, (err as AgentError.Server).code)
    }
}
