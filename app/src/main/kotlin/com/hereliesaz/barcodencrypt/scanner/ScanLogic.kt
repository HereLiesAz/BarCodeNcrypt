package com.hereliesaz.barcodencrypt.scanner

/*
 * The decisions the camera scanner makes, kept free of Android types so they run in plain JVM
 * tests. The camera code only feeds these and acts on what they say.
 */

/** What to do about the camera before a scan can start. */
enum class PermissionStep {
    /** The device has no camera: say so; manual entry is the only way. */
    NoCamera,

    /** Permission is held: show the preview. */
    Preview,

    /** The system says the person should be told why before being asked again. */
    Explain,

    /** Ask the system. */
    Ask,
}

/** What the permission answer means for the scan. */
enum class AfterAsk {
    Preview,

    /** The person said no (or the system did). Offer manual entry. */
    Denied,

    /** The window went away before an answer came back. The scan ends as cancelled. */
    Interrupted,
}

object ScanPlan {
    fun beforeScan(hasCamera: Boolean, granted: Boolean, shouldExplain: Boolean): PermissionStep = when {
        !hasCamera -> PermissionStep.NoCamera
        granted -> PermissionStep.Preview
        shouldExplain -> PermissionStep.Explain
        else -> PermissionStep.Ask
    }

    /** [granted] is null when the request was cut short. */
    fun afterAsk(granted: Boolean?): AfterAsk = when (granted) {
        true -> AfterAsk.Preview
        false -> AfterAsk.Denied
        null -> AfterAsk.Interrupted
    }

    /** A value worth returning: not blank, and not a payload so large it is surely not a key. */
    fun acceptable(value: String?): Boolean = value != null && value.isNotBlank() && value.length <= MAX_VALUE_LENGTH

    const val MAX_VALUE_LENGTH = 4_096
}

/**
 * Decides when a stream of per-frame reads becomes one result.
 *
 * A value must be read [required] times in a row, each within [maxGapMs] of the last, so one noisy
 * frame is not taken for a barcode. "In a row" is strict: a frame with no code (or one that is not
 * an acceptable value), or a different value, ends the streak, and counting starts again from
 * the next read. Once a value is accepted nothing else ever is: the scan has a single result,
 * however many frames the camera still delivers before it is torn down.
 */
class ScanDebounce(private val required: Int = 2, private val maxGapMs: Long = 1_000L) {
    init {
        require(required >= 1) { "required must be at least 1" }
        require(maxGapMs > 0) { "maxGapMs must be positive" }
    }

    private var candidate: String? = null
    private var streak = 0
    private var lastAtMs = 0L
    private var finished = false

    /** The accepted value on the read that completes it, otherwise null. */
    @Synchronized
    fun offer(value: String?, nowMs: Long): String? {
        if (finished) return null
        if (!ScanPlan.acceptable(value)) {
            candidate = null
            streak = 0
            return null
        }
        val same = value == candidate && nowMs - lastAtMs <= maxGapMs
        streak = if (same) streak + 1 else 1
        candidate = value
        lastAtMs = nowMs
        if (streak < required) return null
        finished = true
        return value
    }

    @Synchronized
    fun isFinished(): Boolean = finished
}
