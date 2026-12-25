package com.altnautica.gcs.feature.cockpit.swarm

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.altnautica.gcs.core.model.MissionState
import com.altnautica.gcs.core.skills.MonotonicClock
import com.altnautica.gcs.core.skills.builtin.pauseOnFlightController
import com.altnautica.gcs.feature.cockpit.CockpitViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow

/** What the top bar's swarm stop acts on. */
interface SwarmStopHost {
    val state: StateFlow<SwarmStopState>
    fun nowMs(): Long
    fun stop()
    suspend fun resume(): SwarmResumeResult
}

/** The cockpit's swarm stop; null where nothing provides one. */
val LocalSwarmStop = staticCompositionLocalOf<SwarmStopHost?> { null }

@HiltViewModel
internal class SwarmStopViewModel @Inject constructor(val store: SwarmStopStore, val clock: MonotonicClock) : ViewModel()

/** The swarm stop for the drone [vm] flies; it reads the swarm while the cockpit is started. */
@Composable
internal fun rememberSwarmStop(vm: CockpitViewModel): SwarmStopHost {
    val swarm = hiltViewModel<SwarmStopViewModel>()
    val flown by vm.extensionNodeId.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(swarm, flown, lifecycle) {
        val id = flown ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { swarm.store.watch(id) }
    }
    return remember(swarm, vm) {
        object : SwarmStopHost {
            override val state get() = swarm.store.state
            override fun nowMs() = swarm.clock.nowMs()
            override fun stop() {
                val vehicle = vm.vehicle.value
                val missionRunning = vm.pilotState.value?.mission?.state == MissionState.Active
                swarm.store.stop(vehicle?.let { v -> suspend { pauseOnFlightController(v, missionRunning) } })
            }
            override suspend fun resume() = swarm.store.resume()
        }
    }
}
