//! The shared rule vectors.
//!
//! `vectors/core_vectors.json` is the single source of truth for what the rules
//! do. The Kotlin and C# suites read the same file through their own bindings, so a
//! platform that drifts from the core fails here or there rather than in a release.

use batteryguardian_core::history::{analyze, Reading};
use batteryguardian_core::plug::{decide, Action, Relay};
use batteryguardian_core::quiet::QuietHours;
use batteryguardian_core::threshold::{evaluate_threshold, Band, ThresholdPair};
use batteryguardian_core::{evaluate_alert, AlertState};
use serde_json::Value;

fn vectors() -> Value {
    let raw = include_str!("../vectors/core_vectors.json");
    serde_json::from_str(raw).expect("the vector file must be valid JSON")
}

fn band_of(value: &str) -> Band {
    match value {
        "Low" => Band::Low,
        "InBand" => Band::InBand,
        "High" => Band::High,
        _ => Band::Unknown,
    }
}

fn band_name(band: Band) -> &'static str {
    match band {
        Band::Unknown => "Unknown",
        Band::Low => "Low",
        Band::InBand => "InBand",
        Band::High => "High",
    }
}

#[test]
fn threshold_vectors() {
    let root = vectors();
    let cases = root["threshold"].as_array().expect("threshold cases");
    assert!(!cases.is_empty());

    for case in cases {
        let percent = case["percent"].as_i64().unwrap() as i32;
        let usable = case["usable"].as_bool().unwrap();
        let pair = ThresholdPair::with_margin(
            case["high"].as_i64().unwrap() as i32,
            case["low"].as_i64().unwrap() as i32,
            case["margin"].as_i64().unwrap() as i32,
        );
        let previous = band_of(case["previous"].as_str().unwrap());

        let signal = evaluate_threshold(percent, usable, Some(pair), previous);

        assert_eq!(
            band_name(signal.band),
            case["band"].as_str().unwrap(),
            "band for {case:?}"
        );
        assert_eq!(
            signal.changed,
            case["changed"].as_bool().unwrap(),
            "changed for {case:?}"
        );
    }
}

#[test]
fn alert_vectors() {
    let root = vectors();
    for case in root["alert"].as_array().expect("alert cases") {
        let band = band_of(case["band"].as_str().unwrap());
        let on_ac = case["on_ac"].as_bool().unwrap();
        let state: AlertState = evaluate_alert(band, on_ac);

        assert_eq!(
            state.high_active,
            case["high"].as_bool().unwrap(),
            "{case:?}"
        );
        assert_eq!(state.low_active, case["low"].as_bool().unwrap(), "{case:?}");
    }
}

#[test]
fn quiet_hour_vectors() {
    let root = vectors();
    for case in root["quiet"].as_array().expect("quiet cases") {
        let schedule = QuietHours {
            enabled: case["enabled"].as_bool().unwrap(),
            start_minute: case["start"].as_u64().unwrap() as u16,
            end_minute: case["end"].as_u64().unwrap() as u16,
        };
        let minute = case["minute"].as_u64().unwrap() as u16;

        assert_eq!(
            schedule.is_quiet_at(minute),
            case["quiet"].as_bool().unwrap(),
            "{case:?}"
        );
    }
}

#[test]
fn plug_vectors() {
    let root = vectors();
    for case in root["plug"].as_array().expect("plug cases") {
        let band = band_of(case["band"].as_str().unwrap());
        let relay = match case["relay"].as_str().unwrap() {
            "On" => Relay::On,
            "Off" => Relay::Off,
            _ => Relay::Unknown,
        };
        let enabled = case["enabled"].as_bool().unwrap();

        let expected = match case["action"].as_str().unwrap() {
            "TurnOn" => Action::TurnOn,
            "TurnOff" => Action::TurnOff,
            _ => Action::None,
        };

        assert_eq!(decide(band, relay, enabled), expected, "{case:?}");
    }
}

