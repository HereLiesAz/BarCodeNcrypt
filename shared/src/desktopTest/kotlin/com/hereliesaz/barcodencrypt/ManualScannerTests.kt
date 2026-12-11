package com.hereliesaz.barcodencrypt

import com.hereliesaz.barcodencrypt.ports.ScanResult
import com.hereliesaz.barcodencrypt.ui.ManualEntryScanner
import com.hereliesaz.conveyance.ActState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class ManualScannerTests {

    @Test
    fun `confirming returns the trimmed value and ends the prompt`() = runTest(UnconfinedTestDispatcher()) {
        val scanner = ManualEntryScanner()
        val result = async { scanner.scan() }
        assertTrue(scanner.isPrompting)

        assertEquals("scan.value", assertIs<ActState.Blocked>(scanner.acts.confirm.state()).gate.id)
        scanner.entry = "  4006381333931 "
        assertEquals(ActState.Ready, scanner.acts.confirm.state())
        assertEquals(ActState.Settled, scanner.acts.confirm.engage())

        assertEquals(ScanResult.Scanned("4006381333931"), result.await())
        assertFalse(scanner.isPrompting)
    }

    @Test
    fun `cancelling reports a cancelled scan`() = runTest(UnconfinedTestDispatcher()) {
        val scanner = ManualEntryScanner()
        val result = async { scanner.scan() }
        assertEquals(ActState.Settled, scanner.acts.cancelScan.engage())
        assertEquals(ScanResult.Cancelled, result.await())
        assertFalse(scanner.isPrompting)
    }

    @Test
    fun `a second scan ends the first as cancelled`() = runTest(UnconfinedTestDispatcher()) {
        val scanner = ManualEntryScanner()
        val first = async { scanner.scan() }
        val second = async { scanner.scan() }
        assertEquals(ScanResult.Cancelled, first.await())
        assertTrue(scanner.isPrompting)
        scanner.cancel()
        assertEquals(ScanResult.Cancelled, second.await())
    }

    @Test
    fun `leaving mid-scan clears the prompt`() = runTest(UnconfinedTestDispatcher()) {
        val scanner = ManualEntryScanner()
        val job = async { scanner.scan() }
        assertTrue(scanner.isPrompting)
        job.cancel()
        assertFalse(scanner.isPrompting)
    }
}
