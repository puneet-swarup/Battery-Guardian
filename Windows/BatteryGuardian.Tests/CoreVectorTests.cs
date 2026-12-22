using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.Json;
using BatteryGuardian.Core;
using BatteryGuardian.History;
using BatteryGuardian.QuietHours;
using BatteryGuardian.Signals;
using BatteryGuardian.SmartPlug;
using Action = BatteryGuardian.SmartPlug.SmartPlugDecision.Action;
using Xunit;

namespace BatteryGuardian.Tests
{
    /// <summary>
    /// The shared rule vectors, run through the C# binding.
    /// </summary>
    /// <remarks>
    /// <c>core/vectors/core_vectors.json</c> is the single description of what the
    /// rules do. The Rust suite reads it and so does this, so a binding that maps a
    /// field, an enum or a unit wrongly fails here rather than in a release. Until
    /// this test existed the file had one consumer and could not catch a platform
    /// drifting.
    /// </remarks>
    public class CoreVectorTests
    {
        private static JsonElement Vectors()
        {
            var directory = new DirectoryInfo(AppContext.BaseDirectory);
            while (directory != null &&
                   !File.Exists(Path.Combine(directory.FullName, "core", "vectors", "core_vectors.json")))
            {
                directory = directory.Parent;
            }

            if (directory == null)
            {
                throw new InvalidOperationException(
                    "core/vectors/core_vectors.json not found; the vectors are the point of this test");
            }

            var path = Path.Combine(directory.FullName, "core", "vectors", "core_vectors.json");
            return JsonDocument.Parse(File.ReadAllText(path)).RootElement;
        }

        private static BatteryBand Band(string name) => name switch
        {
            "Low" => BatteryBand.Low,
            "InBand" => BatteryBand.InBand,
            "High" => BatteryBand.High,
            _ => BatteryBand.Unknown,
        };

        private static RelayState Relay(string name) => name switch
        {
            "On" => RelayState.On,
            "Off" => RelayState.Off,
            _ => RelayState.Unknown,
        };

        [Fact]
        public void TheLibraryIsTheOneThisBindingExpects()
        {
            // A handshake: the C# here indexes fields the Rust defines, so a library
            // built from a different revision would answer plausibly and wrongly.
            Assert.Equal(0x0200u, BatteryCore.Version());
        }

        [Fact]
        public void ThresholdVectors()
        {
            var cases = Vectors().GetProperty("threshold");
            Assert.True(cases.GetArrayLength() > 0);

            foreach (var testCase in cases.EnumerateArray())
            {
                var pair = new ThresholdPair(
                    testCase.GetProperty("high").GetInt32(),
                    testCase.GetProperty("low").GetInt32(),
                    testCase.GetProperty("margin").GetInt32());

                var signal = ThresholdMonitor.Evaluate(
                    testCase.GetProperty("percent").GetInt32(),
                    testCase.GetProperty("usable").GetBoolean(),
                    pair,
                    Band(testCase.GetProperty("previous").GetString()!));

                Assert.Equal(Band(testCase.GetProperty("band").GetString()!), signal.Band);
                Assert.Equal(testCase.GetProperty("changed").GetBoolean(), signal.Changed);
            }
        }

        [Fact]
        public void AlertVectors()
        {
            var evaluator = new BatteryAlertEvaluator();

            foreach (var testCase in Vectors().GetProperty("alert").EnumerateArray())
            {
                var state = evaluator.Evaluate(
                    50,
                    Band(testCase.GetProperty("band").GetString()!),
                    testCase.GetProperty("on_ac").GetBoolean());

                Assert.Equal(testCase.GetProperty("high").GetBoolean(), state.HighAlertShouldBeActive);
                Assert.Equal(testCase.GetProperty("low").GetBoolean(), state.LowAlertShouldBeActive);
            }
        }

