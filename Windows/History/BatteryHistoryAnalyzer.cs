using System;
using System.Collections.Generic;
using System.Linq;

namespace BatteryGuardian.History
{
    /// <summary>
    /// Aggregated statistics derived from a set of battery history entries.
    /// Pure data object produced by <see cref="BatteryHistoryAnalyzer"/>.
    /// </summary>
    public sealed class BatteryHistoryStats
    {
        public int TotalEntries { get; init; }
        public int DaysCovered { get; init; }
        public int AveragePercent { get; init; }
        public int MinPercent { get; init; }
        public int MaxPercent { get; init; }

        /// <summary>Total time spent above the "high" zone threshold.</summary>
        public TimeSpan TimeAboveHighZone { get; init; }

        /// <summary>Total time spent below the "low" zone threshold.</summary>
        public TimeSpan TimeBelowLowZone { get; init; }

        /// <summary>Time spent within the ideal zone (low..high inclusive).</summary>
        public TimeSpan TimeInIdealZone { get; init; }

        /// <summary>
        /// Rough estimate of annual capacity loss caused by time spent outside the
        /// ideal zone. Heuristic, not a physical model — designed to be directionally
        /// useful, not precise.
        /// </summary>
        public double EstimatedAnnualWearPercent { get; init; }

        /// <summary>
        /// One entry per calendar day, oldest first. The report draws a strip from
        /// these; the summary above is the whole window.
        /// </summary>
        public IReadOnlyList<DailyStat> Days { get; init; } = Array.Empty<DailyStat>();

        /// <summary>
        /// Percent lost per hour while on battery, measured over the recent
        /// readings only. Null when the battery was not discharging - a laptop on
        /// mains has no drain rate, and a made-up one would be worse than none.
        /// </summary>
        public double? DrainRatePerHour { get; init; }

        /// <summary>
        /// How long until the low threshold is reached at that rate. Null when
        /// charging, when the rate is unknown, or when the battery is already low.
        /// </summary>
        public TimeSpan? EstimatedTimeToEmpty { get; init; }
    }

    /// <summary>One calendar day of readings.</summary>
    public sealed record DailyStat(
        DateOnly Date,
        int AveragePercent,
        int MinPercent,
        int MaxPercent,
        int EntryCount);

    /// <summary>
    /// Pure analytics over battery history. No I/O, no WPF, no timers — fully
    /// unit testable. Single responsibility: turn a sequence of readings into
    /// summary statistics.
    /// </summary>
    public sealed class BatteryHistoryAnalyzer
    {
        // Heuristic wear coefficients (% capacity lost per hour spent in each zone).
        // These are deliberately conservative ballpark figures based on published
        // lithium-ion degradation curves, not a physics model.
        private const double WearPerHourAboveHigh = 0.0040;
        private const double WearPerHourBelowLow = 0.0030;

        // Drain is measured over the last few hours, not the whole history: a
        // laptop that drained slowly last week says nothing about now.
        private static readonly TimeSpan DrainWindow = TimeSpan.FromHours(6);

        // Two readings further apart than this are separated by a sleep or a
        // shutdown, so the gap is not a drain and must not be counted as one.
        private static readonly TimeSpan MaxReadingGap = TimeSpan.FromMinutes(90);

        /// <summary>
        /// Analyse the given readings. Entries are sorted by timestamp internally.
        /// The zone thresholds default to the ideal-window edges (e.g. 80/20).
        /// </summary>
        public BatteryHistoryStats Analyze(
            IEnumerable<BatteryHistoryEntry> entries,
            int highZoneThreshold = 80,
            int lowZoneThreshold = 20)
        {
            var ordered = (entries ?? Enumerable.Empty<BatteryHistoryEntry>())
                .Where(e => e != null)
                .OrderBy(e => e.Utc)
                .ToList();

            if (ordered.Count == 0)
            {
                return new BatteryHistoryStats();
            }

            int min = ordered.Min(e => e.Percent);
            int max = ordered.Max(e => e.Percent);
            int avg = (int)Math.Round(ordered.Average(e => e.Percent), MidpointRounding.AwayFromZero);

            TimeSpan above = TimeSpan.Zero;
            TimeSpan below = TimeSpan.Zero;
            TimeSpan ideal = TimeSpan.Zero;

            // Each entry (except the last) contributes the duration until the next
            // reading, classified by the percentage observed at that entry.
            for (int i = 0; i < ordered.Count - 1; i++)
            {
                var current = ordered[i];
                var next = ordered[i + 1];
                var span = next.Utc - current.Utc;
                if (span < TimeSpan.Zero) span = TimeSpan.Zero;

                if (current.Percent > highZoneThreshold)
                    above += span;
                else if (current.Percent < lowZoneThreshold)
                    below += span;
                else
                    ideal += span;
            }

            // Per calendar day, oldest first. UTC is what the entries record, so
            // that is what a "day" means here - the report says so rather than
            // pretending to know the user's time zone.
            var daily = ordered
                .GroupBy(e => DateOnly.FromDateTime(e.Utc))
                .OrderBy(g => g.Key)
                .Select(g => new DailyStat(
                    g.Key,
                    (int)Math.Round(g.Average(e => e.Percent), MidpointRounding.AwayFromZero),
                    g.Min(e => e.Percent),
                    g.Max(e => e.Percent),
                    g.Count()))
                .ToList();

            // Drain rate over the last few hours of discharging readings only.
            double? drainPerHour = null;
            TimeSpan? timeToEmpty = null;

            var windowStart = ordered.Last().Utc - DrainWindow;
            var recent = ordered.Where(e => e.Utc >= windowStart).ToList();

            double drop = 0;
            double hours = 0;
            for (int i = 0; i < recent.Count - 1; i++)
            {
                var current = recent[i];
                var next = recent[i + 1];
                if (current.IsOnAcPower) continue;          // plugged in: not a drain
                if (next.Percent >= current.Percent) continue; // not falling

                var span = next.Utc - current.Utc;
                if (span <= TimeSpan.Zero || span > MaxReadingGap) continue; // a sleep gap, not a drain

                drop += current.Percent - next.Percent;
                hours += span.TotalHours;
            }

            if (hours > 0 && drop > 0)
            {
                drainPerHour = Math.Round(drop / hours, 2, MidpointRounding.AwayFromZero);

                var last = ordered.Last();
                if (!last.IsOnAcPower && drainPerHour > 0 && last.Percent > lowZoneThreshold)
                {
                    double remaining = last.Percent - lowZoneThreshold;
                    timeToEmpty = TimeSpan.FromHours(remaining / drainPerHour.Value);
                }
            }

            var days = (int)Math.Max(1, Math.Ceiling((ordered.Last().Utc - ordered.First().Utc).TotalDays));

            double wear = above.TotalHours * WearPerHourAboveHigh
                        + below.TotalHours * WearPerHourBelowLow;
            double annualWear = days > 0 ? wear * (365.0 / days) : 0.0;

            return new BatteryHistoryStats
            {
                TotalEntries = ordered.Count,
                DaysCovered = days,
                AveragePercent = avg,
                MinPercent = min,
                MaxPercent = max,
                TimeAboveHighZone = above,
                TimeBelowLowZone = below,
                TimeInIdealZone = ideal,
                EstimatedAnnualWearPercent = Math.Round(annualWear, 2, MidpointRounding.AwayFromZero),
                Days = daily,
                DrainRatePerHour = drainPerHour,
                EstimatedTimeToEmpty = timeToEmpty
            };
        }
    }
}
