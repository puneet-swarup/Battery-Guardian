// Copied from core/bindings/csharp/BatteryCore.cs - that file is the source of
// truth. The DllImport names here must match core/src/ffi.rs exactly.

using System;
using System.Collections.Generic;
using System.Linq;
using System.Runtime.InteropServices;

namespace BatteryGuardian.Core
{
    /// <summary>
    /// The shared rules, called from C#.
    /// </summary>
    /// <remarks>
    /// The rules themselves are Rust (see `core/`), loaded from
    /// `batteryguardian_core.dll` next to the executable. This class is the whole
    /// binding: no generator, no serialisation, plain numbers in and out.
    ///
    /// The point of the exercise is that Windows and Android cannot disagree about a
    /// rule, because there is one implementation. The message text is not here - that
    /// stays in the resource files, where it can be translated.
    /// </remarks>
    public static class BatteryCore
    {
        private const string Library = "batteryguardian_core";

        public const byte BandUnknown = 0;
        public const byte BandLow = 1;
        public const byte BandInBand = 2;
        public const byte BandHigh = 3;

        public const byte ActionNone = 0;
        public const byte ActionTurnOn = 1;
        public const byte ActionTurnOff = 2;

        public const byte RelayUnknown = 0;
        public const byte RelayOn = 1;
        public const byte RelayOff = 2;

        [StructLayout(LayoutKind.Sequential)]
        private struct NativeSignal
        {
            public byte Band;
            public byte Previous;
            public byte Changed;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct NativeReading
        {
            public long UtcMillis;
            public int Percent;
            public byte OnAc;
        }

        /// <summary>A classified reading.</summary>
        public readonly record struct Signal(byte Band, byte Previous, bool Changed);

        /// <summary>One day of the analysis, as the core groups it.</summary>
        public readonly record struct Daily(long DayIndex, int Average, int Min, int Max, int Count);

        private const byte FieldTotal = 0;
        private const byte FieldAverage = 1;
        private const byte FieldMin = 2;
        private const byte FieldMax = 3;
        private const byte FieldAboveSecs = 4;
        private const byte FieldBelowSecs = 5;
        private const byte FieldIdealSecs = 6;
        private const byte FieldDays = 7;
        private const byte FieldHasDrain = 8;
        private const byte FieldHasTimeToEmpty = 9;
        private const byte FieldTimeToEmptySecs = 10;
        private const byte FieldDrainPerHour = 11;
        private const byte FieldAnnualWear = 12;
        private const byte FieldDailyCount = 13;

        private const byte DayIndexField = 0;
        private const byte DayAverage = 1;
        private const byte DayMin = 2;
        private const byte DayMax = 3;
        private const byte DayCount = 4;

        /// <summary>What the history analysis produced.</summary>
        public readonly record struct Stats(
            int Total,
            int Average,
            int Min,
            int Max,
            long AboveSeconds,
            long BelowSeconds,
            long IdealSeconds,
            int DaysCovered,
            double? DrainPerHour,
            long? TimeToEmptySeconds,
            double AnnualWear,
            IReadOnlyList<Daily> Days);

