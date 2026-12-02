using System;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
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
        /// One line per day. Text, not a chart: a column of colour told the user
        /// nothing they could read, and this says the numbers.
        /// </summary>
        private void RenderStrip(BatteryHistoryStats stats, int lowZone, int highZone)
        {
            DayLines.Children.Clear();

            var recent = stats.Days.Skip(Math.Max(0, stats.Days.Count - StripDays)).ToList();
            if (recent.Count == 0) return;

            foreach (DailyStat day in recent)
            {
                DayLines.Children.Add(new TextBlock
                {
                    Text = $"{day.Date:ddd d MMM} — average {day.AveragePercent}%, " +
                           $"lowest {day.MinPercent}%, highest {day.MaxPercent}%",
                    FontSize = 13,
                    Foreground = new SolidColorBrush(System.Windows.Media.Color.FromRgb(0x33, 0x33, 0x33)),
                    Margin = new Thickness(0, 4, 0, 4),
                });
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
