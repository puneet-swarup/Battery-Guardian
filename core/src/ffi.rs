//! The C ABI the platforms call.
//!
//! Everything crossing this boundary is `#[repr(C)]` and plain numbers, so C#,
//! Kotlin and C can all bind to it without a generator. The functions are total:
//! they never panic on bad input, because a panic across the FFI boundary is
//! undefined behaviour in the caller's process.
//!
//! The header these functions match is `include/batteryguardian_core.h`.

use crate::alert::evaluate_alert;
use crate::history::{analyze, Reading};
use crate::plug::{decide, Action, PlugConfig, Relay};
use crate::quiet::QuietHours;
use crate::threshold::{evaluate_threshold, Band, ThresholdPair};

/// The band as a number: 0 unknown, 1 low, 2 in band, 3 high.
#[no_mangle]
pub extern "C" fn bg_band_of(band: u8) -> u8 {
    Band::from_u8(band).as_u8()
}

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

/// Classify a reading.
///
/// `has_pair` is 0 to mean "no pair configured"; `margin` is ignored in that case.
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

/// 0 when the pair is usable, otherwise the error code (see the header).
#[no_mangle]
pub extern "C" fn bg_validate_thresholds(high: i32, low: i32, margin: i32) -> u8 {
    match ThresholdPair::with_margin(high, low, margin).validation_error() {
        None => 0,
        Some(error) => error.as_u8(),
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

/// 0 no change, 1 turn on, 2 turn off.
#[no_mangle]
pub extern "C" fn bg_decide_plug(band: u8, relay: u8, enabled: u8) -> u8 {
    decide(Band::from_u8(band), Relay::from_u8(relay), enabled != 0).as_u8()
}

/// The statistics the platforms display, flattened.
#[repr(C)]
#[derive(Debug, Clone, Copy, Default)]
pub struct BgStats {
    pub total: u32,
    pub average: i32,
    pub min: i32,
    pub max: i32,
    pub above_secs: i64,
    pub below_secs: i64,
    pub ideal_secs: i64,
    pub days: i32,
    /// 0 when unknown.
    pub has_drain: u8,
    pub drain_per_hour: f64,
    /// 0 when unknown.
    pub has_time_to_empty: u8,
    pub time_to_empty_secs: i64,
    pub annual_wear: f64,
}

/// Analyse readings.
///
/// `readings` points at `count` [`BgReading`] values. A null pointer or a zero
/// count yields zeroed statistics rather than a panic.
///
/// # Safety
///
/// `readings` must point to `count` valid `BgReading` values, or be null.
#[no_mangle]
pub unsafe extern "C" fn bg_analyze(
    readings: *const BgReading,
    count: usize,
    high_zone: i32,
    low_zone: i32,
) -> BgStats {
    if readings.is_null() || count == 0 {
        return BgStats::default();
    }

    // SAFETY: the caller guarantees `count` valid readings behind the pointer.
    let slice = unsafe { std::slice::from_raw_parts(readings, count) };
    let owned: Vec<Reading> = slice
        .iter()
        .map(|r| Reading {
            utc_millis: r.utc_millis,
            percent: r.percent,
            on_ac: r.on_ac != 0,
        })
        .collect();

    let stats = analyze(&owned, high_zone, low_zone);

    BgStats {
        total: stats.total as u32,
        average: stats.average,
        min: stats.min,
        max: stats.max,
        above_secs: stats.above_secs,
        below_secs: stats.below_secs,
        ideal_secs: stats.ideal_secs,
        days: stats.days,
        has_drain: u8::from(stats.drain_per_hour.is_some()),
        drain_per_hour: stats.drain_per_hour.unwrap_or(0.0),
        has_time_to_empty: u8::from(stats.time_to_empty_secs.is_some()),
        time_to_empty_secs: stats.time_to_empty_secs.unwrap_or(0),
        annual_wear: stats.annual_wear,
    }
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

/// The crate version, for the About screen and for support.
#[no_mangle]
pub extern "C" fn bg_version() -> u32 {
    // Major in the top byte, minor in the next, patch in the low half. Kept as a
    // number so the boundary needs no string ownership, and written as one literal
    // so a compiler can fold it and clippy has nothing to say about it.
    // 0.1.0
    0x0000_0100
}

/// Whether a plug configuration is usable: 0 fine, otherwise the error code.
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
        Some(error) => match error {
            crate::plug::PlugConfigError::DeviceIdMissing => 1,
            crate::plug::PlugConfigError::HostMissing => 2,
            crate::plug::PlugConfigError::PortOutOfRange => 3,
            crate::plug::PlugConfigError::ThresholdsOutOfRange => 4,
            crate::plug::PlugConfigError::LowNotBelowHigh => 5,
            crate::plug::PlugConfigError::GapTooSmall => 6,
        },
    }
}

/// The action as a number, for symmetry with the other accessors.
#[no_mangle]
pub extern "C" fn bg_action_of(action: u8) -> u8 {
    match action {
        1 => Action::TurnOn.as_u8(),
        2 => Action::TurnOff.as_u8(),
        _ => Action::None.as_u8(),
    }
}

/// Runs the analysis and hands back an opaque handle.
///
/// JNI cannot return a struct, and the alternatives are worse than this one: a
/// packed return makes every caller unpack bitfields, and writing into a
/// caller-supplied buffer needs the JNI environment table in the core, which would
/// put a dependency in a library that has none.
///
/// The handle is a `*mut BgStats` the caller owns and must release with
/// [`bg_stats_free`]. The Kotlin binding does that in a `finally`, so the handle
/// never escapes into application code.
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
) -> *mut BgAnalysis {
    // The count comes from a foreign caller. `from_raw_parts` is undefined behaviour
    // for a length that cannot address memory at all, and any count beyond the real
    // allocation walks off it - so an absurd count is treated as no data rather than
    // trusted.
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

    let stats = crate::history::analyze(&owned, high_zone, low_zone);
    Box::into_raw(Box::new(BgAnalysis { stats }))
}

