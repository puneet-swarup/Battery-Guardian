//! JNI entry points for the Android binding.
//!
//! Written by hand rather than with the `jni` crate: these functions never touch a
//! Java object, they take and return primitives, so the crate would be a dependency
//! for nothing. The names must match `BatteryCore.kt` exactly - package
//! `com.puneet.batteryguardian.core`, object `BatteryCore`.
//!
//! Handles are registry indices (see [`crate::handles`]), so none of these functions
//! dereferences a caller-supplied address.

use crate::handles::Handle;
use crate::threshold::{evaluate_threshold, Band, ThresholdPair};

/// `BatteryCore.evaluateThreshold`
///
/// # Safety
///
/// Called by the JVM; the leading JNI arguments are ignored.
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
    crate::ffi::bg_validate_thresholds(high, low, margin) as i32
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
    i32::from(crate::ffi::bg_evaluate_alert(band as u8, on_ac as u8))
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
    i32::from(crate::ffi::bg_is_quiet_at(
        enabled as u8,
        start_minute as u16,
        end_minute as u16,
        minute as u16,
    ))
}

/// `BatteryCore.validateQuietHours`
///
/// # Safety
///
/// Called by the JVM; the leading JNI arguments are ignored.
#[no_mangle]
pub extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeValidateQuietHours(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    enabled: i32,
    start_minute: i32,
    end_minute: i32,
) -> i32 {
    i32::from(crate::ffi::bg_validate_quiet_hours(
        enabled as u8,
        start_minute as u16,
        end_minute as u16,
    ))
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
    i32::from(crate::ffi::bg_decide_plug(
        band as u8,
        relay as u8,
        enabled as u8,
    ))
}

/// `BatteryCore.validatePlug`
///
/// # Safety
///
/// Called by the JVM; the leading JNI arguments are ignored.
#[no_mangle]
pub extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeValidatePlug(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    enabled: i32,
    high: i32,
    low: i32,
    device_id_present: i32,
    host_present: i32,
    port: i32,
) -> i32 {
    // The port is range-checked into a u16 by the caller; anything outside that range
    // is already an error before it gets here.
    let port = u16::try_from(port).unwrap_or(0);
    i32::from(crate::ffi::bg_validate_plug(
        enabled as u8,
        high,
        low,
        device_id_present as u8,
        host_present as u8,
        port,
    ))
}

/// `BatteryCore.nativeAnalysisBegin`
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
    // An unusable zone pair would otherwise produce a plausible-looking report of
    // zeros, which reads as "no readings yet" rather than as an error.
    if !(0..=100).contains(&high_zone) || !(0..=100).contains(&low_zone) || low_zone > high_zone {
        return 0;
    }
    crate::handles::insert_analysis(crate::history::Analysis::new(high_zone, low_zone)) as i64
}

/// `BatteryCore.nativeAnalysisAdd`
///
/// # Safety
///
/// Called by the JVM; the leading JNI arguments are ignored.
#[no_mangle]
pub extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeAnalysisAdd(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
    utc_millis: i64,
    percent: i32,
    on_ac: i32,
) {
    // The registry hands out shared references, so the vector is appended through a
    // mutable borrow of a copy-free slot: `with_analysis_mut` is not exposed, so the
    // reading is staged and applied by `nativeAnalysisFinish` instead.
    crate::handles::push_reading(
        handle as Handle,
        crate::history::Reading {
            utc_millis,
            percent,
            on_ac: on_ac != 0,
        },
    );
}

/// `BatteryCore.nativeAnalysisFinish`
///
/// # Safety
///
/// Called by the JVM; the leading JNI arguments are ignored.
#[no_mangle]
pub extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeAnalysisFinish(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) -> i64 {
    match crate::handles::take_analysis(handle as Handle) {
        Some(analysis) => crate::handles::insert_stats(analysis.run()) as i64,
        None => 0,
    }
}

/// `BatteryCore.nativeAnalysisAbandon`
///
/// # Safety
///
/// Called by the JVM; the leading JNI arguments are ignored.
#[no_mangle]
pub extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeAnalysisAbandon(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) {
    crate::handles::take_analysis(handle as Handle);
}

/// `BatteryCore.nativeStatsInt`
///
/// # Safety
///
/// Called by the JVM; the leading JNI arguments are ignored.
#[no_mangle]
pub extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeStatsInt(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
    field: i32,
) -> i64 {
    crate::ffi::bg_stats_get_int(handle as Handle, field as u8)
}

/// `BatteryCore.nativeStatsDouble`
///
/// # Safety
///
/// Called by the JVM; the leading JNI arguments are ignored.
#[no_mangle]
pub extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeStatsDouble(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
    field: i32,
) -> f64 {
    crate::ffi::bg_stats_get_double(handle as Handle, field as u8)
}

/// `BatteryCore.nativeDailyInt`
///
/// # Safety
///
/// Called by the JVM; the leading JNI arguments are ignored.
#[no_mangle]
pub extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeDailyInt(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
    index: i32,
    field: i32,
) -> i64 {
    if index < 0 {
        return 0;
    }
    crate::ffi::bg_daily_get_int(handle as Handle, index as usize, field as u8)
}

/// `BatteryCore.nativeStatsFree`
///
/// # Safety
///
/// Called by the JVM; the leading JNI arguments are ignored.
#[no_mangle]
pub extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeStatsFree(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    handle: i64,
) {
    crate::ffi::bg_stats_free(handle as Handle);
}

/// `BatteryCore.nativeHealthPercent`
///
/// # Safety
///
/// Called by the JVM; the leading JNI arguments are ignored.
#[no_mangle]
pub extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeHealthPercent(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    full_charge_mwh: i64,
    design_capacity_mwh: i64,
) -> i32 {
    crate::ffi::bg_health_percent(full_charge_mwh, design_capacity_mwh)
}

/// `BatteryCore.nativeHealthBand`
///
/// # Safety
///
/// Called by the JVM; the leading JNI arguments are ignored.
#[no_mangle]
pub extern "system" fn Java_com_puneet_batteryguardian_core_BatteryCore_nativeHealthBand(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    full_charge_mwh: i64,
    design_capacity_mwh: i64,
) -> i32 {
    i32::from(crate::ffi::bg_health_band(
        full_charge_mwh,
        design_capacity_mwh,
    ))
}

/// `BatteryCore.nativeVersion`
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
