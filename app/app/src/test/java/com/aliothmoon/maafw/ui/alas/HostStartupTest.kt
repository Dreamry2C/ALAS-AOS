package com.aliothmoon.maafw.ui.alas

import com.aliothmoon.maafw.privileged.PrivilegedServiceState
import com.aliothmoon.maafw.proot.StartupChecklistState
import com.aliothmoon.maafw.proot.StartupStep
import com.aliothmoon.maafw.proot.StepStatus
import com.aliothmoon.maafw.service.HostSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HostStartupTest {
    @Test fun connectingAndRepairingAreActiveTogether() {
        val host = HostSnapshot(connection = PrivilegedServiceState.Connecting)
        val runtime = StartupChecklistState().begin(StartupStep.ENVIRONMENT)
        val rows = host.startupSteps() + runtime.steps
        assertEquals(StartupStep.entries.toList(), rows.map { it.step })
        assertEquals(listOf(StartupStep.PRIVILEGED, StartupStep.ENVIRONMENT),
            rows.filter { it.status == StepStatus.ACTIVE }.map { it.step })
        assertEquals(listOf(StepStatus.WAITING, StepStatus.WAITING), rows.drop(1).take(2).map { it.status })
    }

    @Test fun disconnectedSkipsAndConnectionFailureWarnsWithoutBlockingRuntime() {
        assertTrue(HostSnapshot().startupSteps().all { it.status == StepStatus.SKIPPED })
        for (state in listOf(PrivilegedServiceState.Error, PrivilegedServiceState.Died)) {
            assertEquals(listOf(StepStatus.WARNING, StepStatus.SKIPPED, StepStatus.SKIPPED),
                HostSnapshot(connection = state).startupSteps().map { it.status })
        }
    }

    @Test fun bridgeAndDisplayCanFinishInEitherOrderAndRecover() {
        val host = HostSnapshot(connection = PrivilegedServiceState.Connected)
        assertEquals(listOf(StepStatus.DONE, StepStatus.ACTIVE, StepStatus.DONE),
            host.copy(bridgeReachable = true).startupSteps().map { it.status })
        assertEquals(listOf(StepStatus.DONE, StepStatus.DONE, StepStatus.ACTIVE),
            host.copy(vdDisplayId = 2).startupSteps().map { it.status })
        val failed = host.copy(displayFailed = true, bridgeChecked = true)
        assertTrue(failed.startupSteps().drop(1).all { it.status == StepStatus.WARNING })
        assertTrue(failed.copy(vdDisplayId = 2, bridgeReachable = true).startupSteps().all { it.status == StepStatus.DONE })
    }
}
