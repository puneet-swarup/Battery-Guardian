//! The rules Battery Guardian runs on every platform.
//!
//! This crate exists because the same rules were written twice - once in Kotlin
//! for Android, once in C# for Windows - and the two copies drifted. They rounded
//! differently (81 against 80 for the same history), they disagreed about when a
//! failed plug switch should be reported, and they counted days differently. Each
//! disagreement was a bug that reached a release.
//!
//! Everything here is a pure function over numbers. No I/O, no clock, no threads,
//! no platform types, no allocation in the hot paths. The platform supplies the
//! readings and the settings and gets back a decision; it still owns every side
//! effect - notifications, sockets, the registry, the widget.
//!
//! ```
//! use batteryguardian_core::{Band, ThresholdPair, evaluate_threshold};
//!
//! let pair = ThresholdPair::default();
//! let signal = evaluate_threshold(96, true, Some(pair), Band::InBand);
//! assert_eq!(signal.band, Band::High);
//! assert!(signal.changed);
//! ```

#![forbid(unsafe_op_in_unsafe_fn)]
#![deny(clippy::all)]

pub mod alert;
pub mod ffi;
pub mod handles;
pub mod health;
pub mod history;
#[cfg(feature = "jni")]
pub mod jni;
pub mod plug;
pub mod quiet;
pub mod threshold;

pub use alert::{evaluate_alert, AlertState};
pub use health::{health_band, health_percent, HealthBand};
pub use history::{analyze, DailyStat, Reading, Stats};
pub use plug::{decide, Action, PlugConfig, PlugConfigError, Relay};
pub use quiet::QuietHours;
pub use threshold::{evaluate_threshold, Band, Signal, ThresholdPair, ValidationError};

/// Round half away from zero, the way Kotlin's `Math.round` and the C# code now
/// both do. C#'s `Math.Round` defaults to banker's rounding, which is how the two
/// platforms came to report different averages for the same history.
#[inline]
pub fn round_half_away(value: f64) -> f64 {
    if value >= 0.0 {
        (value + 0.5).floor()
    } else {
        (value - 0.5).ceil()
    }
}

/// Round to two decimal places, half away from zero.
#[inline]
pub fn round_2(value: f64) -> f64 {
    round_half_away(value * 100.0) / 100.0
}
