package com.bimmerpulse.car

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPollShareHeldTest {

    private val share = CarPollShare(start = {}, stop = {})

    private val main = Any()
    private val cluster = Any()

    // Requirement B3
    @Test
    fun `not held at first`() {
        assertFalse(share.held.value)
    }

    // Requirement B3
    @Test
    fun `held while at least one owner holds the poll`() {
        share.acquire(main)
        assertTrue("one owner", share.held.value)

        share.acquire(cluster)
        assertTrue("two owners", share.held.value)

        share.release(main)
        assertTrue("one owner left", share.held.value)
    }

    // Requirement B3
    @Test
    fun `not held after the last owner released`() {
        share.acquire(main)
        share.acquire(cluster)
        assertTrue("setup: should be held", share.held.value)

        share.release(main)
        share.release(cluster)

        assertFalse(share.held.value)
    }

    // Requirement B3
    @Test
    fun `held again when acquired after everyone released`() {
        share.acquire(main)
        share.release(main)

        share.acquire(cluster)

        assertTrue(share.held.value)
    }

    // Requirement B3
    @Test
    fun `releasing a stranger does not change held`() {
        share.release(cluster)
        assertFalse("nobody holds the poll", share.held.value)

        share.acquire(main)
        share.release(cluster)
        assertTrue("main still holds the poll", share.held.value)
    }
}
