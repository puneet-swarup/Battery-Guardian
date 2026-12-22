//! JNI entry points for the Android binding.
//!
//! Written by hand rather than with the `jni` crate: these functions never touch a
//! Java object, they take and return `jint`s, so the crate would be a dependency
//! for nothing. The names must match `BatteryCore.kt` exactly - package
//! `com.puneet.batteryguardian.core`, object `BatteryCore` - and the underscores in
//! the package become `_1`.
//!
//! The signal is packed into one `jint`: band in bits 16-23, previous in 8-15,
//! changed in bit 0. Kotlin unpacks it.

use crate::alert::evaluate_alert;
use crate::plug::decide;
use crate::quiet::QuietHours;
use crate::threshold::{evaluate_threshold, Band, ThresholdPair};

/// `BatteryCore.evaluateThreshold`
///
/// # Safety
///
/// Called by the JVM; the first two arguments are the JNI environment and class,
/// which this function ignores.
#[no_mangle]
pub extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeEvaluateThreshold(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    battery_percent: i32,
    reading_usable: i32,
    has_pair: i32,
    high: i32,
    low: i32,
    margin: i32,
    previous: i32,
) -> i32 {
    let pair = if has_pair == 0 {
        None
    } else {
        Some(ThresholdPair::with_margin(high, low, margin))
    };

    let signal = evaluate_threshold(
        battery_percent,
        reading_usable != 0,
        pair,
        Band::from_u8(previous as u8),
    );

    ((signal.band.as_u8() as i32) << 16)
        | ((signal.previous.as_u8() as i32) << 8)
        | i32::from(signal.changed)
}

/// `BatteryCore.validateThresholds`
///
/// # Safety
///
/// Called by the JVM; the leading JNI arguments are ignored.
#[no_mangle]
pub extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeValidateThresholds(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    high: i32,
    low: i32,
    margin: i32,
) -> i32 {
    match ThresholdPair::with_margin(high, low, margin).validation_error() {
        None => 0,
        Some(error) => error.as_u8() as i32,
    }
}

/// `BatteryCore.evaluateAlert`
///
/// # Safety
///
/// Called by the JVM; the leading JNI arguments are ignored.
#[no_mangle]
pub extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeEvaluateAlert(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    band: i32,
    on_ac: i32,
) -> i32 {
    let state = evaluate_alert(Band::from_u8(band as u8), on_ac != 0);
    let mut flags = 0i32;
    if state.high_active {
        flags |= 1;
    }
    if state.low_active {
        flags |= 2;
    }
    flags
}

/// `BatteryCore.isQuietAt`
///
/// # Safety
///
/// Called by the JVM; the leading JNI arguments are ignored.
#[no_mangle]
pub extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeIsQuietAt(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    enabled: i32,
    start_minute: i32,
    end_minute: i32,
    minute: i32,
) -> i32 {
    let schedule = QuietHours {
        enabled: enabled != 0,
        start_minute: start_minute as u16,
        end_minute: end_minute as u16,
    };
    i32::from(schedule.is_quiet_at(minute as u16))
}

/// `BatteryCore.decidePlug`
///
/// # Safety
///
/// Called by the JVM; the leading JNI arguments are ignored.
#[no_mangle]
pub extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeDecidePlug(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    band: i32,
    relay: i32,
    enabled: i32,
) -> i32 {
    decide(
        Band::from_u8(band as u8),
        crate::plug::Relay::from_u8(relay as u8),
        enabled != 0,
    )
    .as_u8() as i32
}

/// `BatteryCore.version`
///
/// # Safety
///
/// Called by the JVM; the leading JNI arguments are ignored.
#[no_mangle]
pub extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeVersion(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
) -> i32 {
    crate::ffi::bg_version() as i32
}

/// A history analysis in progress.
///
/// JNI cannot return a struct, and reading a Java array needs the JNI environment
/// table, which would put a dependency in a library that has none. So the caller
/// builds the reading list one entry at a time with primitive arguments, which the
/// boundary handles natively, and gets back an opaque handle to the result.
///
/// The Kotlin binding wraps this so no handle escapes into application code.
struct Analysis {
    readings: Vec<crate::history::Reading>,
    high_zone: i32,
    low_zone: i32,
}

/// Starts an analysis. Returns a handle, or 0 if the zones are unusable.
///
/// # Safety
///
/// Called by the JVM; the leading JNI arguments are ignored.
#[no_mangle]
pub extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeAnalysisBegin(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    high_zone: i32,
    low_zone: i32,
) -> i64 {
    let analysis = Analysis {
        readings: Vec::new(),
        high_zone,
        low_zone,
    };
    Box::into_raw(Box::new(analysis)) as i64
}

