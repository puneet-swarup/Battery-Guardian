//! The C ABI the platforms call.
//!
//! Everything crossing this boundary is `#[repr(C)]` and plain numbers, so C#,
//! Kotlin and C can all bind to it without a generator. The functions are total:
//! they never panic on bad input, because a panic across the FFI boundary aborts
//! the caller's process with no trace.
//!
//! Values that cannot cross by value - the analysis result - are referred to by a
//! handle. A handle is a registry index, not an address: see [`crate::handles`].
//!
//! The header these functions match is `include/batteryguardian_core.h`.

use crate::alert::evaluate_alert;
use crate::handles::Handle;
use crate::plug::{decide, Action, PlugConfig, Relay};
use crate::quiet::QuietHours;
use crate::threshold::{evaluate_threshold, Band, ThresholdPair};

/// The largest number of readings a single analysis will accept.
///
/// A day holds 1440 minutes, so a year of minute-by-minute readings is about half a
/// million. Anything beyond this is a caller bug, and accepting it would mean walking
/// memory that does not belong to us.
pub const MAX_READINGS: usize = 1_000_000;

/// A threshold signal, flattened for the boundary.
#[repr(C)]
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct BgSignal {
    /// 0 unknown, 1 low, 2 in band, 3 high.
    pub band: u8,
    pub previous: u8,
    /// 1 when the band changed on this reading.
    pub changed: u8,
}

/// One reading, as the platform passes it in.
#[repr(C)]
#[derive(Debug, Clone, Copy, Default)]
pub struct BgReading {
    /// Milliseconds since the Unix epoch, UTC.
    pub utc_millis: i64,
    pub percent: i32,
    /// 1 when the charger was plugged in.
    pub on_ac: u8,
}

/// Which field of the statistics a caller is asking for.
pub const BG_FIELD_TOTAL: u8 = 0;
pub const BG_FIELD_AVERAGE: u8 = 1;
pub const BG_FIELD_MIN: u8 = 2;
pub const BG_FIELD_MAX: u8 = 3;
pub const BG_FIELD_ABOVE_SECS: u8 = 4;
pub const BG_FIELD_BELOW_SECS: u8 = 5;
pub const BG_FIELD_IDEAL_SECS: u8 = 6;
pub const BG_FIELD_DAYS: u8 = 7;
pub const BG_FIELD_HAS_DRAIN: u8 = 8;
pub const BG_FIELD_HAS_TIME_TO_EMPTY: u8 = 9;
pub const BG_FIELD_TIME_TO_EMPTY_SECS: u8 = 10;
pub const BG_FIELD_DRAIN_PER_HOUR: u8 = 11;
pub const BG_FIELD_ANNUAL_WEAR: u8 = 12;
pub const BG_FIELD_DAILY_COUNT: u8 = 13;

/// Which field of a daily row a caller is asking for.
pub const BG_DAY_INDEX: u8 = 0;
pub const BG_DAY_AVERAGE: u8 = 1;
pub const BG_DAY_MIN: u8 = 2;
pub const BG_DAY_MAX: u8 = 3;
pub const BG_DAY_COUNT: u8 = 4;

/// 0 when the pair is usable, otherwise the error code (see the header).
#[no_mangle]
pub extern "C" fn bg_validate_thresholds(high: i32, low: i32, margin: i32) -> u8 {
    match ThresholdPair::with_margin(high, low, margin).validation_error() {
        None => 0,
        Some(error) => error.as_u8(),
    }
}

/// Classify a reading. `has_pair` is 0 to mean "no pair configured".
#[no_mangle]
pub extern "C" fn bg_evaluate_threshold(
    battery_percent: i32,
    reading_usable: u8,
    has_pair: u8,
    high: i32,
    low: i32,
    margin: i32,
    previous: u8,
) -> BgSignal {
    let pair = if has_pair == 0 {
        None
    } else {
        Some(ThresholdPair::with_margin(high, low, margin))
    };

    let signal = evaluate_threshold(
        battery_percent,
        reading_usable != 0,
        pair,
        Band::from_u8(previous),
    );

    BgSignal {
        band: signal.band.as_u8(),
        previous: signal.previous.as_u8(),
        changed: u8::from(signal.changed),
    }
}

