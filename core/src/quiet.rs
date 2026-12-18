//! A daily quiet-hours window in local time.
//!
//! Time is minutes since midnight rather than a date type: the rule is the same in
//! every time zone, and keeping a calendar out of the core is what lets it run on
//! three platforms without a dependency.

/// A daily window during which audible alerts are silenced.
///
/// A window may span midnight: 22:00 to 07:00 is `start > end`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct QuietHours {
    pub enabled: bool,
    pub start_minute: u16,
    pub end_minute: u16,
}

impl QuietHours {
    pub const DISABLED: QuietHours = QuietHours {
        enabled: false,
        start_minute: 0,
        end_minute: 0,
    };

    pub fn new(start_minute: u16, end_minute: u16) -> Self {
        Self {
            enabled: true,
            start_minute,
            end_minute,
        }
    }

    /// True if the window runs past midnight.
    pub fn spans_midnight(&self) -> bool {
        self.start_minute > self.end_minute
    }

    /// True if `minute_of_day` falls inside the window. A disabled schedule is
    /// never quiet.
    pub fn is_quiet_at(&self, minute_of_day: u16) -> bool {
        if !self.enabled {
            return false;
        }
        if self.spans_midnight() {
            // 22:00 -> 07:00: quiet if t >= 22:00 OR t < 07:00.
            minute_of_day >= self.start_minute || minute_of_day < self.end_minute
        } else {
            // 13:00 -> 14:30: quiet if start <= t < end.
            minute_of_day >= self.start_minute && minute_of_day < self.end_minute
        }
    }

    /// Why the window cannot be used, if it cannot.
    ///
    /// A window whose ends are equal would silence nothing in one reading of the
    /// rule and everything in another, so it is refused rather than guessed at.
    pub fn validation_error(&self) -> Option<&'static str> {
        if self.start_minute >= 24 * 60 || self.end_minute >= 24 * 60 {
            return Some("Times must be within a day.");
        }
        if self.enabled && self.start_minute == self.end_minute {
            return Some("Start and end must not be identical.");
        }
        None
    }
}

impl Default for QuietHours {
    fn default() -> Self {
        Self::DISABLED
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_disabled_schedule_is_never_quiet() {
        assert!(!QuietHours::DISABLED.is_quiet_at(0));
        assert!(!QuietHours::DISABLED.is_quiet_at(720));
    }

    #[test]
    fn a_window_across_midnight_covers_both_ends() {
        let night = QuietHours::new(22 * 60, 7 * 60);
        assert!(night.spans_midnight());
        assert!(night.is_quiet_at(22 * 60), "the start minute is inside");
        assert!(night.is_quiet_at(23 * 60));
        assert!(night.is_quiet_at(0), "midnight is inside");
        assert!(night.is_quiet_at(6 * 60 + 59));
        assert!(!night.is_quiet_at(7 * 60), "the end minute is outside");
        assert!(!night.is_quiet_at(12 * 60));
    }

    #[test]
    fn a_same_day_window_is_half_open() {
        let lunch = QuietHours::new(13 * 60, 14 * 60 + 30);
        assert!(!lunch.spans_midnight());
        assert!(lunch.is_quiet_at(13 * 60), "the start is inside");
        assert!(lunch.is_quiet_at(14 * 60 + 29));
        assert!(!lunch.is_quiet_at(14 * 60 + 30), "the end is outside");
        assert!(!lunch.is_quiet_at(12 * 60 + 59));
    }

    #[test]
    fn identical_ends_are_refused_when_enabled() {
        assert!(QuietHours::new(600, 600).validation_error().is_some());
        assert!(QuietHours::DISABLED.validation_error().is_none());
    }

    #[test]
    fn times_beyond_a_day_are_refused() {
        assert!(QuietHours::new(24 * 60, 60).validation_error().is_some());
    }
}
