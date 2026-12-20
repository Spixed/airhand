package app.airhand.android.host

import app.airhand.android.host.SessionKeepAliveService.KeepAliveState
import app.airhand.android.host.SessionKeepAliveService.StopAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionKeepAliveServiceTest {
    @Test
    fun stopWhenIdleIsIgnored() {
        val state = KeepAliveState()
        assertEquals(StopAction.IGNORE, state.onStopRequested())
        assertFalse(state.startRequested)
        assertFalse(state.inForeground)
        assertFalse(state.stopRequested)
    }

    @Test
    fun stopBeforeForegroundDefersUntilFulfillment() {
        val state = KeepAliveState()
        assertTrue(state.attemptStart { true })
        assertTrue(state.startRequested)
        assertFalse(state.inForeground)
        assertFalse(state.stopRequested)

        assertEquals(StopAction.DEFER, state.onStopRequested())
        assertTrue(state.startRequested)
        assertFalse(state.inForeground)
        assertTrue(state.stopRequested)

        assertTrue(state.needsForegroundFulfillment())
        state.onEnteredForeground()
        assertFalse(state.startRequested)
        assertTrue(state.inForeground)
        assertTrue(state.stopRequested)

        assertTrue(state.consumeForegroundForStop())
        assertFalse(state.startRequested)
        assertFalse(state.inForeground)
        assertFalse(state.stopRequested)
    }

    @Test
    fun stopWhileInForegroundRequestsStopService() {
        val state = KeepAliveState()
        assertTrue(state.attemptStart { true })
        state.onEnteredForeground()

        assertEquals(StopAction.STOP_SERVICE, state.onStopRequested())
        assertFalse(state.stopRequested)
        assertTrue(state.inForeground)

        state.reset()
        assertFalse(state.startRequested)
        assertFalse(state.inForeground)
        assertFalse(state.stopRequested)
    }

    @Test
    fun failedStartDoesNotLeaveStartRequested() {
        val state = KeepAliveState()
        assertFalse(state.attemptStart { false })
        assertFalse(state.startRequested)
        assertFalse(state.inForeground)
        assertFalse(state.stopRequested)
        assertEquals(StopAction.IGNORE, state.onStopRequested())
    }

    @Test
    fun restartBeforeFulfillmentClearsDeferredStop() {
        val state = KeepAliveState()
        assertTrue(state.attemptStart { true })
        assertEquals(StopAction.DEFER, state.onStopRequested())
        assertTrue(state.stopRequested)

        assertTrue(state.attemptStart { true })
        assertTrue(state.startRequested)
        assertFalse(state.stopRequested)

        state.onEnteredForeground()
        assertTrue(state.inForeground)
        assertFalse(state.startRequested)
        assertFalse(state.stopRequested)
    }

    @Test
    fun failedRestartRestoresPendingStopState() {
        val state = KeepAliveState()
        assertTrue(state.attemptStart { true })
        assertEquals(StopAction.DEFER, state.onStopRequested())

        assertFalse(state.attemptStart { false })
        assertTrue(state.startRequested)
        assertTrue(state.stopRequested)
        assertTrue(state.needsForegroundFulfillment())
    }

    @Test
    fun synchronousStartCommandFulfillmentIsNotOverwritten() {
        val state = KeepAliveState()
        assertTrue(state.attemptStart {
            assertTrue(state.needsForegroundFulfillment())
            state.onEnteredForeground()
            true
        })
        assertFalse(state.startRequested)
        assertTrue(state.inForeground)
        assertFalse(state.stopRequested)
    }

    @Test
    fun consumeForegroundForStopReturnsFalseWhenNotForeground() {
        val state = KeepAliveState()
        assertTrue(state.attemptStart { true })
        assertEquals(StopAction.DEFER, state.onStopRequested())

        assertFalse(state.consumeForegroundForStop())
        assertFalse(state.startRequested)
        assertFalse(state.inForeground)
        assertFalse(state.stopRequested)
    }

    @Test
    fun restartWhileInForegroundClearsStartRequestedWhenHandled() {
        val state = KeepAliveState()
        assertTrue(state.attemptStart { true })
        state.onEnteredForeground()

        assertTrue(state.attemptStart { true })
        assertTrue(state.startRequested)
        assertTrue(state.inForeground)
        assertFalse(state.needsForegroundFulfillment())

        state.clearStartRequested()
        assertFalse(state.startRequested)
        assertTrue(state.inForeground)
    }
}
