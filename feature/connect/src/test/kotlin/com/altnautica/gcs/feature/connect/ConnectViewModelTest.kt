package com.altnautica.gcs.feature.connect

import com.altnautica.gcs.core.agent.discovery.DiscoveredAgent
import com.altnautica.gcs.core.agent.discovery.LanDiscovery
import com.altnautica.gcs.core.agent.pairing.PairingFailure
import com.altnautica.gcs.core.agent.pairing.PairingInfo
import com.altnautica.gcs.core.agent.pairing.PairingOutcome
import com.altnautica.gcs.core.agent.pairing.PairingService
import com.altnautica.gcs.core.agent.pairing.SharedNode
import com.altnautica.gcs.core.agent.pairing.SharedNodeInbox
import com.altnautica.gcs.core.agent.wifi.GroundStationApStore
import com.altnautica.gcs.core.agent.wifi.WifiConnectionManager
import com.altnautica.gcs.core.data.vault.CredentialVault
import com.altnautica.gcs.core.data.vault.NodeCredential
import com.altnautica.gcs.core.link.direct.DirectEndpoint
import com.altnautica.gcs.core.link.direct.DirectLinkSettings
import com.altnautica.gcs.core.link.direct.DirectLinkSource
import com.altnautica.gcs.core.link.direct.UsbFlightControllers
import com.altnautica.gcs.core.demo.DemoIds
import com.altnautica.gcs.core.demo.DemoSettings
import com.altnautica.gcs.core.model.DeviceId
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val pairing = mockk<PairingService> { every { hasUnsavedClaim(any()) } returns false }
    private val vault = mockk<CredentialVault> {
        every { nodes } returns MutableStateFlow(emptyList())
        coEvery { node(any()) } returns null
    }
    private val direct = mockk<DirectLinkSettings>(relaxed = true) {
        every { usbBaudRate } returns flowOf(57_600)
    }
    private val demo = mockk<DemoSettings> {
        every { enabled } returns flowOf(false)
        coEvery { enable() } returns DemoIds.DRONE
    }
    private val agent = DiscoveredAgent(
        serviceName = "ados-drone", deviceId = "drone-1", name = "Drone", version = "1", board = null,
        paired = false, profile = "drone", role = null, host = "192.168.1.50", port = 8080, lastSeenMs = 0,
    )

    private val joinState = MutableStateFlow(com.altnautica.gcs.core.agent.wifi.WifiJoinState.Idle)
    private val wifiManager = mockk<WifiConnectionManager>(relaxed = true) { every { joinState } returns this@ConnectViewModelTest.joinState }
    private val apStoreMock = mockk<GroundStationApStore>(relaxed = true)

    private val inbox = SharedNodeInbox()

    private fun vm(found: kotlinx.coroutines.flow.Flow<List<DiscoveredAgent>> = flowOf(listOf(agent))) = ConnectViewModel(
        discovery = mockk<LanDiscovery> { every { browse() } returns found },
        pairing = pairing,
        vault = vault,
        directSettings = direct,
        directSource = mockk<DirectLinkSource>(relaxed = true),
        usb = mockk<UsbFlightControllers>(relaxed = true) { every { devices } returns MutableStateFlow(emptyList()) },
        wifi = wifiManager,
        apStore = apStoreMock,
        demo = demo,
        sharedNodes = inbox,
    )

    private fun credential(id: String) = NodeCredential(deviceId = id, apiKey = "k".repeat(32))

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun manualHostClaimsAnUnpairedNode() = runTest(dispatcher) {
        coEvery { pairing.probe("192.168.1.50") } returns PairingOutcome.Success(PairingInfo(deviceId = "drone-1", paired = false))
        coEvery { pairing.claim("192.168.1.50") } returns PairingOutcome.Success(credential("drone-1"))
        val vm = vm()
        backgroundScope.launch { vm.state.collect {} }
        vm.setHost("192.168.1.50")
        vm.submitHost()
        assertEquals(DeviceId("drone-1"), vm.state.value.connected)
    }

    @Test
    fun anUnreadableCredentialStoreIsReportedAndTheRetrySavesWithoutProbing() = runTest(dispatcher) {
        coEvery { pairing.probe("192.168.1.50") } returns PairingOutcome.Success(PairingInfo(deviceId = "drone-1", paired = false))
        coEvery { pairing.claim("192.168.1.50") } returnsMany listOf(
            PairingOutcome.Failure(PairingFailure.VaultUnavailable),
            PairingOutcome.Success(credential("drone-1")),
        )
        val vm = vm()
        backgroundScope.launch { vm.state.collect {} }
        vm.setHost("192.168.1.50")

        vm.submitHost()
        assertEquals(ConnectError.CredentialStoreUnavailable, vm.state.value.error)
        assertEquals(false, vm.state.value.busy)
        assertEquals(null, vm.state.value.connected)

        // The node now reports itself paired; the retry goes straight to the save.
        every { pairing.hasUnsavedClaim("192.168.1.50") } returns true
        vm.submitHost()
        assertEquals(DeviceId("drone-1"), vm.state.value.connected)
        coVerify(exactly = 1) { pairing.probe("192.168.1.50") }
        coVerify(exactly = 2) { pairing.claim("192.168.1.50") }
    }

    @Test
    fun manualHostOfAPairedNodeNeedsItsKeyThenAddsWithKey() = runTest(dispatcher) {
        coEvery { pairing.probe("192.168.1.50") } returns PairingOutcome.Success(PairingInfo(deviceId = "drone-1", name = "Drone", paired = true))
        val key = "0123456789abcdef0123456789abcdef"
        coEvery { pairing.addWithKey("192.168.1.50", key) } returns PairingOutcome.Success(credential("drone-1"))
        val vm = vm()
        backgroundScope.launch { vm.state.collect {} }

        vm.setHost("192.168.1.50")
        vm.submitHost()
        assertEquals("Drone", vm.state.value.needsKeyFor)
        assertNull(vm.state.value.connected)
        coVerify(exactly = 0) { pairing.claim(any()) }

        vm.setApiKey(key)
        vm.submitHost()
        assertEquals(DeviceId("drone-1"), vm.state.value.connected)
    }

    @Test
    fun manualHostValidatesBeforeSending() = runTest(dispatcher) {
        val vm = vm()
        backgroundScope.launch { vm.state.collect {} }
        vm.setHost("http://x")
        vm.setApiKey("short")
        vm.submitHost()
        assertEquals(InputError.InvalidHost, vm.state.value.hostError)
        assertEquals(InputError.KeyTooShort, vm.state.value.apiKeyError)
        coVerify(exactly = 0) { pairing.probe(any()) }
    }

    @Test
    fun discoveryHelpAppearsAfterTimeoutAndRetryResetsIt() = runTest(dispatcher) {
        val vm = vm(found = MutableStateFlow<List<DiscoveredAgent>>(emptyList()))
        backgroundScope.launch { vm.state.collect {} }
        assertEquals(false, vm.state.value.discoverySlow)
        advanceTimeBy(ConnectViewModel.DISCOVERY_HELP_MS + 1)
        runCurrent()
        assertEquals(true, vm.state.value.discoverySlow)
        vm.retryDiscovery()
        assertEquals(false, vm.state.value.discoverySlow)
    }

    @Test
    fun udpAndTcpEndpointsValidateAndSave() = runTest(dispatcher) {
        val vm = vm()
        backgroundScope.launch { vm.state.collect {} }

        vm.setUdpPort("70000")
        vm.submitNetwork()
        assertEquals(InputError.InvalidPort, vm.state.value.udpPortError)
        assertNull(vm.state.value.tcpPortError)

        vm.setUdpPort("14550")
        vm.submitNetwork()
        coVerify { direct.addEndpoint(DirectEndpoint.Udp(14550)) }
        assertEquals(DeviceId("udp:14550"), vm.state.value.connected)
        vm.consumeConnected()

        vm.setUdp(false)
        vm.setTcpHost("")
        vm.submitNetwork()
        assertEquals(InputError.Required, vm.state.value.tcpHostError)

        vm.setTcpHost("192.168.1.50")
        vm.setTcpPort("5760")
        vm.submitNetwork()
        coVerify { direct.addEndpoint(DirectEndpoint.Tcp("192.168.1.50", 5760)) }
        assertEquals(DeviceId("tcp:192.168.1.50:5760"), vm.state.value.connected)
    }

    @Test
    fun demoTurnsOnAndOpensTheDemoNode() = runTest(dispatcher) {
        val vm = vm()
        backgroundScope.launch { vm.state.collect {} }
        vm.enableDemo()
        coVerify { demo.enable() }
        assertEquals(DemoIds.DRONE, vm.state.value.connected)
    }

    @Test
    fun hostLinkFillsTheHostPageWithoutClaiming() = runTest(dispatcher) {
        val vm = vm()
        backgroundScope.launch { vm.state.collect {} }
        vm.applyDeepLink("https://drone-1.example-tailnet.ts.net")
        runCurrent()
        assertEquals(ConnectPage.ManualHost, vm.state.value.page)
        assertEquals("https://drone-1.example-tailnet.ts.net", vm.state.value.host)
        coVerify(exactly = 0) { pairing.claim(any()) }
    }

    @Test
    fun sharedNodeLinkSavesTheNodeOnce() = runTest(dispatcher) {
        val shared = SharedNode(v = 1, deviceId = "drone-1", host = "http://192.168.1.50:8080", apiKey = "k".repeat(32))
        coEvery { pairing.importShared(shared) } returns PairingOutcome.Success(credential("drone-1"))
        inbox.offer(shared)
        val vm = vm()
        backgroundScope.launch { vm.state.collect {} }
        vm.applyDeepLink(null)
        runCurrent()
        assertEquals(DeviceId("drone-1"), vm.state.value.connected)
        assertNull(inbox.take())
    }

    @Test
    fun theWifiCredentialIsKeptOnlyOnceTheStationJoined() = runTest(dispatcher) {
        every { wifiManager.requestGroundStationNetwork(any(), any()) } answers {
            joinState.value = com.altnautica.gcs.core.agent.wifi.WifiJoinState.Requesting
            true
        }
        val vm = vm()
        backgroundScope.launch { vm.state.collect {} }
        vm.setJoinText("secretpass")
        vm.joinGroundStationWifi()
        runCurrent()
        assertEquals(com.altnautica.gcs.core.agent.wifi.WifiJoinState.Requesting, vm.state.value.wifiJoin)
        coVerify(exactly = 0) { apStoreMock.store(any()) }

        joinState.value = com.altnautica.gcs.core.agent.wifi.WifiJoinState.Unavailable
        runCurrent()
        assertEquals(com.altnautica.gcs.core.agent.wifi.WifiJoinState.Unavailable, vm.state.value.wifiJoin)
        coVerify(exactly = 0) { apStoreMock.store(any()) }

        vm.joinGroundStationWifi()
        joinState.value = com.altnautica.gcs.core.agent.wifi.WifiJoinState.Joined
        runCurrent()
        coVerify(exactly = 1) { apStoreMock.store(any()) }
    }

    @Test
    fun busyTextAndDiscoveredProfileHaveWords() {
        assertEquals(R.string.connect_busy_pairing, busyTextRes(ConnectUiState(busy = true, page = ConnectPage.ManualHost)))
        assertEquals(R.string.connect_busy_connecting, busyTextRes(ConnectUiState(busy = true, page = ConnectPage.Network)))
        assertEquals(com.altnautica.gcs.core.designsystem.R.string.profile_ground_station, discoveredProfileRes("ground_station"))
        assertNull(discoveredProfileRes("toaster"))
    }
}
