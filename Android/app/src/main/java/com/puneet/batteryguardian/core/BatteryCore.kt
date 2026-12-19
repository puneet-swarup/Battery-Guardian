// Copied from core/bindings/kotlin/BatteryCore.kt - that file is the source of
// truth. Keep them identical; a mismatch is caught by the build, because the JNI
// symbol names here must match core/src/jni.rs exactly.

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
        try {
            if (explicit != null) {
                System.load(explicit)
            } else {
                System.loadLibrary("batteryguardian_core")
            }
        } catch (error: UnsatisfiedLinkError) {
            throw UnsatisfiedLinkError(
                "could not load the shared core. property=" +
                    System.getProperty("batteryguardian.core.path") +
                    " env=" + System.getenv("BATTERYGUARDIAN_CORE_PATH") +
                    " java.library.path=" + System.getProperty("java.library.path") +
                    " cause=" + error.message
            )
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

    fun decidePlug(band: Int, relay: Int, enabled: Boolean): Int =
        nativeDecidePlug(band, relay, if (enabled) 1 else 0)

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

    private external fun nativeDecidePlug(band: Int, relay: Int, enabled: Int): Int
    private external fun nativeVersion(): Int
}
