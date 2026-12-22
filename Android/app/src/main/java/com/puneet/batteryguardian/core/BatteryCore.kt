// Copied from core/bindings/kotlin/BatteryCore.kt - that file is the source of
// truth. Keep them identical.

package com.puneet.batteryguardian.core

/**
 * The shared rules, called from Kotlin.
 *
 * The rules themselves are Rust (see `core/`), loaded from
 * `libbatteryguardian_core.so`. This object is the whole binding: no generator, no
 * serialisation, plain numbers in and out.
 *
 * The point of the exercise is that Android and Windows cannot disagree about a
 * rule, because there is one implementation. The message text is not here - that
 * stays in `strings.xml`, where it can be translated.
 */
object BatteryCore {

    init {
        // On a device the library is in the APK and System.loadLibrary finds it.
        // The JVM unit tests run on the build machine, where java.library.path is
        // unreliable in a forked test worker, so Gradle passes the built library's
        // absolute path and it is loaded directly.
        // Both are checked: a system property is not reliably inherited by a
        // forked Gradle test worker, but an environment variable always is.
        val explicit = System.getProperty("batteryguardian.core.path")
            ?: System.getenv("BATTERYGUARDIAN_CORE_PATH")

        // Rethrown with the path in the message: an UnsatisfiedLinkError on its own
        // does not say whether the path was missing or the load itself failed.
        //
        // This runs in `init`, so a failure surfaces to callers as
        // ExceptionInInitializerError and then NoClassDefFoundError for the rest of the
        // process. That is why `isAvailable` exists: a caller can ask before calling,
        // and the app can say "the rule engine is unavailable" instead of dying.
        try {
            if (explicit != null) {
                System.load(explicit)
            } else {
                System.loadLibrary("batteryguardian_core")
            }
        } catch (error: UnsatisfiedLinkError) {
            // Robolectric gives each sandbox its own classloader, and the JVM refuses
            // to load the same file into two of them. The library is stateless, so a
            // private copy per classloader is harmless and keeps the tests runnable
            // on the JVM rather than requiring a device for every rule.
            val recovered = if (explicit != null) loadPrivateCopy(explicit) else false
            if (!recovered) {
                // `initCause`, not string concatenation: the original throwable is
                // what says whether the file was missing, built for the wrong ABI, or
                // refused by the linker. Stringified, every crash report for this
                // class is unactionable.
                throw UnsatisfiedLinkError(
                    "could not load the shared core. property=" +
                        System.getProperty("batteryguardian.core.path") +
                        " env=" + System.getenv("BATTERYGUARDIAN_CORE_PATH") +
                        " java.library.path=" + System.getProperty("java.library.path")
                ).also { it.initCause(error) }
            }
        }
    }

    /** 0 unknown, 1 low, 2 in band, 3 high. */
    const val BAND_UNKNOWN = 0
    const val BAND_LOW = 1
    const val BAND_IN_BAND = 2
    const val BAND_HIGH = 3

    const val ACTION_NONE = 0
    const val ACTION_TURN_ON = 1
    const val ACTION_TURN_OFF = 2

    const val RELAY_UNKNOWN = 0
    const val RELAY_ON = 1
    const val RELAY_OFF = 2

    /** The band and whether it changed on this reading. */
    data class Signal(val band: Int, val previous: Int, val changed: Boolean)

    /** What the history analysis produced. */
    data class Stats(
        val total: Int,
        val average: Int,
        val min: Int,
        val max: Int,
        val aboveSeconds: Long,
        val belowSeconds: Long,
        val idealSeconds: Long,
        val days: Int,
        val drainPerHour: Double?,
        val timeToEmptySeconds: Long?,
        val annualWear: Double,
        /** One row per calendar day, oldest first. */
        val daily: List<Daily> = emptyList(),
    )

    /**
     * Classify a reading.
     *
     * [hasPair] false means "no levels configured"; the pair is then ignored and
     * the band comes back unknown.
     */
    fun evaluateThreshold(
        batteryPercent: Int,
        readingUsable: Boolean,
        hasPair: Boolean,
        high: Int,
        low: Int,
        margin: Int,
        previous: Int,
    ): Signal {
        val packed = nativeEvaluateThreshold(
            batteryPercent,
            if (readingUsable) 1 else 0,
            if (hasPair) 1 else 0,
            high,
            low,
            margin,
            previous,
        )
        return Signal(
            band = (packed ushr 16) and 0xFF,
            previous = (packed ushr 8) and 0xFF,
            changed = (packed and 0xFF) != 0,
        )
    }

    /** 0 when the pair is usable, otherwise the error code. */
    fun validateThresholds(high: Int, low: Int, margin: Int): Int =
        nativeValidateThresholds(high, low, margin)

