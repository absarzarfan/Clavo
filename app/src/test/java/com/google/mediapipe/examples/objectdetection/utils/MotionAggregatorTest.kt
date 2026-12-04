package com.google.mediapipe.examples.objectdetection.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MotionAggregatorTest {
    @Test
    fun noSamplesGivesNull() {
        assertNull(MotionAggregator().summaryAndReset())
    }

    @Test
    fun accelAverageAndMax() {
        val m = MotionAggregator()
        m.addAccel(0f, 0f, 3f)
        m.addAccel(0f, 4f, 0f)
        m.addAccel(0f, 0f, 5f)
        assertEquals("acc_avg=4.000;acc_max=5.000;acc_n=3", m.summaryAndReset())
    }

    @Test
    fun gyroOnlyOmitsAccelKeys() {
        val m = MotionAggregator()
        m.addGyro(3f, 4f, 0f)
        assertEquals("gyro_avg=5.000;gyro_max=5.000;gyro_n=1", m.summaryAndReset())
    }

    @Test
    fun resetsAfterSummary() {
        val m = MotionAggregator()
        m.addAccel(1f, 0f, 0f)
        m.summaryAndReset()
        assertNull(m.summaryAndReset())
    }
}