/// Which alerts apply: bit 0 high, bit 1 low.
#[no_mangle]
pub extern "C" fn bg_evaluate_alert(band: u8, on_ac: u8) -> u8 {
    let state = evaluate_alert(Band::from_u8(band), on_ac != 0);
    let mut flags = 0u8;
    if state.high_active {
        flags |= 1;
    }
    if state.low_active {
        flags |= 2;
    }
    flags
}

/// 1 when the minute falls inside the quiet window.
#[no_mangle]
pub extern "C" fn bg_is_quiet_at(
    enabled: u8,
    start_minute: u16,
    end_minute: u16,
    minute: u16,
) -> u8 {
    let schedule = QuietHours {
        enabled: enabled != 0,
        start_minute,
        end_minute,
    };
    u8::from(schedule.is_quiet_at(minute))
}

/// Why a quiet-hours window cannot be used: 0 usable, 1 times outside a day,
/// 2 start and end identical.
#[no_mangle]
pub extern "C" fn bg_validate_quiet_hours(enabled: u8, start_minute: u16, end_minute: u16) -> u8 {
    let schedule = QuietHours {
        enabled: enabled != 0,
        start_minute,
        end_minute,
    };
    match schedule.validation_error() {
        None => 0,
        Some(message) if message.starts_with("Times") => 1,
        Some(_) => 2,
    }
}

/// 0 no change, 1 turn on, 2 turn off.
#[no_mangle]
pub extern "C" fn bg_decide_plug(band: u8, relay: u8, enabled: u8) -> u8 {
    decide(Band::from_u8(band), Relay::from_u8(relay), enabled != 0).as_u8()
}

/// Why a plug configuration cannot be used: 0 usable, 1 device id missing,
/// 2 host missing, 3 port out of range, 4 thresholds out of range,
/// 5 low not below high, 6 gap too small.
#[no_mangle]
pub extern "C" fn bg_validate_plug(
    enabled: u8,
    high: i32,
    low: i32,
    device_id_present: u8,
    host_present: u8,
    port: u16,
) -> u8 {
    let config = PlugConfig::new(enabled != 0, high, low);
    match config.validate(device_id_present != 0, host_present != 0, port) {
        None => 0,
        Some(crate::plug::PlugConfigError::DeviceIdMissing) => 1,
        Some(crate::plug::PlugConfigError::HostMissing) => 2,
        Some(crate::plug::PlugConfigError::PortOutOfRange) => 3,
        Some(crate::plug::PlugConfigError::ThresholdsOutOfRange) => 4,
        Some(crate::plug::PlugConfigError::LowNotBelowHigh) => 5,
        Some(crate::plug::PlugConfigError::GapTooSmall) => 6,
    }
}

/// Analyses readings and returns a handle to the result.
///
/// The handle must be released with [`bg_stats_free`]. It is a registry index, so a
/// stale or forged handle reads as "absent" rather than dereferencing memory the
/// core does not own.
///
/// # Safety
///
/// `readings` must point to `count` valid `BgReading` values, or be null.
#[no_mangle]
pub unsafe extern "C" fn bg_analyze_alloc(
    readings: *const BgReading,
    count: usize,
    high_zone: i32,
    low_zone: i32,
) -> Handle {
    // The count comes from a foreign caller. `from_raw_parts` is undefined behaviour
    // for a length that cannot address memory at all, and any count beyond the real
    // allocation walks off it - so an absurd count is treated as no data.
    let count = if count > MAX_READINGS { 0 } else { count };

    let owned: Vec<crate::history::Reading> = if readings.is_null() || count == 0 {
        Vec::new()
    } else {
        // SAFETY: the caller guarantees `count` valid readings behind the pointer.
        let slice = unsafe { std::slice::from_raw_parts(readings, count) };
        slice
            .iter()
            .map(|r| crate::history::Reading {
                utc_millis: r.utc_millis,
                percent: r.percent,
                on_ac: r.on_ac != 0,
            })
            .collect()
    };

    crate::handles::insert_stats(crate::history::analyze(&owned, high_zone, low_zone))
}

