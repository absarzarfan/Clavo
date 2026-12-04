package com.google.mediapipe.examples.objectdetection.utils

import com.google.mediapipe.examples.objectdetection.utils.FieldLogStateMachine.State
import com.google.mediapipe.examples.objectdetection.utils.FieldLogStateMachine.StopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldLogStateMachineTest {
    @Test
    fun startsIdle() {
        val sm = FieldLogStateMachine()
        assertEquals(State.IDLE, sm.state)
        assertFalse(sm.recording)
    }

    @Test
    fun startThenStopByUser() {
        val sm = FieldLogStateMachine()
        assertTrue(sm.start())
        assertTrue(sm.recording)
        assertTrue(sm.stop(StopReason.USER))
        assertEquals(State.STOPPED, sm.state)
        assertEquals(StopReason.USER, sm.stopReason)
    }

    @Test
    fun secondStartWhileRecordingIsRejected() {
        val sm = FieldLogStateMachine()
        assertTrue(sm.start())
        assertFalse(sm.start())
    }

    @Test
    fun stopWhenNotRecordingIsRejected() {
        val sm = FieldLogStateMachine()
        assertFalse(sm.stop(StopReason.USER))
        sm.start()
        sm.stop(StopReason.USER)
        assertFalse(sm.stop(StopReason.LIMIT))
        assertEquals(StopReason.USER, sm.stopReason)
    }

    @Test
    fun canStartNewSessionAfterStop_resetsBytesAndReason() {
        val sm = FieldLogStateMachine(maxBytes = 100)
        sm.start()
        sm.addBytes(50)
        sm.stop(StopReason.USER)
        assertTrue(sm.start())
        assertEquals(0L, sm.bytes)
        assertNull(sm.stopReason)
    }

    @Test
    fun addBytes_reportsLimitWhenReached() {
        val sm = FieldLogStateMachine(maxBytes = 100)
        sm.start()
        assertFalse(sm.addBytes(60))
        assertFalse(sm.addBytes(39))
        assertTrue(sm.addBytes(1))
    }

    @Test
    fun defaultLimitIs20MB() {
        assertEquals(20L * 1024 * 1024, FieldLogStateMachine().maxBytes)
    }

    @Test
    fun autoStopByLimit() {
        val sm = FieldLogStateMachine(maxBytes = 10)
        sm.start()
        if (sm.addBytes(10)) sm.stop(StopReason.LIMIT)
        assertEquals(State.STOPPED, sm.state)
        assertEquals(StopReason.LIMIT, sm.stopReason)
    }
}
