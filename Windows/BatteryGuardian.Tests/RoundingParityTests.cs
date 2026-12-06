using System;
using System.Collections.Generic;
using BatteryGuardian.History;
using Xunit;

namespace BatteryGuardian.Tests
{
    /// <summary>
    /// Both platforms must produce the same numbers from the same history.
    /// </summary>
    /// <remarks>
    /// Kotlin's Math.round is floor(x + 0.5); C#'s Math.Round defaults to banker's
    /// rounding. The two disagreed at every midpoint - readings of 80 and 81 averaged
    /// to 81 on Android and 80 on Windows - and no test used a midpoint, so CI could
    /// not see it.
    /// </remarks>
    public class RoundingParityTests
    {
        private readonly BatteryHistoryAnalyzer _analyzer = new();

        private static BatteryHistoryEntry Entry(DateTime utc, int percent) =>
            new(utc, percent, isOnAcPower: false);

        [Fact]
        public void AMidpointAverageRoundsHalfUpLikeKotlin()
        {
            var start = DateTime.UtcNow.AddHours(-1);
            var history = new List<BatteryHistoryEntry>
            {
                Entry(start, 80),
                Entry(start.AddMinutes(1), 81),
            };

            // 80.5 must become 81, not 80.
            Assert.Equal(81, _analyzer.Analyze(history).AveragePercent);
        }

        [Fact]
        public void AnotherMidpointRoundsUpToo()
        {
            var start = DateTime.UtcNow.AddHours(-1);
            var history = new List<BatteryHistoryEntry>
            {
                Entry(start, 70),
                Entry(start.AddMinutes(1), 71),
            };

            Assert.Equal(71, _analyzer.Analyze(history).AveragePercent);
        }

        [Fact]
        public void ANonMidpointIsUnaffected()
        {
            var start = DateTime.UtcNow.AddHours(-1);
            var history = new List<BatteryHistoryEntry>
            {
                Entry(start, 40),
                Entry(start.AddMinutes(1), 60),
            };

            Assert.Equal(50, _analyzer.Analyze(history).AveragePercent);
        }
    }
}
