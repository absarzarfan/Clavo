package com.google.mediapipe.examples.objectdetection.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BoundedLineQueueTest {
    @Test
    fun keepsOrderBelowCapacity() {
        val q = BoundedLineQueue<Int>(5)
        (1..3).forEach { q.offer(it) }
        val out = ArrayList<Int>()
        assertEquals(0, q.drainTo(out))
        assertEquals(listOf(1, 2, 3), out)
        assertEquals(0, q.size())
    }

    @Test
    fun whenFullDropsOldestAndCounts() {
        val q = BoundedLineQueue<Int>(3)
        (1..7).forEach { q.offer(it) }
        val out = ArrayList<Int>()
        assertEquals(4, q.drainTo(out))
        assertEquals(listOf(5, 6, 7), out)
    }

    @Test
    fun droppedCountResetsAfterDrain() {
        val q = BoundedLineQueue<Int>(1)
        q.offer(1); q.offer(2)
        q.drainTo(ArrayList())
        q.offer(3)
        val out = ArrayList<Int>()
        assertEquals(0, q.drainTo(out))
        assertEquals(listOf(3), out)
    }

    @Test
    fun sizeNeverExceedsCapacity() {
        val q = BoundedLineQueue<Int>(10)
        (1..1000).forEach { q.offer(it) }
        assertTrue(q.size() <= 10)
    }

    @Test
    fun concurrentProducersDoNotLoseCount() {
        val q = BoundedLineQueue<Int>(100)
        val threads = (1..4).map { t -> Thread { repeat(1000) { q.offer(t * 10000 + it) } } }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        val out = ArrayList<Int>()
        val dropped = q.drainTo(out)
        assertEquals(4000, out.size + dropped)
        assertEquals(100, out.size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun zeroCapacityRejected() {
        BoundedLineQueue<Int>(0)
    }
}
