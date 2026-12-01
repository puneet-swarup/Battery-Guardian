using System;
using System.Collections.Generic;
using System.Linq;
using BatteryGuardian.History;
using Xunit;

namespace BatteryGuardian.Tests
{
    /// <summary>
    /// Tests for the pure battery-history analytics. No I/O, no WPF — deterministic
    /// inputs produce deterministic statistics.
    /// </summary>
    public class BatteryHistoryAnalyzerTests
    {
        private readonly BatteryHistoryAnalyzer _analyzer = new();
        private static readonly DateTime T0 = new(2026, 1, 1, 12, 0, 0, DateTimeKind.Utc);

        private static BatteryHistoryEntry E(int minutesOffset, int percent, bool ac = false) =>
            new(T0.AddMinutes(minutesOffset), percent, ac);

        [Fact]
        public void Analyze_EmptyInput_ReturnsZeroedStats()
        {
            var stats = _analyzer.Analyze(Array.Empty<BatteryHistoryEntry>());

            Assert.Equal(0, stats.TotalEntries);
            Assert.Equal(0, stats.AveragePercent);
            Assert.Equal(TimeSpan.Zero, stats.TimeAboveHighZone);
        }

        [Fact]
        public void Analyze_NullInput_DoesNotThrow()
        {
            var stats = _analyzer.Analyze(null!);
            Assert.Equal(0, stats.TotalEntries);
        }

        [Fact]
        public void Analyze_NullEntriesAreIgnored()
        {
            var entries = new List<BatteryHistoryEntry?> { E(0, 50), null, E(10, 60) }!;

            var stats = _analyzer.Analyze(entries!);

            Assert.Equal(2, stats.TotalEntries);
        }

        [Fact]
        public void Analyze_ComputesMinMaxAndAverage()
        {
            var entries = new[] { E(0, 40), E(10, 60), E(20, 80) };

            var stats = _analyzer.Analyze(entries);

            Assert.Equal(40, stats.MinPercent);
            Assert.Equal(80, stats.MaxPercent);
            Assert.Equal(60, stats.AveragePercent);
        }

        [Fact]
        public void Analyze_EntriesOutOfOrder_AreSortedByTimestamp()
        {
            var entries = new[] { E(20, 30), E(0, 90), E(10, 60) };

            var stats = _analyzer.Analyze(entries);

            Assert.Equal(90, stats.MaxPercent);
            Assert.Equal(30, stats.MinPercent);
        }

        [Fact]
        public void Analyze_TimeAboveHighZone_IsAccumulated()
        {
            // Two consecutive readings above 80 -> 30 minutes classified as "above".
            var entries = new[] { E(0, 90), E(30, 95) };

            var stats = _analyzer.Analyze(entries, highZoneThreshold: 80, lowZoneThreshold: 20);

            Assert.Equal(TimeSpan.FromMinutes(30), stats.TimeAboveHighZone);
            Assert.Equal(TimeSpan.Zero, stats.TimeBelowLowZone);
        }

        [Fact]
        public void Analyze_TimeBelowLowZone_IsAccumulated()
        {
            var entries = new[] { E(0, 10), E(20, 5) };

            var stats = _analyzer.Analyze(entries, highZoneThreshold: 80, lowZoneThreshold: 20);

            Assert.Equal(TimeSpan.FromMinutes(20), stats.TimeBelowLowZone);
            Assert.Equal(TimeSpan.Zero, stats.TimeAboveHighZone);
        }

        [Fact]
        public void Analyze_TimeInIdealZone_IsAccumulated()
        {
            var entries = new[] { E(0, 50), E(45, 55) };

            var stats = _analyzer.Analyze(entries, highZoneThreshold: 80, lowZoneThreshold: 20);

            Assert.Equal(TimeSpan.FromMinutes(45), stats.TimeInIdealZone);
            Assert.Equal(TimeSpan.Zero, stats.TimeAboveHighZone);
            Assert.Equal(TimeSpan.Zero, stats.TimeBelowLowZone);
        }

        [Fact]
        public void Analyze_ZoneBoundaries_AreInclusiveOfIdeal()
        {
            // 80 and 20 sit exactly on the edges -> counted as ideal.
            var entries = new[] { E(0, 80), E(10, 20), E(20, 50) };

            var stats = _analyzer.Analyze(entries, highZoneThreshold: 80, lowZoneThreshold: 20);

            Assert.Equal(TimeSpan.Zero, stats.TimeAboveHighZone);
            Assert.Equal(TimeSpan.Zero, stats.TimeBelowLowZone);
            Assert.Equal(TimeSpan.FromMinutes(20), stats.TimeInIdealZone);
        }

        [Fact]
        public void Analyze_NonIncreasingTimestamp_ContributesZeroSpan()
        {
            // Same timestamp twice must not produce negative durations.
            var entries = new[] { E(0, 90), E(0, 90) };

            var stats = _analyzer.Analyze(entries);

            Assert.Equal(TimeSpan.Zero, stats.TimeAboveHighZone);
        }

        [Fact]
        public void Analyze_DaysCovered_IsAtLeastOne()
        {
            var stats = _analyzer.Analyze(new[] { E(0, 50) });
            Assert.True(stats.DaysCovered >= 1);
        }

        [Fact]
        public void Analyze_AnnualWear_IsNonNegative()
        {
            var entries = new[] { E(0, 95), E(60, 95), E(120, 95) };

            var stats = _analyzer.Analyze(entries);

            Assert.True(stats.EstimatedAnnualWearPercent >= 0);
        }

