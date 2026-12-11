package com.hereliesaz.barcodencrypt

import com.hereliesaz.barcodencrypt.ports.BarcodeScanner
import com.hereliesaz.barcodencrypt.ports.ScanResult

/** A scanner that returns what the test queued, in order, and Cancelled when the queue is empty. */
class ScriptedScanner(vararg results: ScanResult) : BarcodeScanner {
    private val queue = ArrayDeque(results.toList())
    var scans = 0
        private set

    fun enqueue(result: ScanResult) {
        queue.addLast(result)
    }

    override suspend fun scan(): ScanResult {
        scans++
        return queue.removeFirstOrNull() ?: ScanResult.Cancelled
    }
}
