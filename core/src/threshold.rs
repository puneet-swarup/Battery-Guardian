//! Where a battery reading sits against a pair of levels.
//!
//! This is the only place in the application that compares a percentage with a
//! threshold. Everything downstream - the alert, the relay - works from the band
//! this produces, which is why the hysteresis lives here and nowhere else.

/// How far apart the two levels must be.
///
/// A relay that switches on a one-point change chatters as the battery moves,
/// which wears the contacts and cycles the charger.
pub const MINIMUM_GAP: i32 = 5;

/// How far the battery must move back past a level before the band changes again.
pub const DEFAULT_MARGIN: i32 = 3;

/// Which side of a pair of levels a reading falls on.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Band {
    Unknown,
    Low,
    InBand,
    High,
}

impl Band {
    /// The value used across the FFI boundary.
    pub fn as_u8(self) -> u8 {
        match self {
            Band::Unknown => 0,
            Band::Low => 1,
            Band::InBand => 2,
            Band::High => 3,
        }
    }

    pub fn from_u8(value: u8) -> Band {
        match value {
            1 => Band::Low,
            2 => Band::InBand,
            3 => Band::High,
            _ => Band::Unknown,
        }
    }
}

/// Why a pair of levels cannot be used.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ValidationError {
    OutOfRange,
    LowNotBelowHigh,
    GapTooSmall,
    NegativeMargin,
}

impl ValidationError {
    /// A message for the log or a developer. The user-facing text belongs to the
    /// platform, which has its own resource files.
    pub fn as_str(self) -> &'static str {
        match self {
            ValidationError::OutOfRange => "Thresholds must be within 0-100.",
            ValidationError::LowNotBelowHigh => "Low threshold must be below high threshold.",
            ValidationError::GapTooSmall => "Thresholds must be at least 5 points apart.",
            ValidationError::NegativeMargin => "The margin cannot be negative.",
        }
    }

    pub fn as_u8(self) -> u8 {
        match self {
            ValidationError::OutOfRange => 1,
            ValidationError::LowNotBelowHigh => 2,
            ValidationError::GapTooSmall => 3,
            ValidationError::NegativeMargin => 4,
        }
    }
}

/// A pair of levels, with the rule that they must be usable together.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ThresholdPair {
    pub high: i32,
    pub low: i32,
    pub margin: i32,
}

impl ThresholdPair {
    pub fn new(high: i32, low: i32) -> Self {
        Self {
            high,
            low,
            margin: DEFAULT_MARGIN,
        }
    }

    pub fn with_margin(high: i32, low: i32, margin: i32) -> Self {
        Self { high, low, margin }
    }

    /// `None` when the pair can be used, otherwise what is wrong with it.
    pub fn validation_error(&self) -> Option<ValidationError> {
        if self.low < 0 || self.high > 100 || self.high < 0 || self.low > 100 {
            return Some(ValidationError::OutOfRange);
        }
        if self.low >= self.high {
            return Some(ValidationError::LowNotBelowHigh);
        }
        if self.high - self.low < MINIMUM_GAP {
            return Some(ValidationError::GapTooSmall);
        }
        if self.margin < 0 {
            return Some(ValidationError::NegativeMargin);
        }
        None
    }

    pub fn is_valid(&self) -> bool {
        self.validation_error().is_none()
    }

    /// The margin actually applied: clamped so a tight pair still works, it just
    /// gets less room to wobble.
    fn effective_margin(&self) -> i32 {
        let room = (self.high - self.low - 1) / 2;
        if self.margin < room {
            self.margin
        } else {
            room
        }
    }
}

impl Default for ThresholdPair {
    fn default() -> Self {
        Self::new(95, 15)
    }
}

/// What one reading means, and whether that meaning is new.
///
/// Both halves are needed. `band` is a level - "at or above the high level right
/// now" - which is what a switch wants, because a switch must be correct even if
/// it missed the moment of crossing. `changed` is an edge - "this is the reading
/// that crossed" - which is what an alert wants, because an alert fires once and
/// not every thirty seconds.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Signal {
    pub band: Band,
    pub previous: Band,
    pub changed: bool,
}

impl Signal {
    pub fn crossed_high(&self) -> bool {
        self.band == Band::High && self.changed
    }

    pub fn crossed_low(&self) -> bool {
        self.band == Band::Low && self.changed
    }

    pub fn returned_to_band(&self) -> bool {
        self.band == Band::InBand && self.changed
    }

    fn unknown(previous: Band) -> Self {
        Self {
            band: Band::Unknown,
            previous,
            changed: previous != Band::Unknown,
        }
    }
}

