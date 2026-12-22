using System;
using BatteryGuardian.Core;

namespace BatteryGuardian.QuietHours
{
    /// <summary>
    /// A daily quiet-hours window, expressed in local time. Supports windows that
    /// span midnight (e.g. 22:00 to 07:00). Immutable value object.
    /// </summary>
    public sealed class QuietHoursSchedule
    {
        public bool Enabled { get; }
        public TimeSpan Start { get; }
        public TimeSpan End { get; }

        public QuietHoursSchedule(bool enabled, TimeSpan start, TimeSpan end)
        {
            // The core compares whole minutes. Truncating silently would widen the
            // window by up to 59.999 seconds, so a value the type cannot honour is
            // refused here rather than quietly changed.
            RequireWholeMinutes(start, nameof(start));
            RequireWholeMinutes(end, nameof(end));

            Enabled = enabled;
            Start = Normalize(start);
            End = Normalize(end);
        }

        private static void RequireWholeMinutes(TimeSpan value, string parameter)
        {
            if (value.Ticks % TimeSpan.TicksPerMinute != 0)
            {
                throw new ArgumentException(
                    "Quiet hours are compared in whole minutes; this value has a " +
                    "seconds component that would be silently dropped.", parameter);
            }
        }

        public static QuietHoursSchedule Disabled =>
            new(false, TimeSpan.Zero, TimeSpan.Zero);

        /// <summary>True if the window spans midnight (start is later than end).</summary>
        public bool SpansMidnight => Start > End;

        /// <summary>
        /// Determines whether the supplied local time falls inside the quiet window.
        /// A disabled schedule is never quiet.
        /// </summary>
        /// <summary>
        /// Determines whether the supplied local time falls inside the quiet window.
        /// </summary>
        /// <remarks>
        /// The window test is the shared core's, the same code Android runs, so the
        /// two cannot disagree about a window that spans midnight. The time is passed
        /// as minutes since midnight, which is what the core expects and what removes
        /// the need for a date type on either side.
        /// </remarks>
        public bool IsQuietAt(TimeSpan localTimeOfDay)
        {
            var t = Normalize(localTimeOfDay);
            return BatteryCore.IsQuietAt(
                Enabled,
                (ushort)(int)Start.TotalMinutes,
                (ushort)(int)End.TotalMinutes,
                (ushort)(int)t.TotalMinutes);
        }

        private static TimeSpan Normalize(TimeSpan value)
        {
            // Clamp into [0, 24h). A value of exactly 24h wraps to zero.
            var ticks = value.Ticks % TimeSpan.TicksPerDay;
            if (ticks < 0) ticks += TimeSpan.TicksPerDay;
            return TimeSpan.FromTicks(ticks);
        }
    }
}
