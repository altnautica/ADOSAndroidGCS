package com.altnautica.gcs.feature.configure.wizard

import com.altnautica.gcs.core.agent.fcsetup.FcSetupEvent
import com.altnautica.gcs.core.agent.fcsetup.FcSetupOverview
import com.altnautica.gcs.core.agent.fcsetup.RevertReply
import com.altnautica.gcs.core.agent.fcsetup.SetupBackend
import com.altnautica.gcs.core.agent.fcsetup.SetupRevert
import com.altnautica.gcs.core.agent.fcsetup.SetupRevertState
import com.altnautica.gcs.core.agent.fcsetup.SetupStep
import com.altnautica.gcs.core.agent.fcsetup.SetupStepState
import com.altnautica.gcs.core.agent.fcsetup.SetupWizard
import com.altnautica.gcs.core.agent.fcsetup.StepReply
import com.altnautica.gcs.core.agent.fcsetup.WizardReply
import com.altnautica.gcs.core.agent.http.AgentError
import com.altnautica.gcs.core.agent.http.AgentResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SetupSessionTest {
    private val outputs = SetupStep(wizard = "ground", step = "outputs", titleKey = "setup.outputs.title", state = SetupStepState.Done)

    /** Records calls; `runStep` waits on [stepGate]; the first stream sends a step, then drops. */
    private class Backend(private val waiting: SetupStep) : SetupBackend {
        val calls = mutableListOf<String>()
        var stepGate: CompletableDeferred<Unit>? = null
        var dropFirstStream = false

        /** The overviews after the first that fail before one succeeds. */
        var failingOverviews = 0

        /** The restore the agent reports. */
        var revert: SetupRevert? = null
        private var streams = 0
        private var overviews = 0

        override suspend fun overview(): AgentResult<FcSetupOverview> {
            if (overviews++ > 0 && failingOverviews > 0) {
                failingOverviews--
                return AgentResult.Err(AgentError.Network(java.io.IOException("unreachable")))
            }
            return AgentResult.Ok(
                FcSetupOverview(uid = "fc", wizards = listOf(SetupWizard("ground", steps = listOf(waiting.copy(state = SetupStepState.Done)))), revert = revert),
            )
        }

        override fun stream(): Flow<FcSetupEvent> = flow {
            if (dropFirstStream && streams++ == 0) {
                emit(FcSetupEvent.Step(1, waiting))
                throw java.io.IOException("link dropped")
            }
            awaitCancellation()
        }

        override suspend fun resume(wizard: String): AgentResult<WizardReply> = AgentResult.Ok(WizardReply(wizard = null))

        override suspend fun start(wizard: String): AgentResult<WizardReply> {
            calls += "start"
            return AgentResult.Ok(WizardReply())
        }

        override suspend fun action(wizard: String, step: String, action: String, args: JsonObject?): AgentResult<StepReply> {
            calls += "action $action"
            return AgentResult.Ok(StepReply())
        }

        override suspend fun runStep(wizard: String, step: String): AgentResult<StepReply> {
            calls += "run $step"
            stepGate?.await()
            return AgentResult.Ok(StepReply())
        }

        override suspend fun abort(wizard: String): AgentResult<WizardReply> {
            calls += "abort"
            return AgentResult.Ok(WizardReply())
        }

        override suspend fun revert(snapshot: String): AgentResult<RevertReply> {
            calls += "revert"
            revert = SetupRevert(SetupRevertState.Writing, snapshot)
            return AgentResult.Ok(RevertReply(writes = 812))
        }
    }

    @Test
    fun abortGoesOutWhileAnotherRequestIsInFlight() = runTest {
        val backend = Backend(outputs.copy(state = SetupStepState.WaitingUser))
        val session = SetupSession(backend, backgroundScope)
        session.open()
        runCurrent()

        backend.stepGate = CompletableDeferred()
        session.runStep("ground", "outputs")
        runCurrent()
        assertTrue(session.state.value.busy)

        session.abort("ground")
        runCurrent()
        assertEquals(listOf("run outputs", "abort"), backend.calls)

        // Other requests still wait their turn.
        session.action("ground", "outputs", "next")
        runCurrent()
        assertEquals(listOf("run outputs", "abort"), backend.calls)
    }

    @Test
    fun aRestoreBlocksTheStepsUntilTheAgentReportsItsEnd() = runTest {
        val backend = Backend(outputs)
        val session = SetupSession(backend, backgroundScope)
        session.open()
        runCurrent()
        session.revert("a.param")
        runCurrent()
        assertTrue(session.state.value.actionsBlocked)
        session.runStep("ground", "outputs")
        advanceTimeBy(5_000)
        assertEquals(listOf("revert"), backend.calls)

        backend.revert = SetupRevert(SetupRevertState.Done, "a.param")
        advanceTimeBy(1_001)
        assertFalse(session.state.value.actionsBlocked)
    }

    @Test
    fun aDroppedStreamMarksStepsStaleUntilTheNextOverview() = runTest {
        val waiting = outputs.copy(state = SetupStepState.WaitingUser)
        val backend = Backend(waiting).apply { dropFirstStream = true }
        val session = SetupSession(backend, backgroundScope)
        session.open()
        runCurrent()

        val s = session.state.value
        assertEquals(SetupStepState.WaitingUser, s.step("ground", "outputs")?.state)
        assertTrue("the last step update is not live after the drop", s.stale)
        assertTrue(s.actionsBlocked)

        session.action("ground", "outputs", "hold_props_off")
        runCurrent()
        assertTrue("a stale step action is not sent", backend.calls.isEmpty())

        advanceTimeBy(2_001)
        runCurrent()
        assertFalse(session.state.value.stale)
        assertEquals(SetupStepState.Done, session.state.value.step("ground", "outputs")?.state)
    }

    @Test
    fun aFailedOverviewAfterAReconnectIsRetriedUntilTheStepsAreLive() = runTest {
        val backend = Backend(outputs.copy(state = SetupStepState.WaitingUser)).apply {
            dropFirstStream = true
            failingOverviews = 2 // the overview right after the reconnect, and its first retry
        }
        val session = SetupSession(backend, backgroundScope)
        session.open()
        runCurrent()
        assertTrue(session.state.value.stale)

        advanceTimeBy(2_001)
        runCurrent()
        assertTrue("the overview failed: still not live", session.state.value.stale)
        assertTrue(session.state.value.problem != null)

        advanceTimeBy(2_001)
        runCurrent()
        assertTrue(session.state.value.stale)

        advanceTimeBy(2_001)
        runCurrent()
        assertFalse("a retried overview makes the steps live again", session.state.value.stale)
        assertTrue(session.state.value.problem == null)
        assertEquals(SetupStepState.Done, session.state.value.step("ground", "outputs")?.state)
    }
}
