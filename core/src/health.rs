//! How much of its original capacity a battery still holds.
//!
//! This was the last rule still written twice, and the two copies already disagreed:
//! Kotlin's `roundToInt` rounds half up, C#'s `Math.Round` rounds to even, so a
//! battery at 8050 of 10000 mWh read 81% on Android and 80% on Windows. That is the
//! exact class of bug this library exists to remove.

/// The percentage of original capacity still available, or `None` when the figures
/// cannot support an answer.
///
/// `None` for a design capacity of zero or less, and for a full-charge capacity of
/// zero or less - a laptop that reports neither is not a laptop with 0% health.
pub fn health_percent(full_charge_mwh: i64, design_capacity_mwh: i64) -> Option<i32> {
    if full_charge_mwh <= 0 || design_capacity_mwh <= 0 {
        return None;
    }

    let percent = (full_charge_mwh as f64 / design_capacity_mwh as f64) * 100.0;
    let rounded = crate::round_half_away(percent) as i32;

    // A battery can report more than its design capacity when new, and a corrupt
    // reading can report anything. Neither should reach the screen as 118%.
    Some(rounded.clamp(0, 100))
}

/// Which band a health percentage falls in. The wording stays with the platform.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum HealthBand {
    Unavailable,
    Poor,
    Fair,
    Good,
}

impl HealthBand {
    pub fn as_u8(self) -> u8 {
        match self {
            HealthBand::Unavailable => 0,
            HealthBand::Poor => 1,
            HealthBand::Fair => 2,
            HealthBand::Good => 3,
        }
    }
}

/// The band for a percentage, with the boundaries the apps have always used.
pub fn health_band(percent: Option<i32>) -> HealthBand {
    match percent {
        None => HealthBand::Unavailable,
        Some(pct) if pct >= 80 => HealthBand::Good,
        Some(pct) if pct >= 60 => HealthBand::Fair,
        Some(_) => HealthBand::Poor,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_midpoint_rounds_up_on_every_platform() {
        // 8050 / 10000 is 80.5%: the figure the two platforms disagreed about.
        assert_eq!(health_percent(8050, 10000), Some(81));
    }

    #[test]
    fn a_whole_number_is_unchanged() {
        assert_eq!(health_percent(9000, 10000), Some(90));
    }

    #[test]
    fn more_than_design_capacity_is_clamped() {
        assert_eq!(health_percent(12000, 10000), Some(100));
    }

    #[test]
    fn impossible_input_reports_unavailable() {
        assert_eq!(health_percent(0, 10000), None);
        assert_eq!(health_percent(9000, 0), None);
        assert_eq!(health_percent(-5, 10000), None);
    }

    #[test]
    fn the_bands_keep_their_old_boundaries() {
        assert_eq!(health_band(Some(80)), HealthBand::Good);
        assert_eq!(health_band(Some(79)), HealthBand::Fair);
        assert_eq!(health_band(Some(60)), HealthBand::Fair);
        assert_eq!(health_band(Some(59)), HealthBand::Poor);
        assert_eq!(health_band(None), HealthBand::Unavailable);
    }
}
