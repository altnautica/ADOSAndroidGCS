package com.altnautica.gcs.core.video

import com.altnautica.gcs.core.model.BlockReason
import com.altnautica.gcs.core.model.DeviceId
import com.altnautica.gcs.core.model.FcVariant
import com.altnautica.gcs.core.model.FleetBearer
import com.altnautica.gcs.core.model.FleetMembership
import com.altnautica.gcs.core.model.Liveness
import com.altnautica.gcs.core.model.NodeProfile
import com.altnautica.gcs.core.model.NodeSummary
import com.altnautica.gcs.core.model.Reach
import com.altnautica.gcs.core.model.VideoSource
import com.altnautica.gcs.core.model.VideoTier
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoSourceSelectorTest {

    private val drone = DeviceId("drone-1")
    private val ground = DeviceId("gs-1")
    private val urls = mapOf(drone to "http://192.168.1.50:8080/", ground to "http://192.168.1.60:8080/")
    private val selector = VideoSourceSelector(emptySet())

    private fun node(vararg reaches: Reach, id: DeviceId = drone, liveness: Liveness = Liveness.Live) =
        NodeSummary(id, "n", NodeProfile.Drone, reaches.toList(), liveness, null, FcVariant.Unknown, null, null)

    @Test
    fun `radio then lan whep then ground whep`() {
        val n = node(Reach.ViaGround(ground), Reach.Lan, Reach.PhoneRadio)

        assertEquals(
            listOf(
                VideoSource.PhoneRadio(drone),
                VideoSource.AgentWhep(drone, urls.getValue(drone), "cam1"),
                VideoSource.AgentWhep(ground, urls.getValue(ground), "cam1"),
            ),
            selector.candidates(n, "cam1") { urls[it] },
        )
    }

    @Test
    fun `carried drone funnels through the ground station whep`() {
        val n = node(Reach.ViaGround(ground))

        assertEquals(
            listOf<VideoSource>(VideoSource.AgentWhep(ground, urls.getValue(ground), null)),
            selector.candidates(n, null) { urls[it] },
        )
    }

    @Test
    fun `lan reach without a known address is skipped`() {
        assertEquals(emptyList<VideoSource>(), selector.candidates(node(Reach.Lan), null) { null })
    }

    @Test
    fun `direct fc has no video path`() {
        assertEquals(emptyList<VideoSource>(), selector.candidates(node(Reach.DirectFc), null) { urls[it] })
    }

    @Test
    fun `a factory that claims a node supplies its sources first`() {
        val claimed = VideoSource.AgentWhep(drone, "test://claimed/", "main")
        val claiming = object : VideoSourceFactory {
            override fun supports(src: VideoSource) = src == claimed
            override fun candidates(node: NodeSummary, stream: String?) =
                if (node.id == drone) listOf(claimed) else emptyList()
            override fun create(src: VideoSource): VideoSessionHandle = error("not played here")
        }
        val withClaim = VideoSourceSelector(setOf(claiming))
        assertEquals(listOf(claimed), withClaim.candidates(node(Reach.Lan, Reach.PhoneRadio), "main") { urls[it] })
        val other = node(Reach.Lan, id = ground)
        assertEquals(selector.candidates(other, "main") { urls[it] }, withClaim.candidates(other, "main") { urls[it] })
    }

    @Test
    fun `unpaired node names the pairing gap`() {
        assertEquals(
            R.string.video_no_source_needs_pairing,
            selector.noSourceReason(node(Reach.Blocked(BlockReason.NotPaired))),
        )
    }

    @Test
    fun `offline node names the network gap`() {
        assertEquals(
            R.string.video_no_source_no_network,
            selector.noSourceReason(node(Reach.Lan, liveness = Liveness.Offline)),
        )
    }

    @Test
    fun `reachable node that failed names the link`() {
        assertEquals(R.string.video_no_source_all_failed, selector.noSourceReason(node(Reach.Lan)))
    }

    private fun fleet(grid: String?, main: String?, groundId: DeviceId = ground) =
        FleetMembership(groundId, 1, FleetBearer.Wifi, -58, VideoTier.Grid, grid, main, systemIdConflict = false, armed = false)

    private fun member(path: String) = VideoSource.AgentWhep(ground, urls.getValue(ground), path, drone)

    @Test
    fun `a fleet drone plays its own two streams at the station, full quality first`() {
        val n = node(Reach.ViaGround(ground)).copy(fleet = fleet("d01-grid", "d01-main"))
        assertEquals(listOf<VideoSource>(member("d01-main"), member("d01-grid")), selector.candidates(n, null) { urls[it] })
        assertEquals("a list shows the small one", member("d01-grid"), selector.listSource(n) { urls[it] })
    }

    @Test
    fun `a fleet drone on the radio has one stream, and one that sends no video has none`() {
        val radio = node(Reach.ViaGround(ground)).copy(fleet = fleet("d01-rtl", "d01-rtl"))
        assertEquals(listOf<VideoSource>(member("d01-rtl")), selector.candidates(radio, null) { urls[it] })
        assertEquals(member("d01-rtl"), selector.listSource(radio) { urls[it] })

        // The station's own default stream may show another drone, so it is never a stand-in.
        val silent = node(Reach.ViaGround(ground)).copy(fleet = fleet(null, null))
        assertEquals(emptyList<VideoSource>(), selector.candidates(silent, null) { urls[it] })
        assertEquals(null, selector.listSource(silent) { urls[it] })
        val elsewhere = node(Reach.ViaGround(ground)).copy(fleet = fleet("d01-grid", "d01-main", groundId = DeviceId("gs-2")))
        assertEquals("a drone in another station's fleet", emptyList<VideoSource>(), selector.candidates(elsewhere, null) { urls[it] })
        assertEquals("a drone in no fleet", null, selector.listSource(node(Reach.Lan)) { urls[it] })
    }
}