/// Classify one reading. `previous` is the band the caller saw last time, which
/// is what makes the change flag meaningful.
pub fn evaluate_threshold(
    battery_percent: i32,
    reading_usable: bool,
    pair: Option<ThresholdPair>,
    previous: Band,
) -> Signal {
    let pair = match pair {
        Some(pair) if pair.is_valid() => pair,
        _ => return Signal::unknown(previous),
    };

    // An unusable reading says nothing about the battery, so it must not clear a
    // band. Reporting Unknown here used to drop an active alert, which then
    // re-fired on the next good reading.
    if !reading_usable || !(0..=100).contains(&battery_percent) {
        return Signal {
            band: previous,
            previous,
            changed: false,
        };
    }

    let margin = pair.effective_margin();

    let band = match previous {
        // Leaving High can land anywhere: a jump from 96 straight to 5 is a Low
        // reading, not a vague one in between.
        Band::High => {
            if battery_percent >= pair.high - margin {
                Band::High
            } else if battery_percent <= pair.low {
                Band::Low
            } else {
                Band::InBand
            }
        }
        Band::Low => {
            if battery_percent <= pair.low + margin {
                Band::Low
            } else if battery_percent >= pair.high {
                Band::High
            } else {
                Band::InBand
            }
        }
        _ => {
            if battery_percent >= pair.high {
                Band::High
            } else if battery_percent <= pair.low {
                Band::Low
            } else {
                Band::InBand
            }
        }
    };

    Signal {
        band,
        previous,
        changed: band != previous,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_default_pair_is_usable() {
        assert!(ThresholdPair::default().is_valid());
        assert_eq!(ThresholdPair::default().validation_error(), None);
    }

    #[test]
    fn a_pair_one_point_short_of_the_gap_is_refused() {
        assert_eq!(
            ThresholdPair::new(94, 90).validation_error(),
            Some(ValidationError::GapTooSmall)
        );
        assert_eq!(
            ThresholdPair::new(95, 90).validation_error(),
            None,
            "exactly the minimum gap must be accepted"
        );
    }

    #[test]
    fn the_pair_that_silenced_the_app_is_refused() {
        // 95/93 saved cleanly on both platforms and left the app alerting on
        // nothing, forever.
        assert_eq!(
            ThresholdPair::new(95, 93).validation_error(),
            Some(ValidationError::GapTooSmall)
        );
    }

    #[test]
    fn equal_and_inverted_pairs_are_refused() {
        assert_eq!(
            ThresholdPair::new(50, 50).validation_error(),
            Some(ValidationError::LowNotBelowHigh)
        );
        assert_eq!(
            ThresholdPair::new(20, 90).validation_error(),
            Some(ValidationError::LowNotBelowHigh)
        );
    }

    #[test]
    fn out_of_range_thresholds_are_refused() {
        assert_eq!(
            ThresholdPair::new(120, 20).validation_error(),
            Some(ValidationError::OutOfRange)
        );
        assert_eq!(
            ThresholdPair::new(80, -5).validation_error(),
            Some(ValidationError::OutOfRange)
        );
    }

    #[test]
    fn a_negative_margin_is_refused() {
        assert_eq!(
            ThresholdPair::with_margin(95, 15, -1).validation_error(),
            Some(ValidationError::NegativeMargin)
        );
    }

    #[test]
    fn an_unusable_reading_keeps_the_previous_band() {
        // Reporting Unknown here used to drop an active alert, which then
        // re-fired on the next good reading.
        let signal = evaluate_threshold(50, false, Some(ThresholdPair::default()), Band::High);
        assert_eq!(signal.band, Band::High);
        assert!(!signal.changed);
    }

    #[test]
    fn a_reading_outside_zero_to_hundred_keeps_the_previous_band() {
        let signal = evaluate_threshold(200, true, Some(ThresholdPair::default()), Band::Low);
        assert_eq!(signal.band, Band::Low);
        assert!(!signal.changed);
    }

    #[test]
    fn no_pair_reports_unknown() {
        let signal = evaluate_threshold(96, true, None, Band::InBand);
        assert_eq!(signal.band, Band::Unknown);
        assert!(signal.changed);
    }

    #[test]
    fn a_tight_pair_still_gets_a_usable_margin() {
        // 95/90 leaves room for 2 after the clamp: (95 - 90 - 1) / 2.
        let pair = ThresholdPair::with_margin(95, 90, 3);
        assert_eq!(pair.effective_margin(), 2);

        let from_high = evaluate_threshold(93, true, Some(pair), Band::High);
        assert_eq!(from_high.band, Band::High, "93 is within 2 of 95");

        let lower = evaluate_threshold(92, true, Some(pair), Band::High);
        assert_eq!(lower.band, Band::InBand);
    }

    #[test]
    fn hysteresis_holds_the_band_inside_the_margin() {
        let pair = ThresholdPair::default(); // 95 / 15, margin 3
        assert_eq!(
            evaluate_threshold(93, true, Some(pair), Band::High).band,
            Band::High
        );
        assert_eq!(
            evaluate_threshold(91, true, Some(pair), Band::High).band,
            Band::InBand
        );
        assert_eq!(
            evaluate_threshold(17, true, Some(pair), Band::Low).band,
            Band::Low
        );
        assert_eq!(
            evaluate_threshold(19, true, Some(pair), Band::Low).band,
            Band::InBand
        );
    }

    #[test]
    fn a_jump_from_high_straight_to_low_is_a_low_reading() {
        let signal = evaluate_threshold(5, true, Some(ThresholdPair::default()), Band::High);
        assert_eq!(signal.band, Band::Low);
        assert!(signal.changed);
    }

    #[test]
    fn the_boundaries_themselves_belong_to_the_band() {
        let pair = ThresholdPair::default();
        assert_eq!(
            evaluate_threshold(95, true, Some(pair), Band::InBand).band,
            Band::High
        );
        assert_eq!(
            evaluate_threshold(15, true, Some(pair), Band::InBand).band,
            Band::Low
        );
        assert_eq!(
            evaluate_threshold(0, true, Some(pair), Band::InBand).band,
            Band::Low
        );
        assert_eq!(
            evaluate_threshold(100, true, Some(pair), Band::InBand).band,
            Band::High
        );
    }

    #[test]
    fn band_round_trips_through_its_number() {
        for band in [Band::Unknown, Band::Low, Band::InBand, Band::High] {
            assert_eq!(Band::from_u8(band.as_u8()), band);
        }
        assert_eq!(Band::from_u8(99), Band::Unknown);
    }
}
