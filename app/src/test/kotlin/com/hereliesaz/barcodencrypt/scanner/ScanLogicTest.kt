package com.hereliesaz.barcodencrypt.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ScanLogicTest {

    @Test
    fun `no camera comes first, whatever the permission says`() {
        assertEquals(PermissionStep.NoCamera, ScanPlan.beforeScan(hasCamera = false, granted = true, shouldExplain = false))
        assertEquals(PermissionStep.NoCamera, ScanPlan.beforeScan(hasCamera = false, granted = false, shouldExplain = true))
    }

    @Test
    fun `a held permission goes straight to the preview`() {
        assertEquals(PermissionStep.Preview, ScanPlan.beforeScan(hasCamera = true, granted = true, shouldExplain = false))
        assertEquals(PermissionStep.Preview, ScanPlan.beforeScan(hasCamera = true, granted = true, shouldExplain = true))
    }

    @Test
    fun `a missing permission is explained when the system asks for that, and asked for otherwise`() {
        assertEquals(PermissionStep.Explain, ScanPlan.beforeScan(hasCamera = true, granted = false, shouldExplain = true))
        assertEquals(PermissionStep.Ask, ScanPlan.beforeScan(hasCamera = true, granted = false, shouldExplain = false))
    }

    @Test
    fun `every permission answer has an outcome, including none`() {
        assertEquals(AfterAsk.Preview, ScanPlan.afterAsk(true))
        assertEquals(AfterAsk.Denied, ScanPlan.afterAsk(false))
        assertEquals(AfterAsk.Interrupted, ScanPlan.afterAsk(null))
    }

    @Test
    fun `blank, missing and oversized reads are not values`() {
        assertFalse(ScanPlan.acceptable(null))
        assertFalse(ScanPlan.acceptable(""))
        assertFalse(ScanPlan.acceptable("   "))
        assertFalse(ScanPlan.acceptable("x".repeat(ScanPlan.MAX_VALUE_LENGTH + 1)))
        assertTrue(ScanPlan.acceptable("x".repeat(ScanPlan.MAX_VALUE_LENGTH)))
        assertTrue(ScanPlan.acceptable("9780201633610"))
    }

    @Test
    fun `a value is accepted on its second consecutive read`() {
        val debounce = ScanDebounce(required = 2)
        assertNull(debounce.offer("123", 0))
        assertEquals("123", debounce.offer("123", 100))
        assertTrue(debounce.isFinished())
    }

    @Test
    fun `a different value restarts the count`() {
        val debounce = ScanDebounce(required = 2)
        assertNull(debounce.offer("111", 0))
        assertNull(debounce.offer("222", 100))
        assertNull(debounce.offer("111", 200))
        assertEquals("111", debounce.offer("111", 300))
    }

    @Test
    fun `reads too far apart do not add up`() {
        val debounce = ScanDebounce(required = 2, maxGapMs = 500)
        assertNull(debounce.offer("123", 0))
        assertNull(debounce.offer("123", 501))
        assertEquals("123", debounce.offer("123", 1_000))
    }

    @Test
    fun `there is exactly one result however many frames follow`() {
        val debounce = ScanDebounce(required = 2)
        debounce.offer("123", 0)
        assertEquals("123", debounce.offer("123", 10))
        repeat(50) { i ->
            assertNull("frame $i", debounce.offer("123", 20L + i))
            assertNull("frame $i", debounce.offer("456", 20L + i))
        }
    }

    @Test
    fun `a frame with no code between two reads breaks the streak`() {
        val debounce = ScanDebounce(required = 2)
        assertNull(debounce.offer("123", 0))
        assertNull(debounce.offer(null, 10))
        // The empty frame ended the streak: this read is the first of a new one.
        assertNull(debounce.offer("123", 20))
        assertEquals("123", debounce.offer("123", 30))
    }

    @Test
    fun `a blank or oversized read also breaks the streak`() {
        val debounce = ScanDebounce(required = 2)
        assertNull(debounce.offer("123", 0))
        assertNull(debounce.offer("   ", 10))
        assertNull(debounce.offer("123", 20))
        assertNull(debounce.offer("x".repeat(ScanPlan.MAX_VALUE_LENGTH + 1), 30))
        assertNull(debounce.offer("123", 40))
        assertEquals("123", debounce.offer("123", 50))
    }

    @Test
    fun `three reads in a row are needed when three are required, and any break restarts the count`() {
        val debounce = ScanDebounce(required = 3)
        assertNull(debounce.offer("9", 0))
        assertNull(debounce.offer("9", 10))
        assertNull(debounce.offer(null, 20))
        assertNull(debounce.offer("9", 30))
        assertNull(debounce.offer("9", 40))
        assertEquals("9", debounce.offer("9", 50))
    }

    @Test
    fun `one read is enough when only one is required`() {
        assertEquals("abc", ScanDebounce(required = 1).offer("abc", 0))
    }

    @Test
    fun `bad settings are refused`() {
        try {
            ScanDebounce(required = 0)
            fail("required = 0 should be refused")
        } catch (expected: IllegalArgumentException) {
            // expected
        }
        try {
            ScanDebounce(maxGapMs = 0)
            fail("maxGapMs = 0 should be refused")
        } catch (expected: IllegalArgumentException) {
            // expected
        }
    }
}