/// Releases a handle from [`bg_analyze_alloc`]. A null handle is ignored.
///
/// # Safety
///
/// `handle` must come from `bg_analyze_alloc` and must not be used afterwards.
#[no_mangle]
pub unsafe extern "C" fn bg_stats_free(handle: *mut BgAnalysis) {
    if handle.is_null() {
        return;
    }
    // SAFETY: the caller owns exactly one allocation per handle.
    drop(unsafe { Box::from_raw(handle) });
}

/// Which field a caller is asking for. Kept as numbers so one getter serves all.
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

/// The largest number of readings a single analysis will accept.
///
/// A day holds 1440 minutes, so a year of minute-by-minute readings is about half a
/// million. Anything beyond this is a caller bug, and accepting it would mean walking
/// memory that does not belong to us.
pub const MAX_READINGS: usize = 1_000_000;

/// An analysis result behind a handle: the totals, and the per-day rows.
///
/// The per-day rows live here rather than in `BgStats` because a `#[repr(C)]` struct
/// cannot carry a variable-length list across the boundary. Callers ask for the
/// count and then read each row.
pub struct BgAnalysis {
    stats: crate::history::Stats,
}

/// Reads one integer field from a handle. Unknown fields read as zero.
///
/// # Safety
///
/// `handle` must come from `bg_analyze_alloc` and still be alive.
#[no_mangle]
pub unsafe extern "C" fn bg_stats_get_int(handle: *const BgAnalysis, field: u8) -> i64 {
    if handle.is_null() {
        return 0;
    }
    // SAFETY: the handle is a live BgAnalysis, checked for null above.
    let analysis = unsafe { &*handle };
    let stats = &analysis.stats;
    match field {
        BG_FIELD_DAILY_COUNT => stats.daily.len() as i64,
        BG_FIELD_TOTAL => stats.total as i64,
        BG_FIELD_AVERAGE => stats.average as i64,
        BG_FIELD_MIN => stats.min as i64,
        BG_FIELD_MAX => stats.max as i64,
        BG_FIELD_ABOVE_SECS => stats.above_secs,
        BG_FIELD_BELOW_SECS => stats.below_secs,
        BG_FIELD_IDEAL_SECS => stats.ideal_secs,
        BG_FIELD_DAYS => stats.days as i64,
        // The core keeps these as options; the C struct flattens them into a flag
        // and a value. Deriving the flag here keeps one representation of truth.
        BG_FIELD_HAS_DRAIN => i64::from(stats.drain_per_hour.is_some()),
        BG_FIELD_HAS_TIME_TO_EMPTY => i64::from(stats.time_to_empty_secs.is_some()),
        BG_FIELD_TIME_TO_EMPTY_SECS => stats.time_to_empty_secs.unwrap_or(0),
        _ => 0,
    }
}

/// Reads one floating point field from a handle.
///
/// # Safety
///
/// `handle` must come from `bg_analyze_alloc` and still be alive.
#[no_mangle]
pub unsafe extern "C" fn bg_stats_get_double(handle: *const BgAnalysis, field: u8) -> f64 {
    if handle.is_null() {
        return 0.0;
    }
    // SAFETY: the handle is a live BgAnalysis, checked for null above.
    let analysis = unsafe { &*handle };
    let stats = &analysis.stats;
    match field {
        BG_FIELD_DRAIN_PER_HOUR => stats.drain_per_hour.unwrap_or(0.0),
        BG_FIELD_ANNUAL_WEAR => stats.annual_wear,
        _ => 0.0,
    }
}

/// Reads one field of one daily row. Out-of-range indexes read as zero.
///
/// # Safety
///
/// `handle` must come from `bg_analyze_alloc` and still be alive.
#[no_mangle]
pub unsafe extern "C" fn bg_daily_get_int(
    handle: *const BgAnalysis,
    index: usize,
    field: u8,
) -> i64 {
    if handle.is_null() {
        return 0;
    }
    // SAFETY: the handle is a live BgAnalysis, checked for null above.
    let analysis = unsafe { &*handle };
    let Some(day) = analysis.stats.daily.get(index) else {
        return 0;
    };
    match field {
        BG_DAY_INDEX => day.day_index,
        BG_DAY_AVERAGE => day.average as i64,
        BG_DAY_MIN => day.min as i64,
        BG_DAY_MAX => day.max as i64,
        BG_DAY_COUNT => day.count as i64,
        _ => 0,
    }
}