/// Releases a handle from [`bg_analyze_alloc`]. Freeing twice, or freeing a handle
/// that was never issued, does nothing.
#[no_mangle]
pub extern "C" fn bg_stats_free(handle: Handle) {
    crate::handles::free_stats(handle);
}

/// Reads one integer field from a handle. An absent handle or unknown field reads
/// as zero.
#[no_mangle]
pub extern "C" fn bg_stats_get_int(handle: Handle, field: u8) -> i64 {
    crate::handles::with_stats(handle, |stats| match field {
        BG_FIELD_DAILY_COUNT => stats.daily.len() as i64,
        BG_FIELD_TOTAL => stats.total as i64,
        BG_FIELD_AVERAGE => stats.average as i64,
        BG_FIELD_MIN => stats.min as i64,
        BG_FIELD_MAX => stats.max as i64,
        BG_FIELD_ABOVE_SECS => stats.above_secs,
        BG_FIELD_BELOW_SECS => stats.below_secs,
        BG_FIELD_IDEAL_SECS => stats.ideal_secs,
        BG_FIELD_DAYS => stats.days as i64,
        // The core keeps these as options; the C side flattens them into a flag and
        // a value. Deriving the flag keeps one representation of the truth.
        BG_FIELD_HAS_DRAIN => i64::from(stats.drain_per_hour.is_some()),
        BG_FIELD_HAS_TIME_TO_EMPTY => i64::from(stats.time_to_empty_secs.is_some()),
        BG_FIELD_TIME_TO_EMPTY_SECS => stats.time_to_empty_secs.unwrap_or(0),
        _ => 0,
    })
    .unwrap_or(0)
}

/// Reads one floating point field from a handle.
#[no_mangle]
pub extern "C" fn bg_stats_get_double(handle: Handle, field: u8) -> f64 {
    crate::handles::with_stats(handle, |stats| match field {
        BG_FIELD_DRAIN_PER_HOUR => stats.drain_per_hour.unwrap_or(0.0),
        BG_FIELD_ANNUAL_WEAR => stats.annual_wear,
        _ => 0.0,
    })
    .unwrap_or(0.0)
}

/// Reads one field of one daily row. Out-of-range indexes and handles read as zero.
#[no_mangle]
pub extern "C" fn bg_daily_get_int(handle: Handle, index: usize, field: u8) -> i64 {
    crate::handles::with_stats(handle, |stats| match stats.daily.get(index) {
        None => 0,
        Some(day) => match field {
            BG_DAY_INDEX => day.day_index,
            BG_DAY_AVERAGE => day.average as i64,
            BG_DAY_MIN => day.min as i64,
            BG_DAY_MAX => day.max as i64,
            BG_DAY_COUNT => day.count as i64,
            _ => 0,
        },
    })
    .unwrap_or(0)
}

/// The percentage of original capacity still available: -1 when it cannot be
/// calculated. `full_charge_mwh` and `design_capacity_mwh` are the figures the OS
/// reports.
#[no_mangle]
pub extern "C" fn bg_health_percent(full_charge_mwh: i64, design_capacity_mwh: i64) -> i32 {
    crate::health::health_percent(full_charge_mwh, design_capacity_mwh).unwrap_or(-1)
}

/// 0 unavailable, 1 poor, 2 fair, 3 good.
#[no_mangle]
pub extern "C" fn bg_health_band(full_charge_mwh: i64, design_capacity_mwh: i64) -> u8 {
    crate::health::health_band(crate::health::health_percent(
        full_charge_mwh,
        design_capacity_mwh,
    ))
    .as_u8()
}

/// Major << 16 | minor << 8 | patch, as of this build.
#[no_mangle]
pub extern "C" fn bg_version() -> u32 {
    // 0.2.0
    0x0000_0200
}

/// The action as a number, so a binding can round-trip it.
#[no_mangle]
pub extern "C" fn bg_action_of(action: u8) -> u8 {
    Action::from_u8(action).as_u8()
}