    /** Which alerts apply: bit 0 high, bit 1 low. */
    fun evaluateAlert(band: Int, onAc: Boolean): Int =
        nativeEvaluateAlert(band, if (onAc) 1 else 0)

    fun isQuietAt(enabled: Boolean, startMinute: Int, endMinute: Int, minute: Int): Boolean =
        nativeIsQuietAt(if (enabled) 1 else 0, startMinute, endMinute, minute) != 0

    /** 0 usable, 1 times outside a day, 2 start and end identical. */
    fun validateQuietHours(enabled: Boolean, startMinute: Int, endMinute: Int): Int =
        nativeValidateQuietHours(if (enabled) 1 else 0, startMinute, endMinute)

    /**
     * 0 when the plug configuration is usable: 1 device id missing, 2 host missing,
     * 3 port out of range, 4 thresholds out of range, 5 low not below high,
     * 6 gap too small.
     */
    fun validatePlug(
        enabled: Boolean,
        high: Int,
        low: Int,
        deviceIdPresent: Boolean,
        hostPresent: Boolean,
        port: Int,
    ): Int = nativeValidatePlug(
        if (enabled) 1 else 0,
        high,
        low,
        if (deviceIdPresent) 1 else 0,
        if (hostPresent) 1 else 0,
        port,
    )

    fun decidePlug(band: Int, relay: Int, enabled: Boolean): Int =
        nativeDecidePlug(band, relay, if (enabled) 1 else 0)

    /**
     * Analyse a history of readings.
     *
     * The readings are handed over one at a time because a JNI call cannot take a
     * struct array without the core linking against the JNI environment, which it
     * deliberately does not. The handles are released in `finally`, so none escapes.
     */
    fun analyze(readings: List<Reading>, highZone: Int = 80, lowZone: Int = 20): Stats {
        val analysis = nativeAnalysisBegin(highZone, lowZone)
        // nativeAnalysisFinish consumes the handle. Releasing it again would be a
        // double free, so the abandon path is guarded by this flag rather than
        // sitting in an unconditional finally.
        var finished = false
        try {
            for (reading in readings) {
                nativeAnalysisAdd(analysis, reading.utcMillis, reading.percent, if (reading.onAc) 1 else 0)
            }
            val handle = nativeAnalysisFinish(analysis)
            finished = true
            try {
                return Stats(
                    total = nativeStatsInt(handle, FIELD_TOTAL).toInt(),
                    average = nativeStatsInt(handle, FIELD_AVERAGE).toInt(),
                    min = nativeStatsInt(handle, FIELD_MIN).toInt(),
                    max = nativeStatsInt(handle, FIELD_MAX).toInt(),
                    aboveSeconds = nativeStatsInt(handle, FIELD_ABOVE_SECS),
                    belowSeconds = nativeStatsInt(handle, FIELD_BELOW_SECS),
                    idealSeconds = nativeStatsInt(handle, FIELD_IDEAL_SECS),
                    days = nativeStatsInt(handle, FIELD_DAYS).toInt(),
                    drainPerHour = if (nativeStatsInt(handle, FIELD_HAS_DRAIN) != 0L) {
                        nativeStatsDouble(handle, FIELD_DRAIN_PER_HOUR)
                    } else null,
                    timeToEmptySeconds = if (nativeStatsInt(handle, FIELD_HAS_TIME_TO_EMPTY) != 0L) {
                        nativeStatsInt(handle, FIELD_TIME_TO_EMPTY_SECS)
                    } else null,
                    annualWear = nativeStatsDouble(handle, FIELD_ANNUAL_WEAR),
                    daily = (0 until nativeStatsInt(handle, FIELD_DAILY_COUNT).toInt()).map { index ->
                        Daily(
                            dayIndex = nativeDailyInt(handle, index, DAY_INDEX),
                            average = nativeDailyInt(handle, index, DAY_AVERAGE).toInt(),
                            min = nativeDailyInt(handle, index, DAY_MIN).toInt(),
                            max = nativeDailyInt(handle, index, DAY_MAX).toInt(),
                            count = nativeDailyInt(handle, index, DAY_COUNT).toInt(),
                        )
                    },
                )
            } finally {
                nativeStatsFree(handle)
            }
        } finally {
            if (!finished) nativeAnalysisAbandon(analysis)
        }
    }

    /** One day of the analysis, as the core groups it. */
    data class Daily(
        /** Days since the Unix epoch, UTC. */
        val dayIndex: Long,
        val average: Int,
        val min: Int,
        val max: Int,
        val count: Int,
    )

