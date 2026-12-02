using System;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
// The project also references System.Drawing, so Rectangle is ambiguous.
using Rectangle = System.Windows.Shapes.Rectangle;
using BatteryGuardian.History;

namespace BatteryGuardian
{
    /// <summary>
    /// The battery report: where the time went, what it is costing, and the last
    /// seven days as a strip.
    /// </summary>
    /// <remarks>
    /// Presentation only. Every number here comes from <see cref="BatteryHistoryAnalyzer"/>,
    /// which is where the arithmetic is tested.
    /// </remarks>
    public partial class ReportWindow : Window
    {
        private const int StripDays = 7;

        public ReportWindow(BatteryHistoryStats stats, int lowZone, int highZone)
        {
            InitializeComponent();
            Render(stats, lowZone, highZone);
        }

        private void Render(BatteryHistoryStats stats, int lowZone, int highZone)
        {
            if (stats.TotalEntries == 0)
            {
                SummaryText.Text = "No readings yet.";
                DrainText.Text = "Leave the app running and the report fills in over a day or two.";
                IdealLabel.Text = "In the ideal zone";
                AboveLabel.Text = $"Above {highZone}%";
                BelowLabel.Text = $"Below {lowZone}%";
                WearText.Text = string.Empty;
                LevelsText.Text =
                    $"Levels: ideal zone {lowZone}–{highZone}% (from Settings). " +
                    "Once there are readings, each bar shows how much time went into it.";
                return;
            }

            SummaryText.Text =
                $"{stats.TotalEntries} readings over {stats.DaysCovered} day{(stats.DaysCovered == 1 ? "" : "s")} · " +
                $"average {stats.AveragePercent}% · range {stats.MinPercent}–{stats.MaxPercent}%";

            DrainText.Text = stats.DrainRatePerHour is double rate
                ? $"Draining about {rate:0.#}% per hour" +
                  (stats.EstimatedTimeToEmpty is TimeSpan left
                      ? $", so roughly {FormatDuration(left)} until {lowZone}%."
                      : ".")
                : "No drain rate yet — the battery has not been discharging long enough to measure one.";

            double total = stats.TimeInIdealZone.TotalMinutes
                         + stats.TimeAboveHighZone.TotalMinutes
                         + stats.TimeBelowLowZone.TotalMinutes;

            // A bar without its number is decoration: the length means nothing
            // unless the row says how long it was and what share of the time.
            IdealLabel.Text =
                $"In the ideal zone ({lowZone}–{highZone}%): " +
                $"{FormatDuration(stats.TimeInIdealZone)} · {ShareOf(stats.TimeInIdealZone, total)} of the time";
            AboveLabel.Text =
                $"Above {highZone}% — held full: " +
                $"{FormatDuration(stats.TimeAboveHighZone)} · {ShareOf(stats.TimeAboveHighZone, total)} of the time";
            BelowLabel.Text =
                $"Below {lowZone}% — running out: " +
                $"{FormatDuration(stats.TimeBelowLowZone)} · {ShareOf(stats.TimeBelowLowZone, total)} of the time";

            LevelsText.Text =
                $"Levels: ideal zone {lowZone}–{highZone}% (from Settings). " +
                $"Above {highZone}% the battery sits full; below {lowZone}% it is running out.";

            SetBar(IdealBar, stats.TimeInIdealZone.TotalMinutes, total);
            SetBar(AboveBar, stats.TimeAboveHighZone.TotalMinutes, total);
            SetBar(BelowBar, stats.TimeBelowLowZone.TotalMinutes, total);

            WearText.Text = stats.EstimatedAnnualWearPercent > 0
                ? $"At these habits, roughly {stats.EstimatedAnnualWearPercent:0.##}% of capacity per year. " +
                  "A rough guide, not a measurement."
                : "No wear to report — the battery has stayed inside the ideal zone.";

            RenderStrip(stats, lowZone, highZone);
        }

        /// <summary>"62%" of the recorded time, or "0%" when nothing was recorded.</summary>
        private static string ShareOf(TimeSpan span, double totalMinutes)
        {
            if (totalMinutes <= 0 || span <= TimeSpan.Zero) return "0%";
            return $"{Math.Round(span.TotalMinutes / totalMinutes * 100)}%";
        }

        /// <summary>
        /// Widths are proportional to the time each zone took. A zone with no time
        /// gets no bar rather than a sliver that looks like a measurement.
        /// </summary>
        private static void SetBar(Rectangle bar, double minutes, double total)
        {
            if (total <= 0 || minutes <= 0)
            {
                bar.Width = 0;
                return;
            }

            // The parent Border stretches; the window is resizable, so the width is
            // set as a fraction of the row it sits in rather than in pixels.
            bar.Width = Math.Max(2, minutes / total * 1000);
            bar.HorizontalAlignment = System.Windows.HorizontalAlignment.Left;
        }

        private void RenderStrip(BatteryHistoryStats stats, int lowZone, int highZone)
        {
            DayStrip.Children.Clear();

            var lastDays = stats.Days.Skip(Math.Max(0, stats.Days.Count - StripDays)).ToList();
            if (lastDays.Count == 0) return;

            foreach (DailyStat day in lastDays)
            {
                var column = new StackPanel { Width = 56, Margin = new Thickness(0, 0, 8, 0) };

                var track = new Border
                {
                    Height = 84,
                    Background = new SolidColorBrush(System.Windows.Media.Color.FromRgb(0xE8, 0xE8, 0xE8)),
                    VerticalAlignment = System.Windows.VerticalAlignment.Bottom,
                };

                System.Windows.Media.Color fill = day.AveragePercent > highZone
                    ? System.Windows.Media.Color.FromRgb(0xE6, 0x7E, 0x22)   // above the ideal zone
                    : day.AveragePercent < lowZone
                        ? System.Windows.Media.Color.FromRgb(0xC0, 0x39, 0x2B) // below it
                        : System.Windows.Media.Color.FromRgb(0x4C, 0xAF, 0x50);

                var bar = new Rectangle
                {
                    Fill = new SolidColorBrush(fill),
                    Height = Math.Max(3, day.AveragePercent / 100.0 * 84),
                    VerticalAlignment = System.Windows.VerticalAlignment.Bottom,
                };

                track.Child = bar;
                column.Children.Add(track);
                column.Children.Add(new TextBlock
                {
                    Text = day.Date.ToString("ddd"),
                    FontSize = 11,
                    Foreground = new SolidColorBrush(System.Windows.Media.Color.FromRgb(0x66, 0x66, 0x66)),
                    HorizontalAlignment = System.Windows.HorizontalAlignment.Center,
                    Margin = new Thickness(0, 4, 0, 0),
                });
                column.Children.Add(new TextBlock
                {
                    Text = $"{day.AveragePercent}%",
                    FontSize = 11,
                    HorizontalAlignment = System.Windows.HorizontalAlignment.Center,
                });

                DayStrip.Children.Add(column);
            }
        }

        private static string FormatDuration(TimeSpan span)
        {
            if (span.TotalHours >= 1) return $"{(int)span.TotalHours}h {span.Minutes}m";
            return $"{span.Minutes}m";
        }

        private void CloseButton_Click(object sender, RoutedEventArgs e) => Close();
    }
}
