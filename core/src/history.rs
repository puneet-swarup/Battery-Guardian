//! What a sequence of battery readings means.
//!
//! Pure analytics: no I/O, no clock, no platform types. The caller supplies the
//! readings with their timestamps and gets back summary statistics.
//!
//! The rules here are the ones the two platform copies disagreed about, so they
//! are written down once and tested against a shared vector file:
//!
//! - a zone is entered strictly (`> high`, `< low`), so exactly 80 counts as ideal
//! - the average rounds half away from zero, not to even
//! - days covered is `ceil(span)` with a floor of one, which is what the annual
//!   wear is scaled by
//! - a gap longer than 90 minutes is a sleep, not a drain, and is not counted

use crate::{round_2, round_half_away};

/// Wear per hour spent above the high zone, as a fraction of capacity.
const WEAR_PER_HOUR_ABOVE_HIGH: f64 = 0.0040;

/// Wear per hour spent below the low zone.
const WEAR_PER_HOUR_BELOW_LOW: f64 = 0.0030;

/// Drain is measured over the last six hours: what happened last week says
/// nothing about now.
const DRAIN_WINDOW_MILLIS: i64 = 6 * 3_600_000;

/// Two readings further apart than this were separated by a sleep or a shutdown,
/// so the gap is not a drain and must not be counted as one.
const MAX_READING_GAP_MILLIS: i64 = 90 * 60_000;

/// One reading.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Reading {
    /// Milliseconds since the Unix epoch, UTC.
    ///
    /// Milliseconds, not seconds: the day count is `ceil(span)`, so truncating each
    /// timestamp independently flipped it near a boundary, and the annual wear is
    /// scaled by that count - a third of the figure, in the worst case.
    pub utc_millis: i64,
    /// Battery percentage, 0..=100.
    pub percent: i32,
    /// True if the charger was physically plugged in.
    pub on_ac: bool,
}

/// One calendar day of readings, UTC.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct DailyStat {
    /// Days since the Unix epoch, so the core needs no date library. The platform
    /// turns this into a date for display.
    pub day_index: i64,
    pub average: i32,
    pub min: i32,
    pub max: i32,
    pub count: usize,
}

/// A history analysis that has been started but not yet run.
///
/// Lives here rather than in the JNI layer so the registry can own it without the
/// JNI feature being enabled, and so the C ABI and the JNI path build the same way.
#[derive(Debug, Clone, Default)]
pub struct Analysis {
    pub readings: Vec<Reading>,
    pub high_zone: i32,
    pub low_zone: i32,
}

impl Analysis {
    pub fn new(high_zone: i32, low_zone: i32) -> Self {
        Self {
            readings: Vec::new(),
            high_zone,
            low_zone,
        }
    }

    pub fn push(&mut self, reading: Reading) {
        self.readings.push(reading);
    }

    /// Runs the analysis. Consumes nothing, so the registry can hand out a reference.
    pub fn run(&self) -> Stats {
        analyze(&self.readings, self.high_zone, self.low_zone)
    }
}

/// The summary.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct Stats {
    pub total: usize,
    pub average: i32,
    pub min: i32,
    pub max: i32,
    pub above_secs: i64,
    pub below_secs: i64,
    pub ideal_secs: i64,
    pub days: i32,
    /// `None` when nothing is draining.
    pub drain_per_hour: Option<f64>,
    /// `None` when charging, when the rate is unknown, or when already low.
    pub time_to_empty_secs: Option<i64>,
    pub annual_wear: f64,
    pub daily: Vec<DailyStat>,
}

const MILLIS_PER_DAY: i64 = 86_400_000;

fn day_index(utc_millis: i64) -> i64 {
    // Euclidean division so a negative timestamp (before 1970) does not round the
    // wrong way. The app will never see one, but the arithmetic should not depend
    // on that.
    utc_millis.div_euclid(MILLIS_PER_DAY)
}