#[test]
fn history_vectors() {
    let root = vectors();
    for case in root["history"].as_array().expect("history cases") {
        let high_zone = case["high_zone"].as_i64().unwrap() as i32;
        let low_zone = case["low_zone"].as_i64().unwrap() as i32;

        let readings: Vec<Reading> = case["readings"]
            .as_array()
            .unwrap()
            .iter()
            .map(|row| {
                let row = row.as_array().unwrap();
                Reading {
                    utc_millis: row[0].as_i64().unwrap(),
                    percent: row[1].as_i64().unwrap() as i32,
                    on_ac: row[2].as_bool().unwrap(),
                }
            })
            .collect();

        let stats = analyze(&readings, high_zone, low_zone);
        let expect = &case["expect"];
        let name = case["name"].as_str().unwrap_or("unnamed");

        assert_eq!(
            stats.total,
            expect["total"].as_u64().unwrap() as usize,
            "{name}: total"
        );
        assert_eq!(
            stats.average,
            expect["average"].as_i64().unwrap() as i32,
            "{name}: average"
        );
        assert_eq!(
            stats.min,
            expect["min"].as_i64().unwrap() as i32,
            "{name}: min"
        );
        assert_eq!(
            stats.max,
            expect["max"].as_i64().unwrap() as i32,
            "{name}: max"
        );
        assert_eq!(
            stats.above_secs,
            expect["above_secs"].as_i64().unwrap(),
            "{name}: above"
        );
        assert_eq!(
            stats.below_secs,
            expect["below_secs"].as_i64().unwrap(),
            "{name}: below"
        );
        assert_eq!(
            stats.ideal_secs,
            expect["ideal_secs"].as_i64().unwrap(),
            "{name}: ideal"
        );
        assert_eq!(
            stats.days,
            expect["days"].as_i64().unwrap() as i32,
            "{name}: days"
        );

        match expect["drain_per_hour"].as_f64() {
            None => assert!(
                stats.drain_per_hour.is_none(),
                "{name}: drain should be unknown"
            ),
            Some(want) => {
                let got = stats.drain_per_hour.expect("drain should be known");
                assert!((got - want).abs() < 1e-9, "{name}: drain {got} != {want}");
            }
        }

        match expect["time_to_empty_secs"].as_i64() {
            None => assert!(
                stats.time_to_empty_secs.is_none(),
                "{name}: time to empty should be unknown"
            ),
            Some(want) => assert_eq!(
                stats.time_to_empty_secs,
                Some(want),
                "{name}: time to empty"
            ),
        }

        let want_wear = expect["annual_wear"].as_f64().unwrap();
        assert!(
            (stats.annual_wear - want_wear).abs() < 1e-9,
            "{name}: annual wear {} != {want_wear}",
            stats.annual_wear
        );
    }
}

#[test]
fn the_handle_api_returns_the_same_numbers() {
    // The JNI path builds the readings one at a time and reads the result through a
    // handle, so it is a different route to the same answer. If it drifted, Android
    // would show different figures from Windows for the same history.
    let readings = [
        Reading {
            utc_millis: 0,
            percent: 80,
            on_ac: false,
        },
        Reading {
            utc_millis: 3_600_000,
            percent: 60,
            on_ac: false,
        },
    ];

    let direct = analyze(&readings, 80, 20);

    let native: Vec<batteryguardian_core::ffi::BgReading> = readings
        .iter()
        .map(|r| batteryguardian_core::ffi::BgReading {
            utc_millis: r.utc_millis,
            percent: r.percent,
            on_ac: u8::from(r.on_ac),
        })
        .collect();

    let handle = unsafe {
        batteryguardian_core::ffi::bg_analyze_alloc(native.as_ptr(), native.len(), 80, 20)
    };
    assert_ne!(handle, 0);

    assert_eq!(
        batteryguardian_core::ffi::bg_stats_get_int(handle, 1),
        direct.average as i64
    );
    assert_eq!(
        batteryguardian_core::ffi::bg_stats_get_int(handle, 4),
        direct.above_secs
    );
    assert_eq!(
        batteryguardian_core::ffi::bg_stats_get_double(handle, 12),
        direct.annual_wear
    );
    assert_eq!(batteryguardian_core::ffi::bg_stats_get_int(handle, 13), 1);

    batteryguardian_core::ffi::bg_stats_free(handle);
}

#[test]
fn a_stale_or_forged_handle_reads_as_absent() {
    // The old design handed the caller a raw pointer: a second free dropped the same
    // memory twice, and a handle of the wrong type was reinterpreted as the other
    // one. A handle is a registry index now, so none of that can happen.
    let handle =
        unsafe { batteryguardian_core::ffi::bg_analyze_alloc(std::ptr::null(), 0, 80, 20) };
    assert_ne!(handle, 0);

    batteryguardian_core::ffi::bg_stats_free(handle);

    // Freed: reads as zero rather than as freed memory.
    assert_eq!(batteryguardian_core::ffi::bg_stats_get_int(handle, 0), 0);
    // Freed twice: a no-op, not a second drop.
    batteryguardian_core::ffi::bg_stats_free(handle);
    // Never issued: also a no-op.
    batteryguardian_core::ffi::bg_stats_free(u64::MAX);
    assert_eq!(
        batteryguardian_core::ffi::bg_stats_get_double(u64::MAX, 12),
        0.0
    );
}

#[test]
fn an_absurd_reading_count_is_treated_as_no_data() {
    // `from_raw_parts` with a length that cannot address memory is undefined
    // behaviour, and any count beyond the real allocation walks off it.
    let one = [batteryguardian_core::ffi::BgReading {
        utc_millis: 0,
        percent: 50,
        on_ac: 0,
    }];

    let handle =
        unsafe { batteryguardian_core::ffi::bg_analyze_alloc(one.as_ptr(), usize::MAX, 80, 20) };
    assert_ne!(handle, 0);
    assert_eq!(batteryguardian_core::ffi::bg_stats_get_int(handle, 0), 0);
    batteryguardian_core::ffi::bg_stats_free(handle);
}
