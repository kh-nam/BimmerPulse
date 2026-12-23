package com.bimmerpulse.car

import org.junit.Assert.assertEquals
import org.junit.Test

class CarPollShareTest {

    private var starts = 0
    private var stops = 0
    private val share = CarPollShare(start = { starts++ }, stop = { stops++ })

    private val main = Any()
    private val cluster = Any()

    // Requirement 8
    @Test
    fun `first acquire starts the poll once`() {
        share.acquire(main)

        assertEquals(1, starts)
        assertEquals(0, stops)
    }

    // Requirement 8
    @Test
    fun `a second owner does not start the poll again`() {
        share.acquire(main)
        share.acquire(cluster)

        assertEquals(1, starts)
    }

    // Requirement 8
    @Test
    fun `the same owner acquiring twice does not start the poll again`() {
        share.acquire(main)
        share.acquire(main)

        assertEquals(1, starts)
    }

    // Requirement 9
    @Test
    fun `releasing one of two owners does not stop the poll`() {
        share.acquire(main)
        share.acquire(cluster)

        share.release(main)

        assertEquals(0, stops)
    }

    // Requirement 9
    @Test
    fun `releasing the last owner stops the poll once`() {
        share.acquire(main)
        share.acquire(cluster)

        share.release(main)
        share.release(cluster)

        assertEquals(1, stops)
    }

    // Requirement 9
    @Test
    fun `a single owner releasing stops the poll`() {
        share.acquire(main)

        share.release(main)

        assertEquals(1, stops)
    }

    // Requirement 10
    @Test
    fun `releasing an owner that already released does nothing`() {
        share.acquire(main)
        share.release(main)

        share.release(main)

        assertEquals(1, stops)
    }

    // Requirement 10
    @Test
    fun `releasing an owner that never acquired does nothing`() {
        share.release(main)

        assertEquals(0, stops)
        assertEquals(0, starts)
    }

    // Requirement 10
    @Test
    fun `releasing a stranger while another owner holds the poll does not stop it`() {
        share.acquire(main)

        share.release(cluster)

        assertEquals(0, stops)
    }

    // Requirement 10
    @Test
    fun `acquire after all owners released starts the poll again`() {
        share.acquire(main)
        share.release(main)

        share.acquire(cluster)

        assertEquals(2, starts)
    }

    // Requirement 11
    @Test
    fun `retry starts again while an owner holds the poll`() {
        share.acquire(main)

        share.retry()

        assertEquals(2, starts)
        assertEquals(0, stops)
    }

    // Requirement 11
    @Test
    fun `retry with no owner does nothing`() {
        share.retry()

        assertEquals(0, starts)
        assertEquals(0, stops)
    }

    // Requirement 11
    @Test
    fun `retry after the last owner released does nothing`() {
        share.acquire(main)
        share.release(main)

        share.retry()

        assertEquals(1, starts)
        assertEquals(1, stops)
    }
}