        [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
        private static extern NativeSignal bg_evaluate_threshold(
            int batteryPercent, byte readingUsable, byte hasPair,
            int high, int low, int margin, byte previous);

        [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
        private static extern byte bg_validate_thresholds(int high, int low, int margin);

        [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
        private static extern byte bg_evaluate_alert(byte band, byte onAc);

        [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
        private static extern byte bg_is_quiet_at(
            byte enabled, ushort startMinute, ushort endMinute, ushort minute);

        [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
        private static extern byte bg_decide_plug(byte band, byte relay, byte enabled);

        [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
        private static extern IntPtr bg_analyze_alloc(
            [In] NativeReading[] readings, UIntPtr count, int highZone, int lowZone);

        [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
        private static extern long bg_stats_get_int(IntPtr handle, byte field);

        [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
        private static extern double bg_stats_get_double(IntPtr handle, byte field);

        [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
        private static extern long bg_daily_get_int(IntPtr handle, UIntPtr index, byte field);

        [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
        private static extern void bg_stats_free(IntPtr handle);

        [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
        private static extern uint bg_version();

        /// <summary>Classify a reading. <paramref name="hasPair"/> false means "no levels configured".</summary>
        public static Signal EvaluateThreshold(
            int batteryPercent, bool readingUsable, bool hasPair,
            int high, int low, int margin, byte previous)
        {
            var native = bg_evaluate_threshold(
                batteryPercent,
                (byte)(readingUsable ? 1 : 0),
                (byte)(hasPair ? 1 : 0),
                high, low, margin, previous);

            return new Signal(native.Band, native.Previous, native.Changed != 0);
        }

        /// <summary>0 when the pair is usable, otherwise the error code.</summary>
        public static int ValidateThresholds(int high, int low, int margin) =>
            bg_validate_thresholds(high, low, margin);

        /// <summary>Bit 0 high, bit 1 low.</summary>
        public static int EvaluateAlert(byte band, bool onAc) =>
            bg_evaluate_alert(band, (byte)(onAc ? 1 : 0));

        public static bool IsQuietAt(bool enabled, ushort startMinute, ushort endMinute, ushort minute) =>
            bg_is_quiet_at((byte)(enabled ? 1 : 0), startMinute, endMinute, minute) != 0;

        public static byte DecidePlug(byte band, byte relay, bool enabled) =>
            bg_decide_plug(band, relay, (byte)(enabled ? 1 : 0));

        /// <summary>Analyse readings. An empty array yields zeroed statistics.</summary>
        public static Stats Analyze(Reading[] readings, int highZone, int lowZone)
        {
            if (readings == null || readings.Length == 0)
            {
                return new Stats(0, 0, 0, 0, 0, 0, 0, 0, null, null, 0.0, Array.Empty<Daily>());
            }

            var native = readings
                .Select(r => new NativeReading
                {
                    UtcMillis = r.UtcMillis,
                    Percent = r.Percent,
                    OnAc = (byte)(r.OnAc ? 1 : 0),
                })
                .ToArray();

            IntPtr handle = bg_analyze_alloc(native, (UIntPtr)(uint)native.Length, highZone, lowZone);
            try
            {
                int dayCount = (int)bg_stats_get_int(handle, FieldDailyCount);
                var days = new List<Daily>(dayCount);
                for (int index = 0; index < dayCount; index++)
                {
                    days.Add(new Daily(
                        DayIndex: bg_daily_get_int(handle, (UIntPtr)(uint)index, DayIndexField),
                        Average: (int)bg_daily_get_int(handle, (UIntPtr)(uint)index, DayAverage),
                        Min: (int)bg_daily_get_int(handle, (UIntPtr)(uint)index, DayMin),
                        Max: (int)bg_daily_get_int(handle, (UIntPtr)(uint)index, DayMax),
                        Count: (int)bg_daily_get_int(handle, (UIntPtr)(uint)index, DayCount)));
                }

                return new Stats(
                    (int)bg_stats_get_int(handle, FieldTotal),
                    (int)bg_stats_get_int(handle, FieldAverage),
                    (int)bg_stats_get_int(handle, FieldMin),
                    (int)bg_stats_get_int(handle, FieldMax),
                    bg_stats_get_int(handle, FieldAboveSecs),
                    bg_stats_get_int(handle, FieldBelowSecs),
                    bg_stats_get_int(handle, FieldIdealSecs),
                    (int)bg_stats_get_int(handle, FieldDays),
                    bg_stats_get_int(handle, FieldHasDrain) != 0 ? bg_stats_get_double(handle, FieldDrainPerHour) : null,
                    bg_stats_get_int(handle, FieldHasTimeToEmpty) != 0 ? bg_stats_get_int(handle, FieldTimeToEmptySecs) : null,
                    bg_stats_get_double(handle, FieldAnnualWear),
                    days);
            }
            finally
            {
                bg_stats_free(handle);
            }
        }

        /// <summary>The core's version, packed as major &lt;&lt; 16 | minor &lt;&lt; 8 | patch.</summary>
        public static uint Version() => bg_version();
    }

    /// <summary>One battery reading, as the core expects it.</summary>
    public readonly record struct Reading(long UtcMillis, int Percent, bool OnAc);
}
