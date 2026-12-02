using System;
using System.Linq;
using System.Reflection;
using Xunit;

namespace BatteryGuardian.Tests
{
    /// <summary>
    /// The report's wording is the feature. A bar with no number next to it is
    /// decoration, and this exists because the first version shipped exactly that:
    /// three bars and a few lines that explained nothing.
    /// </summary>
    public class ReportTextTests
    {
        private static string ShareOf(TimeSpan span, double totalMinutes)
        {
            // Same arithmetic the window uses, exercised directly so a change in
            // wording that drops the number fails here rather than in a screenshot.
            var method = typeof(ReportWindow).GetMethod("ShareOf",
                BindingFlags.NonPublic | BindingFlags.Static);
            Assert.NotNull(method);
            return (string)method!.Invoke(null, new object[] { span, totalMinutes })!;
        }

        [Fact]
        public void AShareIsAPercentage()
        {
            Assert.Equal("50%", ShareOf(TimeSpan.FromMinutes(30), 60));
            Assert.Equal("0%", ShareOf(TimeSpan.Zero, 60));
            Assert.Equal("0%", ShareOf(TimeSpan.FromMinutes(30), 0));
        }

        [Fact]
        public void TheThreeSharesAddUpToAboutAHundred()
        {
            var total = 120.0;
            var shares = new[]
            {
                ShareOf(TimeSpan.FromMinutes(60), total),
                ShareOf(TimeSpan.FromMinutes(30), total),
                ShareOf(TimeSpan.FromMinutes(30), total),
            }.Select(s => int.Parse(s.TrimEnd('%'))).Sum();

            Assert.InRange(shares, 99, 101);
        }
    }
}
