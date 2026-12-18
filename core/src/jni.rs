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