/// Appends one reading. A zero handle is ignored.
///
/// # Safety
///
/// `handle` must come from `nativeAnalysisBegin` and still be alive.
#[no_mangle]
pub unsafe extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeAnalysisAdd(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
    utc_millis: i64,
    percent: i32,
    on_ac: i32,
) {
    if handle == 0 {
        return;
    }
    // SAFETY: the handle came from nativeAnalysisBegin and is still alive.
    let analysis = unsafe { &mut *(handle as *mut Analysis) };
    analysis.readings.push(crate::history::Reading {
        utc_millis,
        percent,
        on_ac: on_ac != 0,
    });
}

/// Runs the analysis and returns a handle to the statistics.
///
/// The analysis handle is consumed. The statistics handle must be released with
/// `nativeStatsFree`.
///
/// # Safety
///
/// `handle` must come from `nativeAnalysisBegin` and must not be used afterwards.
#[no_mangle]
pub unsafe extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeAnalysisFinish(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) -> i64 {
    if handle == 0 {
        return 0;
    }
    // SAFETY: the handle came from nativeAnalysisBegin and is consumed here.
    let analysis = unsafe { Box::from_raw(handle as *mut Analysis) };

    // Go through the same C entry point the other bindings use, so there is one
    // path from readings to statistics and not a second copy of the mapping.
    let native: Vec<crate::ffi::BgReading> = analysis
        .readings
        .iter()
        .map(|r| crate::ffi::BgReading {
            utc_millis: r.utc_millis,
            percent: r.percent,
            on_ac: u8::from(r.on_ac),
        })
        .collect();

    let stats = unsafe {
        crate::ffi::bg_analyze_alloc(
            native.as_ptr(),
            native.len(),
            analysis.high_zone,
            analysis.low_zone,
        )
    };
    stats as i64
}

/// Releases an analysis handle that was never finished.
///
/// Separate from `nativeAnalysisFinish`, which consumes the handle. Having one
/// function do both would mean the caller cannot tell whether it still owns the
/// handle, and a double free is undefined behaviour.
///
/// # Safety
///
/// `handle` must come from `nativeAnalysisBegin` and must not have been finished.
#[no_mangle]
pub unsafe extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeAnalysisAbandon(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) {
    if handle == 0 {
        return;
    }
    // SAFETY: the handle came from nativeAnalysisBegin and was never finished.
    drop(unsafe { Box::from_raw(handle as *mut Analysis) });
}

/// Reads one integer field from a statistics handle.
///
/// # Safety
///
/// `handle` must come from `nativeAnalysisFinish` and still be alive.
#[no_mangle]
pub unsafe extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeStatsInt(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
    field: i32,
) -> i64 {
    if handle == 0 {
        return 0;
    }
    // SAFETY: the handle came from nativeAnalysisFinish and is still alive.
    unsafe { crate::ffi::bg_stats_get_int(handle as *const crate::ffi::BgAnalysis, field as u8) }
}

/// Reads one floating point field from a statistics handle.
///
/// # Safety
///
/// `handle` must come from `nativeAnalysisFinish` and still be alive.
#[no_mangle]
pub unsafe extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeStatsDouble(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
    field: i32,
) -> f64 {
    if handle == 0 {
        return 0.0;
    }
    // SAFETY: the handle came from nativeAnalysisFinish and is still alive.
    unsafe { crate::ffi::bg_stats_get_double(handle as *const crate::ffi::BgAnalysis, field as u8) }
}

/// Releases a statistics handle.
///
/// # Safety
///
/// `handle` must come from `nativeAnalysisFinish` and must not be used afterwards.
#[no_mangle]
pub unsafe extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeStatsFree(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) {
    if handle == 0 {
        return;
    }
    // SAFETY: the handle came from nativeAnalysisFinish and is consumed here.
    unsafe { crate::ffi::bg_stats_free(handle as *mut crate::ffi::BgAnalysis) };
}

/// Reads one field of one daily row from a statistics handle.
///
/// # Safety
///
/// `handle` must come from `nativeAnalysisFinish` and still be alive.
#[no_mangle]
pub unsafe extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeDailyInt(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
    index: i32,
    field: i32,
) -> i64 {
    if handle == 0 || index < 0 {
        return 0;
    }
    // SAFETY: the handle came from nativeAnalysisFinish and is still alive.
    unsafe {
        crate::ffi::bg_daily_get_int(
            handle as *const crate::ffi::BgAnalysis,
            index as usize,
            field as u8,
        )
    }
}
