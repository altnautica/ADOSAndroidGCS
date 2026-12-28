package com.altnautica.gcs.core.agent.groundstation

import com.altnautica.gcs.core.agent.AgentClient
import com.altnautica.gcs.core.agent.VersionCache
import com.altnautica.gcs.core.agent.http.AgentEndpoint
import com.altnautica.gcs.core.agent.http.AgentError
import com.altnautica.gcs.core.agent.http.AgentHttp
import com.altnautica.gcs.core.agent.model.api.RouterApView
import com.altnautica.gcs.core.agent.model.api.RouterView
import com.altnautica.gcs.core.model.DeviceId
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The fleet calls on the wire of a ground station. */
class FleetApiTest {

    private val server = MockWebServer()
    private val drone = DeviceId("drone-0001")

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.close()

    private fun fleet() =
        AgentClient(AgentEndpoint(DeviceId("ground-0001"), server.url("/"), "station-key"), AgentHttp(okhttp3.OkHttpClient()), VersionCache())
            .groundStation.fleet

    private fun respond(body: String) = server.enqueue(MockResponse.Builder().code(200).body(body).build())

    @Test
    fun `members read every field, and one the station could not read stays unknown`() = runBlocking {
        respond(
            """{"v":1,"summary":{"drones":2,"wifi":1,"rtl":0,"offline":1,"focus_used":1,"focus_max":4},
              "hotspots":[{"id":"a","channel":36,"up":true,"stations":1,"max_stations":13,"busy_pct":31.5}],
              "members":[
                {"device_id":"drone-0001","slot":1,"name":"Alpha","bearer":"wifi","ap_id":"a","group":null,"signal_dbm":-58,"rx_mbps":120.0,
                 "retry_pct":1.0,"tier":"grid","tier_pinned":false,"focus":true,"armed":false,"system_id_conflict":false,
                 "detections_hz":10.0,"last_seen_ms":1790000000000,"video":{"grid_path":"d01-grid","main_path":"d01-main","grid_kbps":812.0,
                 "main_kbps":null,"last_frame_age_ms":40}},
                {"device_id":"drone-0002","slot":2,"name":"Bravo","bearer":"none","signal_dbm":null,"tier":null,"armed":null,
                 "system_id_conflict":false,"video":{"grid_path":null,"main_path":null}}]}""",
        )
        val view = fleet().members().getOrNull()!!
        assertEquals("/api/v1/ground-station/fleet/members", server.takeRequest().url.encodedPath)
        val (alpha, bravo) = view.members
        assertEquals("d01-main", alpha.video.mainPath)
        assertEquals(-58, alpha.signalDbm)
        assertTrue(alpha.focus)
        assertNull(alpha.video.mainKbps)
        assertNull(bravo.signalDbm)
        assertNull(bravo.armed)
        assertNull(bravo.video.gridPath)
        assertEquals(4, view.summary.focusMax)
        assertNull("a station that names no router has none", view.router)
        assertFalse(alpha.viaRouter)
    }

    @Test
    fun `members read the router and which drones are on it`() = runBlocking {
        respond(
            """{"v":1,"router":{"addr":"192.168.50.10","aps":[{"bssid":"02:00:00:00:01:01","down":1,"drones":5,"id":"router-020000000101"}],
              "problem":null,"ssid":"Field"},
              "members":[{"device_id":"drone-0001","slot":1,"bearer":"wifi","ap_id":null,"via_router":true},
                {"device_id":"drone-0002","slot":2,"bearer":"wifi","ap_id":"a","via_router":false}]}""",
        )
        respond("""{"v":1,"router":{"addr":null,"aps":[],"problem":"No wired port has an address from the router.","ssid":"Field"}}""")
        respond("""{"v":1,"router":null}""")
        val view = fleet().members().getOrNull()!!
        assertEquals(RouterView("192.168.50.10", listOf(RouterApView("02:00:00:00:01:01", 1, 5, "router-020000000101")), null, "Field"), view.router)
        assertEquals(listOf(true, false), view.members.map { it.viaRouter })

        val unplugged = fleet().members().getOrNull()!!.router!!
        assertNull(unplugged.addr)
        assertEquals("No wired port has an address from the router.", unplugged.problem)
        assertNull("switched off", fleet().members().getOrNull()!!.router)
    }

