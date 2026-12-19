using System;
using BatteryGuardian.Core;

namespace BatteryGuardian.Signals
{
    /// <summary>
    /// Which side of a pair of levels a battery reading falls on.
    /// </summary>
    public enum BatteryBand
    {
        /// <summary>No usable reading, or the levels themselves are invalid.</summary>
        Unknown = 0,
        Low = 1,
        InBand = 2,
        High = 3,
    }

    /// <summary>
    /// A pair of levels, with the rule that they must be usable together.
    /// Alerts and the smart plug each hold their own pair.
    /// </summary>
    public sealed record ThresholdPair(int High, int Low, int Margin = ThresholdPair.DefaultMargin)
    {
        public const int MinimumGap = 5;

        /// <summary>
        /// How far the battery must move back past a level before the band
        /// changes again. Without it a reading that wobbles across the level -
        /// 95, 94, 96 - re-fires the alert each time, and makes the relay click.
        /// </summary>
        public const int DefaultMargin = 3;

        public static ThresholdPair Default => new(95, 15);

        /// <summary>Null when the pair can be used, otherwise what is wrong with it.</summary>
        /// <remarks>
        /// The rule is the core's, so Windows and Android refuse exactly the same
        /// pairs. The wording stays here because it is user-facing text.
        /// </remarks>
        public string? ValidationError() => BatteryCore.ValidateThresholds(High, Low, Margin) switch
        {
            ErrorOutOfRange => "Thresholds must be within 0-100.",
            ErrorLowNotBelowHigh => "Low threshold must be below high threshold.",
            ErrorGapTooSmall => $"Thresholds must be at least {MinimumGap} points apart.",
            ErrorNegativeMargin => "The margin cannot be negative.",
            _ => null,
        };

        /// <summary>Codes returned by the core, matching ValidationError::as_u8.</summary>
        private const int ErrorOutOfRange = 1;
        private const int ErrorLowNotBelowHigh = 2;
        private const int ErrorGapTooSmall = 3;
        private const int ErrorNegativeMargin = 4;
    }

    /// <summary>
    /// What one reading means, and whether that meaning is new.
    /// </summary>
    /// <remarks>
    /// Both halves are needed. The band is a level: "the battery is at or above
    /// the high level right now", which is what a switch wants, because a switch
    /// must be correct even if it missed the moment the level was crossed. The
    /// change flag is an edge: "this is the reading that crossed", which is what
    /// an alert wants, because an alert must fire once and not every 30 seconds.
    /// </remarks>
    public sealed record ThresholdSignal(BatteryBand Band, BatteryBand Previous, bool Changed)
    {
        /// <summary>This reading crossed up into the high band.</summary>
        public bool CrossedHigh => Band == BatteryBand.High && Changed;

        /// <summary>This reading crossed down into the low band.</summary>
        public bool CrossedLow => Band == BatteryBand.Low && Changed;

        /// <summary>This reading came back between the levels.</summary>
        public bool ReturnedToBand => Band == BatteryBand.InBand && Changed;

        public static ThresholdSignal Unknown(BatteryBand previous) =>
            new(BatteryBand.Unknown, previous, previous != BatteryBand.Unknown);
    }

    /// <summary>
    /// Turns a battery reading into a <see cref="ThresholdSignal"/> for one pair
    /// of levels. Pure, stateless, and the only place in the application that
    /// compares a battery percentage with a threshold.
    /// </summary>
    public static class ThresholdMonitor
    {
        /// <summary>
        /// Classifies one reading. <paramref name="previous"/> is the band the
        /// caller saw last time, which is what makes the change flag meaningful.
        /// </summary>
        /// <remarks>
        /// The rule lives in the shared Rust core (`core/src/threshold.rs`), the same
        /// code Android runs, so the two platforms cannot drift apart again. This is
        /// the C# face of it: map the enum across the boundary and map the answer
        /// back.
        /// </remarks>
        public static ThresholdSignal Evaluate(int batteryPercent, bool readingUsable, ThresholdPair pair, BatteryBand previous)
        {
            var signal = BatteryCore.EvaluateThreshold(
                batteryPercent,
                readingUsable,
                pair != null,
                pair?.High ?? 0,
                pair?.Low ?? 0,
                pair?.Margin ?? 0,
                ToCore(previous));

            return new ThresholdSignal(FromCore(signal.Band), FromCore(signal.Previous), signal.Changed);
        }

        private static byte ToCore(BatteryBand band) => band switch
        {
            BatteryBand.Low => BatteryCore.BandLow,
            BatteryBand.InBand => BatteryCore.BandInBand,
            BatteryBand.High => BatteryCore.BandHigh,
            _ => BatteryCore.BandUnknown,
        };

        private static BatteryBand FromCore(byte value) => value switch
        {
            BatteryCore.BandLow => BatteryBand.Low,
            BatteryCore.BandInBand => BatteryBand.InBand,
            BatteryCore.BandHigh => BatteryBand.High,
            _ => BatteryBand.Unknown,
        };
    }
}
