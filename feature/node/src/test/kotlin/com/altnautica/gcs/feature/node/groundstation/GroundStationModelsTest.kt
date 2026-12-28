package com.altnautica.gcs.feature.node.groundstation

import com.altnautica.gcs.core.agent.model.FleetMembersWire
import com.altnautica.gcs.core.agent.model.ReservedSlotWire
import com.altnautica.gcs.core.model.FleetBearer
import com.altnautica.gcs.feature.node.logs.NodeLogsViewModel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroundStationModelsTest {

    private fun obj(s: String) = Json.parseToJsonElement(s) as JsonObject

    @Test
    fun carriedDronesFromSlotsPeersAndStatus() {
        val c = CarriedDrones.parse(
            pair = obj("""{"slots":[{"slot":2,"device_id":"b","paired_at_ms":5,"system_id_conflict":true,"relay_credential":"held"},{"slot":1,"device_id":"a"}]}"""),
            relayed = obj("""{"peers":[{"device_id":"a","name":"Alpha","status_fresh":true,"status_age_s":1.5}]}"""),
            status = obj("""{"paired_drone":{"device_id":"a"}}"""),
        )
        assertEquals(listOf("a", "b"), c.slots.map { it.deviceId })
        assertTrue(c.slots[1].systemIdConflict)
        assertEquals("Alpha", c.peers!!.single().name)
        assertEquals("a", c.primaryDroneId)
    }

    @Test
    fun carriedDronesTellWhatTheFleetTableSaysOfThem() {
        val table = Json { ignoreUnknownKeys = true }.decodeFromString(
            FleetMembersWire.serializer(),
            """{"v":1,"selected":"a","members":[{"device_id":"a","slot":1,"bearer":"wifi","via_router":true,"link_note":"No second link."},
              {"device_id":"b","slot":2,"bearer":"wifi","link_note":null}],
              "reserved":[{"device_id":"c","name":"Charlie","reason":"It did not answer.","removed_at_ms":5,"slot":3}]}""",
        )
        val c = CarriedDrones.parse(null, null, null, table)
        assertEquals("a", c.selectedId)
        assertEquals(mapOf("a" to "No second link."), c.linkNotes)
        assertEquals(mapOf("a" to FleetBearer.Router, "b" to FleetBearer.Wifi), c.links)
        assertEquals(listOf(ReservedSlotWire("c", 3, "Charlie", "It did not answer.")), c.reserved)

        val slots = obj("""{"slots":[{"slot":1,"device_id":"a","system_id_conflict":true},{"slot":4,"device_id":"d","system_id_conflict":true}]}""")
        assertEquals("the fleet table decides for the drones it lists", listOf(false, true), CarriedDrones.parse(slots, null, null, table).slots.map { it.systemIdConflict })
    }

    @Test
    fun relayedStatusAbsentIsNull() {
        assertNull(CarriedDrones.parse(obj("""{"slots":[]}"""), null, null).peers)
    }

    @Test
    fun adaptersAcceptNullFecAndAbsentReceivePlane() {
        val multi = RadioAdapters.parse(
            obj("""{"present":true,"adapters":[{"iface":"wlan1","role":"rxtx","tx_active":true,"rssi_dbm":[-48,-51],"packets":100,"lost":3,"fec_rec":null},
                {"iface":"wlan2","role":"rx","rssi_dbm":[-50],"packets":90,"lost":4,"fec_rec":null}],
                "diversity":{"rx_adapters":2,"combined_loss_pct":0.1,"best_single_loss_pct":1.2}}"""),
        )
        assertEquals(listOf("wlan1", "wlan2"), multi.adapters.map { it.iface })
        assertNull(multi.adapters[0].fecRec)
        assertEquals(listOf(-48.0, -51.0), multi.adapters[0].rssiDbm)
        assertEquals(2, multi.diversity!!.rxAdapters)

        val absent = RadioAdapters.parse(obj("""{"present":false,"adapters":[],"diversity":null}"""))
        assertEquals(false, absent.present)
        assertTrue(absent.adapters.isEmpty())
        assertNull(absent.diversity)

        assertEquals(540L, RadioAdapters.parse(obj("""{"present":true,"adapters":[{"iface":"wlan1","fec_rec":540}]}""")).adapters[0].fecRec)
    }

    @Test
    fun radioPrefersLiveWfbChannelAndPower() {
        val r = RadioLink.parse(
            obj("""{"link":{"channel":36,"rssi_dbm":-52,"fec_recovered":3,"link_diag":"healthy"},"role":{"current":"direct"}}"""),
            obj("""{"channel":149,"tx_power_dbm":18}"""),
        )
        assertEquals(149, r.channel)
        assertEquals(18.0, r.txPowerDbm)
        assertEquals(-52.0, r.rssiDbm)
        assertEquals("healthy", r.diagnosis)
        assertEquals("direct", r.role)
    }

    @Test
    fun radioReadsAStationRePairingAMisKeyedDrone() {
        fun repairing(rearm: String) = RadioLink.parse(obj("""{"link":{"link_diag":"mis_keyed","pair_rearm":$rearm}}"""), null).repairing
        assertTrue(repairing("""{"cause":"mis_keyed","active":true,"at":700,"episodes":1}"""))
        assertEquals(false, repairing("""{"cause":"mis_keyed","active":false,"at":700,"episodes":1}"""))
        assertEquals(false, repairing("""{"cause":"unproven","active":true}"""))
        assertEquals(false, repairing("null"))
        assertEquals(false, RadioLink.parse(obj("""{"link":{}}"""), null).repairing)
    }

    @Test
    fun radioReadsItsPathFromTheWfbReadOnly() {
        val userspace = RadioLink.parse(obj("""{"link":{}}"""), obj("""{"backend":"userspace","radiod_version":"0.3.1"}"""))
        assertEquals("userspace", userspace.backend)
        assertEquals("0.3.1", userspace.radiodVersion)
        val unreported = RadioLink.parse(obj("""{"link":{"backend":"kernel"}}"""), null)
        assertNull(unreported.backend)
        assertNull(unreported.radiodVersion)
    }

    @Test
    fun theUplinkReadsStandbyWithItsHolderNullWhileUnreportedAndAbsentOnOlderAgents() {
        val standby = RadioLink.parse(
            obj(
                """{"link":{},"uplink":{"state":"standby","holder_device_id":"a1b2c3d4e5f6","holder_name":"Ops phone",
                "since_ms":1800000000000,"watcher":{"last_beacon_ms":1800000005000}}}""",
            ),
            null,
        )
        assertTrue(standby.uplinkReported)
        assertEquals(
            StationUplink("standby", "a1b2c3d4e5f6", "Ops phone", 1_800_000_000_000, 1_800_000_005_000),
            standby.uplink,
        )
        assertTrue(standby.uplink!!.standby)

        val transmitting = RadioLink.parse(
            obj("""{"uplink":{"state":"transmitting","holder_device_id":null,"holder_name":null,"since_ms":5,"watcher":{"last_beacon_ms":null}}}"""),
            null,
        ).uplink!!
        assertEquals(false, transmitting.standby)
        assertNull(transmitting.holderName)
        assertNull(transmitting.lastBeaconMs)

        val unreported = RadioLink.parse(obj("""{"uplink":null}"""), null)
        assertTrue(unreported.uplinkReported)
        assertNull(unreported.uplink)

        assertEquals(false, RadioLink.parse(obj("""{"link":{}}"""), null).uplinkReported)
    }

    @Test
    fun networkCountsClientMacsAndScanDedupes() {
        val n = StationNetwork.parse(obj("""{"ap":{"enabled":true,"ssid":"ADOS-GS-1","connected_clients":["aa","bb"]},"priority":["eth0","wlan0_client"],"share_uplink":false}"""))
        assertEquals(2, n.ap!!.clients)
        assertEquals(listOf("eth0", "wlan0_client"), n.priority)
        val scan = ScannedNetwork.parse(obj("""{"networks":[{"ssid":"x","signal":-70},{"ssid":"x","signal":-40},{"ssid":"y","signal":-50,"security":"WPA2"},{"ssid":""}]}"""))
        assertEquals(listOf("x", "y"), scan.map { it.ssid })
        assertTrue(scan.first().open)
    }

    @Test
    fun networkReadsEveryAccessPointRadio() {
        val ap = StationNetwork.parse(
            obj(
                """{"ap":{"enabled":true,"running":true,"ssid":"ADOS-GS-1","connected_clients":["aa"],"radios":[
                  {"id":"a","match":"","iface":"wlan1","bssid":"02:00:00:00:00:01","channel":36,"width_mhz":80,"standard":"ac","max_stations":13,
                   "up":true,"error":null,"clients":["aa"]},
                  {"id":"b","match":"1-1.2","iface":null,"bssid":null,"channel":149,"width_mhz":80,"standard":"ac","max_stations":13,
                   "up":false,"error":"No adapter is plugged in","clients":null}]}}""",
            ),
        ).ap!!
        val (a, b) = ap.radios
        assertEquals(36, a.channel)
        assertEquals(1, a.clients)
        assertTrue(a.up)
        assertEquals("1-1.2", b.match)
        assertEquals("No adapter is plugged in", b.error)
        assertNull("not asked is not zero", b.clients)
    }

    @Test
    fun meshReadsAgentRoleShape() {
        val m = MeshState.parse(
            obj("""{"role":"receiver","configured":"receiver","supported":["direct","relay","receiver"]}"""),
            obj("""{"up":true,"carrier":"raw","neighbors":[{"mac":"m1","tq":200}],"gateways":[{"mac":"g1","selected":true}]}"""),
        )
        assertEquals("receiver", m.role)
        assertEquals("raw", m.carrier)
        assertEquals(1, m.neighbors.size)
        assertTrue(m.gateways.single().selected)
        assertEquals(PairWindow(true, 9L, "123456", listOf("d1"), listOf("d1")), PairWindow.parse(obj("""{"open":true,"closes_at_ms":9,"code":"123456","pending":[{"device_id":"d1"}],"approvals":{"d1":5}}""")))
    }

    @Test
    fun aConfigErrorIsCarriedInPlaceOfConfigValues() {
        val n = StationNetwork.parse(obj("""{"ap":{"running":true,"ssid":null,"radios":[]},"configError":"config unparseable"}"""))
        assertEquals("config unparseable", n.configError)
        assertNull(n.ap!!.ssid)
        val m = MeshState.parse(obj("""{"role":"direct","configError":"config unparseable","supported":["direct"]}"""), null)
        assertEquals("config unparseable", m.configError)
        assertNull(m.configuredRole)
        assertNull(StationNetwork.parse(obj("""{}""")).configError)
    }

    @Test
    fun logEntriesParseWithDefaults() {
        val entries = NodeLogsViewModel.parse(obj("""{"entries":[{"seq":7,"timestamp":"2026-01-01T10:00:00Z","level":"warn","logger":"ados_video","message":"hi"},{"message":"x"}],"total":2}"""))
        assertEquals("WARN", entries[0].level)
        assertEquals("INFO", entries[1].level)
        assertEquals(7L, entries[0].seq)
    }
}