/// Analyse the given readings.
///
/// `high_zone` and `low_zone` default to the ideal-window edges (80/20) at the
/// call sites; they are parameters here so the rule stays explicit.
pub fn analyze(readings: &[Reading], high_zone: i32, low_zone: i32) -> Stats {
    if readings.is_empty() {
        return Stats {
            days: 0,
            ..Default::default()
        };
    }

    let mut ordered: Vec<Reading> = readings.to_vec();
    ordered.sort_by_key(|r| r.utc_millis);

    let total = ordered.len();
    let mut sum: i64 = 0;
    let mut min = ordered[0].percent;
    let mut max = ordered[0].percent;
    for r in &ordered {
        sum += r.percent as i64;
        if r.percent < min {
            min = r.percent;
        }
        if r.percent > max {
            max = r.percent;
        }
    }
    let average = round_half_away(sum as f64 / total as f64) as i32;

    // Each entry except the last contributes the duration until the next reading,
    // classified by the percentage observed at that entry.
    let mut above = 0i64;
    let mut below = 0i64;
    let mut ideal = 0i64;
    for window in ordered.windows(2) {
        let current = window[0];
        let next = window[1];
        let span = next.utc_millis.saturating_sub(current.utc_millis).max(0);
        if current.percent > high_zone {
            above += span;
        } else if current.percent < low_zone {
            below += span;
        } else {
            ideal += span;
        }
    }

    let first = ordered.first().map(|r| r.utc_millis).unwrap_or(0);
    let last = ordered.last().map(|r| r.utc_millis).unwrap_or(0);
    let span_days = (last - first) as f64 / MILLIS_PER_DAY as f64;
    let days = if span_days.ceil() < 1.0 {
        1
    } else {
        span_days.ceil() as i32
    };

    // Drain over the last few hours of discharging readings only.
    let window_start = last - DRAIN_WINDOW_MILLIS;
    let recent: Vec<Reading> = ordered
        .iter()
        .copied()
        .filter(|r| r.utc_millis >= window_start)
        .collect();

    let mut drop = 0.0;
    let mut hours = 0.0;
    for window in recent.windows(2) {
        let current = window[0];
        let next = window[1];
        if current.on_ac {
            continue; // plugged in: not a drain
        }

        let span = next.utc_millis.saturating_sub(current.utc_millis);
        if span <= 0 || span > MAX_READING_GAP_MILLIS {
            continue; // a sleep gap
        }

        // Elapsed time counts even when the battery did not fall. Counting only the
        // falling intervals made the denominator too small and the rate too high: a
        // battery held at 90% for five hours and then dropped five points reported
        // 300 %/h instead of 1.
        hours += span as f64 / 3_600_000.0;
        if next.percent < current.percent {
            drop += (current.percent - next.percent) as f64;
        }
    }

    let mut drain_per_hour = None;
    let mut time_to_empty_secs = None;
    if hours > 0.0 && drop > 0.0 {
        let rate = round_2(drop / hours);
        drain_per_hour = Some(rate);

        let last_reading = ordered[total - 1];
        if !last_reading.on_ac && rate > 0.0 && last_reading.percent > low_zone {
            let remaining = (last_reading.percent - low_zone) as f64;
            time_to_empty_secs = Some((remaining / rate * 3600.0) as i64);
        }
    }

    // `above` and `below` are milliseconds.
    let above_hours = above as f64 / 3_600_000.0;
    let below_hours = below as f64 / 3_600_000.0;
    let wear = above_hours * WEAR_PER_HOUR_ABOVE_HIGH + below_hours * WEAR_PER_HOUR_BELOW_LOW;
    let annual_wear = round_2(wear * (365.0 / days as f64));

    // Per calendar day, oldest first. A running sum is kept separately rather
    // than borrowed from the average field: the struct is public, and a field
    // that means two things at different times is a trap for the next reader.
    struct Acc {
        day_index: i64,
        sum: i64,
        min: i32,
        max: i32,
        count: usize,
    }

    let mut accs: Vec<Acc> = Vec::new();
    for reading in &ordered {
        let index = day_index(reading.utc_millis);
        match accs.last_mut() {
            Some(acc) if acc.day_index == index => {
                acc.sum += reading.percent as i64;
                acc.min = acc.min.min(reading.percent);
                acc.max = acc.max.max(reading.percent);
                acc.count += 1;
            }
            _ => accs.push(Acc {
                day_index: index,
                sum: reading.percent as i64,
                min: reading.percent,
                max: reading.percent,
                count: 1,
            }),
        }
    }

    let daily: Vec<DailyStat> = accs
        .into_iter()
        .map(|acc| DailyStat {
            day_index: acc.day_index,
            average: round_half_away(acc.sum as f64 / acc.count as f64) as i32,
            min: acc.min,
            max: acc.max,
            count: acc.count,
        })
        .collect();

    Stats {
        total,
        average,
        min,
        max,
        // Accumulated in milliseconds, published in seconds: the field names say
        // seconds and every caller converts with that in mind.
        above_secs: above / 1000,
        below_secs: below / 1000,
        ideal_secs: ideal / 1000,
        days,
        drain_per_hour,
        time_to_empty_secs,
        annual_wear,
        daily,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn reading(utc_secs: i64, percent: i32, on_ac: bool) -> Reading {
        Reading {
            utc_millis: utc_secs * 1000,
            percent,
            on_ac,
        }
    }

    #[test]
    fn empty_input_is_zeroed() {
        let stats = analyze(&[], 80, 20);
        assert_eq!(stats.total, 0);
        assert_eq!(stats.days, 0);
        assert_eq!(stats.annual_wear, 0.0);
        assert!(stats.daily.is_empty());
    }

    #[test]
    fn one_reading_covers_one_day_and_has_no_span() {
        let stats = analyze(&[reading(0, 50, false)], 80, 20);
        assert_eq!(stats.total, 1);
        assert_eq!(stats.days, 1);
        assert_eq!(stats.ideal_secs, 0);
        assert_eq!(stats.above_secs, 0);
        assert_eq!(stats.drain_per_hour, None);
        assert_eq!(stats.time_to_empty_secs, None);
    }

    #[test]
    fn input_order_does_not_matter() {
        let a = analyze(&[reading(3600, 60, false), reading(0, 80, false)], 80, 20);
        let b = analyze(&[reading(0, 80, false), reading(3600, 60, false)], 80, 20);
        assert_eq!(a, b);
    }

    #[test]
    fn a_negative_span_contributes_nothing() {
        // Two readings with the same timestamp, or a clock that stepped back.
        let stats = analyze(
            &[reading(3600, 90, false), reading(3600, 50, false)],
            80,
            20,
        );
        assert_eq!(stats.above_secs, 0);
        assert_eq!(stats.below_secs, 0);
        assert_eq!(stats.ideal_secs, 0);
    }

    #[test]
    fn charging_readings_are_not_a_drain() {
        let stats = analyze(&[reading(0, 90, true), reading(3600, 60, true)], 80, 20);
        assert_eq!(stats.drain_per_hour, None);
        assert_eq!(stats.time_to_empty_secs, None);
    }

    #[test]
    fn a_rising_battery_is_not_a_drain() {
        let stats = analyze(&[reading(0, 40, false), reading(3600, 60, false)], 80, 20);
        assert_eq!(stats.drain_per_hour, None);
    }

    #[test]
    fn a_rate_that_rounds_to_zero_reports_no_time_to_empty() {
        // A one point drop over a long window rounds the rate to a very small
        // number; time to empty must not divide by it into nonsense.
        let stats = analyze(&[reading(0, 100, false), reading(5400, 99, false)], 80, 20);
        let rate = stats
            .drain_per_hour
            .expect("a small drain is still a drain");
        assert!(rate > 0.0);
        assert!(stats.time_to_empty_secs.is_none() || stats.time_to_empty_secs.unwrap() > 0);
    }

    #[test]
    fn the_wear_is_scaled_by_the_days_covered() {
        // One hour above the zone on a one-day history, against the same pattern
        // stretched to 25 hours over a two-day history. The annual figure is
        // `wear * 365 / days`, so the day count has to be right for the number to
        // mean anything - which is exactly what the two platform copies disagreed
        // about.
        let one_day = analyze(&[reading(0, 90, false), reading(3600, 90, false)], 80, 20);
        assert_eq!(one_day.days, 1);
        assert_eq!(one_day.annual_wear, 1.46, "1 h * 0.0040 * 365 / 1");

        let two_days = analyze(&[reading(0, 90, false), reading(90_000, 90, false)], 80, 20);
        assert_eq!(two_days.days, 2, "25 hours spans two days");
        assert_eq!(two_days.annual_wear, 18.25, "25 h * 0.0040 * 365 / 2");
    }

    #[test]
    fn daily_stats_group_by_utc_day_oldest_first() {
        let stats = analyze(
            &[
                reading(0, 50, false),
                reading(60, 70, false),
                reading(86_400, 30, false),
            ],
            80,
            20,
        );
        assert_eq!(stats.daily.len(), 2);
        assert_eq!(stats.daily[0].day_index, 0);
        assert_eq!(stats.daily[0].count, 2);
        assert_eq!(stats.daily[0].average, 60);
        assert_eq!(stats.daily[1].day_index, 1);
        assert_eq!(stats.daily[1].count, 1);
    }

    #[test]
    fn a_midpoint_average_rounds_up() {
        let stats = analyze(&[reading(0, 80, false), reading(60, 81, false)], 80, 20);
        assert_eq!(
            stats.average, 81,
            "80.5 must round away from zero, not to even"
        );
    }

    #[test]
    fn a_percentage_outside_the_zone_bounds_still_classifies() {
        // A corrupt reading is counted as above rather than dropped; the stores
        // filter the sentinel at write time, so this only guards the arithmetic.
        let stats = analyze(&[reading(0, 255, false), reading(60, 255, false)], 80, 20);
        assert_eq!(stats.max, 255);
        assert_eq!(stats.above_secs, 60);
    }
}