        [Fact]
        public void QuietHourVectors()
        {
            foreach (var testCase in Vectors().GetProperty("quiet").EnumerateArray())
            {
                var schedule = new QuietHoursSchedule(
                    testCase.GetProperty("enabled").GetBoolean(),
                    TimeSpan.FromMinutes(testCase.GetProperty("start").GetInt32()),
                    TimeSpan.FromMinutes(testCase.GetProperty("end").GetInt32()));

                var minute = testCase.GetProperty("minute").GetInt32();
                Assert.Equal(
                    testCase.GetProperty("quiet").GetBoolean(),
                    schedule.IsQuietAt(TimeSpan.FromMinutes(minute)));
            }
        }

        [Fact]
        public void PlugVectors()
        {
            foreach (var testCase in Vectors().GetProperty("plug").EnumerateArray())
            {
                // The plug vectors decide from the band, the relay and the enabled
                // flag alone, so the connection fields are empty on purpose.
                var config = new SmartPlugConfig(
                    testCase.GetProperty("enabled").GetBoolean(),
                    95, 15, "", "", 6668, 1, 35);

                var decision = SmartPlugDecision.Evaluate(
                    Band(testCase.GetProperty("band").GetString()!),
                    Relay(testCase.GetProperty("relay").GetString()!),
                    config);

                var expected = testCase.GetProperty("action").GetString() switch
                {
                    "TurnOn" => Action.TurnOn,
                    "TurnOff" => Action.TurnOff,
                    _ => Action.None,
                };

                Assert.Equal(expected, decision.Action);
            }
        }

        [Fact]
        public void HistoryVectors()
        {
            var analyzer = new BatteryHistoryAnalyzer();

            foreach (var testCase in Vectors().GetProperty("history").EnumerateArray())
            {
                var readings = new List<BatteryHistoryEntry>();
                foreach (var row in testCase.GetProperty("readings").EnumerateArray())
                {
                    var values = row.EnumerateArray().ToArray();
                    readings.Add(new BatteryHistoryEntry(
                        DateTimeOffset.FromUnixTimeMilliseconds(values[0].GetInt64()).UtcDateTime,
                        values[1].GetInt32(),
                        values[2].GetBoolean()));
                }

                var stats = analyzer.Analyze(
                    readings,
                    testCase.GetProperty("high_zone").GetInt32(),
                    testCase.GetProperty("low_zone").GetInt32());

                var expect = testCase.GetProperty("expect");
                var name = testCase.TryGetProperty("name", out var n) ? n.GetString() : "case";

                Assert.Equal(expect.GetProperty("total").GetInt32(), stats.TotalEntries);
                Assert.Equal(expect.GetProperty("average").GetInt32(), stats.AveragePercent);
                Assert.Equal(expect.GetProperty("min").GetInt32(), stats.MinPercent);
                Assert.Equal(expect.GetProperty("max").GetInt32(), stats.MaxPercent);
                Assert.Equal(
                    TimeSpan.FromSeconds(expect.GetProperty("above_secs").GetInt64()),
                    stats.TimeAboveHighZone);
                Assert.Equal(
                    TimeSpan.FromSeconds(expect.GetProperty("below_secs").GetInt64()),
                    stats.TimeBelowLowZone);
                Assert.Equal(
                    TimeSpan.FromSeconds(expect.GetProperty("ideal_secs").GetInt64()),
                    stats.TimeInIdealZone);
                Assert.Equal(expect.GetProperty("days").GetInt32(), stats.DaysCovered);

                if (expect.GetProperty("drain_per_hour").ValueKind == JsonValueKind.Null)
                {
                    Assert.Null(stats.DrainRatePerHour);
                }
                else
                {
                    Assert.Equal(
                        expect.GetProperty("drain_per_hour").GetDouble(),
                        stats.DrainRatePerHour!.Value,
                        9);
                }

                if (expect.GetProperty("annual_wear").GetDouble() is var wear)
                {
                    Assert.Equal(wear, stats.EstimatedAnnualWearPercent, 9);
                }
            }
        }
    }
}