        [Fact]
        public void Analyze_MoreTimeAboveHighZone_YieldsHigherWearEstimate()
        {
            var shortAbove = _analyzer.Analyze(new[] { E(0, 95), E(30, 95) });
            var longAbove = _analyzer.Analyze(new[] { E(0, 95), E(600, 95) });

            Assert.True(longAbove.EstimatedAnnualWearPercent > shortAbove.EstimatedAnnualWearPercent);
        }

        [Fact]
        public void Analyze_CustomZoneThresholds_AreRespected()
        {
            var entries = new[] { E(0, 70), E(10, 70) };

            var strict = _analyzer.Analyze(entries, highZoneThreshold: 60, lowZoneThreshold: 20);
            var relaxed = _analyzer.Analyze(entries, highZoneThreshold: 90, lowZoneThreshold: 20);

            Assert.Equal(TimeSpan.FromMinutes(10), strict.TimeAboveHighZone);
            Assert.Equal(TimeSpan.FromMinutes(10), relaxed.TimeInIdealZone);
        }
    }

    /// <summary>
    /// The report's two new numbers: a per-day summary and a drain rate. Both are
    /// easy to get subtly wrong - a charging reading counted as drain, a sleep gap
    /// read as a fast discharge - so they are pinned here.
    /// </summary>
    public class BatteryReportStatsTests
    {
        private static BatteryHistoryEntry At(int hourOffset, int percent, bool onAc = false)
            => new(new DateTime(2026, 12, 1, 9, 0, 0, DateTimeKind.Utc).AddHours(hourOffset), percent, onAc);

        [Fact]
        public void ReadingsAreGroupedByCalendarDay()
        {
            var stats = new BatteryHistoryAnalyzer().Analyze(new[]
            {
                At(0, 80), At(2, 70), At(4, 60),        // day one
                At(24, 50), At(26, 40),                 // day two
            });

            Assert.Equal(2, stats.Days.Count);
            Assert.Equal(new DateOnly(2026, 12, 1), stats.Days[0].Date);
            Assert.Equal(70, stats.Days[0].AveragePercent);
            Assert.Equal(60, stats.Days[0].MinPercent);
            Assert.Equal(80, stats.Days[0].MaxPercent);
            Assert.Equal(3, stats.Days[0].EntryCount);
            Assert.Equal(2, stats.Days[1].EntryCount);
        }

        [Fact]
        public void DaysAreOldestFirst()
        {
            var stats = new BatteryHistoryAnalyzer().Analyze(new[]
            {
                At(24, 50), At(0, 80),
            });

            Assert.True(stats.Days[0].Date < stats.Days[1].Date);
        }

        [Fact]
        public void DrainRateIsPercentPerHourWhileOnBattery()
        {
            // 80 -> 70 over one hour, on battery.
            var stats = new BatteryHistoryAnalyzer().Analyze(new[] { At(0, 80), At(1, 70) });

            Assert.Equal(10.0, stats.DrainRatePerHour);
        }

        [Fact]
        public void ChargingReadingsAreNotADrainRate()
        {
            // Falling percentage while plugged in is not discharge - it is a
            // reading from before the charger took effect.
            var stats = new BatteryHistoryAnalyzer().Analyze(new[]
            {
                At(0, 80, onAc: true), At(1, 70, onAc: true),
            });

            Assert.Null(stats.DrainRatePerHour);
            Assert.Null(stats.EstimatedTimeToEmpty);
        }

        [Fact]
        public void ASleepGapIsNotADrainRate()
        {
            // Five hours between readings: the machine was asleep, not draining.
            var stats = new BatteryHistoryAnalyzer().Analyze(new[] { At(0, 80), At(5, 60) });

            Assert.Null(stats.DrainRatePerHour);
        }

        [Fact]
        public void RisingReadingsAreNotADrainRate()
        {
            var stats = new BatteryHistoryAnalyzer().Analyze(new[] { At(0, 60), At(1, 70) });

            Assert.Null(stats.DrainRatePerHour);
        }

        [Fact]
        public void TimeToEmptyUsesTheLowThreshold()
        {
            // 40% now, 10%/hour, low threshold 20% -> two hours.
            var stats = new BatteryHistoryAnalyzer().Analyze(
                new[] { At(0, 50), At(1, 40) }, lowZoneThreshold: 20);

            Assert.Equal(TimeSpan.FromHours(2), stats.EstimatedTimeToEmpty!.Value);
        }

        [Fact]
        public void TimeToEmptyIsNullWhenAlreadyAtOrBelowTheThreshold()
        {
            var stats = new BatteryHistoryAnalyzer().Analyze(
                new[] { At(0, 30), At(1, 20) }, lowZoneThreshold: 20);

            Assert.Null(stats.EstimatedTimeToEmpty);
        }

        [Fact]
        public void TimeToEmptyIsNullWhileCharging()
        {
            // A drain rate from earlier, but the latest reading is on mains.
            var stats = new BatteryHistoryAnalyzer().Analyze(new[]
            {
                At(0, 80), At(1, 70), At(2, 72, onAc: true),
            });

            Assert.NotNull(stats.DrainRatePerHour);
            Assert.Null(stats.EstimatedTimeToEmpty);
        }

        [Fact]
        public void AnEmptyHistoryProducesNoDaysAndNoRate()
        {
            var stats = new BatteryHistoryAnalyzer().Analyze(Array.Empty<BatteryHistoryEntry>());

            Assert.Empty(stats.Days);
            Assert.Null(stats.DrainRatePerHour);
            Assert.Null(stats.EstimatedTimeToEmpty);
        }
    }
}