    @Test
    fun `focus is asked with a holder and a lifetime, and released by name`() = runBlocking {
        respond("""{"device_id":"drone-0001","granted":false,"tier":"grid","reason":"Another drone took this focus.","released":[]}""")
        respond("""{"released":true}""")
        val answer = fleet().focus(drone, "android:1", 30).getOrNull()!!
        assertFalse(answer.granted)
        assertEquals("Another drone took this focus.", answer.reason)
        assertTrue(fleet().releaseFocus(drone, "android:1").getOrNull()!!.released)

        val ask = server.takeRequest()
        assertEquals("POST", ask.method)
        assertEquals("/api/v1/ground-station/fleet/focus", ask.url.encodedPath)
        assertEquals("""{"device_id":"drone-0001","holder":"android:1","ttl_s":30}""", ask.body?.utf8())
        val release = server.takeRequest()
        assertEquals("DELETE", release.method)
        assertEquals("drone-0001", release.url.queryParameter("device_id"))
        assertEquals("android:1", release.url.queryParameter("holder"))
    }

    @Test
    fun `a selection names the drone, and a controller in use is a refusal of its own`() = runBlocking {
        server.enqueue(
            MockResponse.Builder().code(409)
                .body("""{"detail":{"error":{"code":"E_STICKS_IN_USE","message":"The controller is flying an armed drone."}}}""").build(),
        )
        respond("""{"device_id":"drone-0001"}""")
        assertEquals(FleetApi.STICKS_IN_USE, (fleet().select(drone).errorOrNull() as AgentError.Server).errorCode)
        assertEquals("drone-0001", fleet().select(drone, confirm = true).getOrNull()!!.deviceId)

        val ask = server.takeRequest()
        assertEquals("/api/v1/ground-station/fleet/select", ask.url.encodedPath)
        assertEquals("""{"device_id":"drone-0001","confirm":false}""", ask.body?.utf8())
        assertEquals("""{"device_id":"drone-0001","confirm":true}""", server.takeRequest().body?.utf8())
    }

    @Test
    fun `a drone is removed by id, by force only when told, and a reserved slot by number`() = runBlocking {
        server.enqueue(
            MockResponse.Builder().code(409)
                .body("""{"detail":{"error":{"code":"E_DRONE_NOT_HEARD","message":"The drone is not heard."}}}""").build(),
        )
        respond("""{"confirmed":false,"reason":"The drone was not heard, so it could not be asked.","removed":true}""")
        respond("""{"released":true}""")
        val odd = DeviceId("drone 1/a")
        assertEquals(FleetApi.NOT_HEARD, (fleet().remove(odd).errorOrNull() as AgentError.Server).errorCode)
        val forced = fleet().remove(odd, force = true).getOrNull()!!
        assertTrue(forced.removed)
        assertFalse(forced.confirmed)
        assertTrue(fleet().releaseReserved(7).getOrNull()!!.released)

        val first = server.takeRequest()
        assertEquals("DELETE", first.method)
        assertEquals("/api/v1/ground-station/fleet/members/drone%201%2Fa", first.url.encodedPath)
        assertNull(first.url.query)
        assertEquals("force=true", server.takeRequest().url.query)
        val release = server.takeRequest()
        assertEquals("DELETE", release.method)
        assertEquals("/api/v1/ground-station/fleet/reserved/7", release.url.encodedPath)
    }

    @Test
    fun `a detection frame gives one drone's batch and nothing of the others`() {
        fun batchOf(frame: String) = FleetApi.batchOf(frame, drone)
        val batch = """{"v":4,"camera_id":"main","detections":[{"class_label":"person"}]}"""
        assertEquals(batch, batchOf("""{"batch":$batch,"device_id":"drone-0001"}"""))
        assertNull(batchOf("""{"batch":$batch,"device_id":"drone-0002"}"""))
        assertNull("an id that only starts the same", batchOf("""{"batch":$batch,"device_id":"drone-00011"}"""))
        assertNull("named inside another drone's batch", batchOf("""{"batch":{"model_id":"drone-0001"},"device_id":"drone-0002"}"""))
        assertNull(batchOf("""{"kind":"keepalive","ts_ms":1}"""))
        assertNull(batchOf("drone-0001"))
    }
}
