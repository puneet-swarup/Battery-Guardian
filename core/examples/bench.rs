//! A plain benchmark, with no benchmark crate: `cargo run --release --example bench`.
//!
//! It exists to answer one question with a number - how long analysing a realistic
//! history takes - and to keep that number visible in CI.

use batteryguardian_core::history::{analyze, Reading};
use std::time::Instant;

fn history(count: usize) -> Vec<Reading> {
    // One reading every two minutes, walking 100 down to 20 and back, which is a
    // week of a laptop being used.
    (0..count)
        .map(|i| {
            let phase = (i % 480) as i32;
            let percent = if phase < 240 {
                100 - phase
            } else {
                20 + (phase - 240)
            };
            Reading {
                utc_millis: (i as i64) * 120_000,
                percent: percent.clamp(0, 100),
                on_ac: phase >= 240,
            }
        })
        .collect()
}

fn main() {
    for count in [100usize, 1_000, 5_000] {
        let readings = history(count);

        // One warm-up pass so the allocator and the branch predictors are settled.
        let _ = analyze(&readings, 80, 20);

        let iterations = 1_000;
        let start = Instant::now();
        let mut sink = 0i32;
        for _ in 0..iterations {
            sink = sink.wrapping_add(analyze(&readings, 80, 20).average);
        }
        let elapsed = start.elapsed();

        let per_call = elapsed.as_secs_f64() / iterations as f64;
        println!(
            "{count:>5} readings: {:>8.1} us per analysis ({:>10.0} per second) [sink {sink}]",
            per_call * 1e6,
            1.0 / per_call
        );
    }
}
