using System;
using BatteryGuardian.Core;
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
    /// Turns a sequence of readings into summary statistics.
    ///
    /// The arithmetic is not here: it is the shared core's, the same code Android
    /// runs, which is why the two platforms can no longer disagree about rounding or
    /// about how many days a history covers.
    /// </summary>
    public sealed class BatteryHistoryAnalyzer
    {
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

            if (ordered.Count == 0) return new BatteryHistoryStats();

            // The arithmetic is the shared core's, the same code Android runs. This
            // method maps our types to it and back; it computes nothing.
            var readings = ordered
                .Select(e => new Reading(
                    new DateTimeOffset(DateTime.SpecifyKind(e.Utc, DateTimeKind.Utc)).ToUnixTimeMilliseconds(),
                    e.Percent,
                    e.IsOnAcPower))
                .ToArray();

            var stats = BatteryCore.Analyze(readings, highZoneThreshold, lowZoneThreshold);

            return new BatteryHistoryStats
            {
                TotalEntries = stats.Total,
                DaysCovered = stats.DaysCovered,
                AveragePercent = stats.Average,
                MinPercent = stats.Min,
                MaxPercent = stats.Max,
                TimeAboveHighZone = TimeSpan.FromSeconds(stats.AboveSeconds),
                TimeBelowLowZone = TimeSpan.FromSeconds(stats.BelowSeconds),
                TimeInIdealZone = TimeSpan.FromSeconds(stats.IdealSeconds),
                EstimatedAnnualWearPercent = stats.AnnualWear,
                Days = stats.Days
                    .Select(d => new DailyStat(
                        DateOnly.FromDateTime(DateTime.UnixEpoch.AddDays(d.DayIndex)),
                        d.Average,
                        d.Min,
                        d.Max,
                        d.Count))
                    .ToList(),
                DrainRatePerHour = stats.DrainPerHour,
                EstimatedTimeToEmpty = stats.TimeToEmptySeconds is long seconds
                    ? TimeSpan.FromSeconds(seconds)
                    : null,
            };
        }
    }
}