    /** One reading, as the analysis takes it. */
    data class Reading(val utcMillis: Long, val percent: Int, val onAc: Boolean)

    private const val FIELD_TOTAL = 0
    private const val FIELD_AVERAGE = 1
    private const val FIELD_MIN = 2
    private const val FIELD_MAX = 3
    private const val FIELD_ABOVE_SECS = 4
    private const val FIELD_BELOW_SECS = 5
    private const val FIELD_IDEAL_SECS = 6
    private const val FIELD_DAYS = 7
    private const val FIELD_HAS_DRAIN = 8
    private const val FIELD_HAS_TIME_TO_EMPTY = 9
    private const val FIELD_TIME_TO_EMPTY_SECS = 10
    private const val FIELD_DRAIN_PER_HOUR = 11
    private const val FIELD_ANNUAL_WEAR = 12
    private const val FIELD_DAILY_COUNT = 13

    private const val DAY_INDEX = 0
    private const val DAY_AVERAGE = 1
    private const val DAY_MIN = 2
    private const val DAY_MAX = 3
    private const val DAY_COUNT = 4

    private external fun nativeAnalysisBegin(highZone: Int, lowZone: Int): Long
    private external fun nativeAnalysisAdd(handle: Long, utcMillis: Long, percent: Int, onAc: Int)
    private external fun nativeAnalysisFinish(handle: Long): Long
    private external fun nativeAnalysisAbandon(handle: Long)
    private external fun nativeStatsInt(handle: Long, field: Int): Long
    private external fun nativeStatsDouble(handle: Long, field: Int): Double
    private external fun nativeDailyInt(handle: Long, index: Int, field: Int): Long
    private external fun nativeStatsFree(handle: Long)

    /**
     * The percentage of original capacity still available, or null when the figures
     * cannot support an answer.
     */
    fun healthPercent(fullChargeMwh: Long, designCapacityMwh: Long): Int? =
        nativeHealthPercent(fullChargeMwh, designCapacityMwh).takeIf { it >= 0 }

    /** 0 unavailable, 1 poor, 2 fair, 3 good. */
    fun healthBand(fullChargeMwh: Long, designCapacityMwh: Long): Int =
        nativeHealthBand(fullChargeMwh, designCapacityMwh)

    /**
     * Whether the native library loaded.
     *
     * Touching any other member of this object on a build without the library throws,
     * and the throw poisons the class for the rest of the process. Asking here does
     * the same, so the check is only useful for a build that has the library and a
     * test that wants to prove it does.
     */
    fun isAvailable(): Boolean = runCatching { nativeVersion() }.isSuccess

    /** The core's version, packed as major << 16 | minor << 8 | patch. */
    fun version(): Int = nativeVersion()

    private external fun nativeEvaluateThreshold(
        batteryPercent: Int,
        readingUsable: Int,
        hasPair: Int,
        high: Int,
        low: Int,
        margin: Int,
        previous: Int,
    ): Int

    private external fun nativeValidateThresholds(high: Int, low: Int, margin: Int): Int
    private external fun nativeEvaluateAlert(band: Int, onAc: Int): Int
    private external fun nativeIsQuietAt(
        enabled: Int,
        startMinute: Int,
        endMinute: Int,
        minute: Int,
    ): Int

    private external fun nativeValidateQuietHours(enabled: Int, startMinute: Int, endMinute: Int): Int
    private external fun nativeValidatePlug(
        enabled: Int,
        high: Int,
        low: Int,
        deviceIdPresent: Int,
        hostPresent: Int,
        port: Int,
    ): Int

    private external fun nativeDecidePlug(band: Int, relay: Int, enabled: Int): Int
    private external fun nativeHealthPercent(fullChargeMwh: Long, designCapacityMwh: Long): Int
    private external fun nativeHealthBand(fullChargeMwh: Long, designCapacityMwh: Long): Int
    private external fun nativeVersion(): Int

    /**
     * Loads a private copy of the library, for a classloader that cannot share the
     * one already loaded.
     *
     * Only used when the caller told us where the file is, which is the JVM test
     * path. On a device the library lives in the APK and is loaded once.
     */
    private fun loadPrivateCopy(path: String): Boolean = runCatching {
        val source = java.io.File(path)
        if (!source.exists()) return false

        val copy = java.io.File.createTempFile("batteryguardian_core", ".so")
        copy.deleteOnExit()
        try {
            source.copyTo(copy, overwrite = true)
            System.load(copy.absolutePath)
            true
        } catch (error: Throwable) {
            // A failed load would otherwise leave the copy behind: on a device the
            // process is killed, so deleteOnExit never runs.
            copy.delete()
            throw error
        }
    }.getOrDefault(false)
}
