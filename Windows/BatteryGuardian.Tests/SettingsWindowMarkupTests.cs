using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.RegularExpressions;
using System.Xml.Linq;
using Xunit;

namespace BatteryGuardian.Tests
{
    /// <summary>
    /// Checks the settings window's markup against its code-behind, without
    /// needing a desktop session.
    /// </summary>
    /// <remarks>
    /// The failure this exists for: renaming or deleting a control in the XAML
    /// leaves the code-behind referring to something that no longer exists. It
    /// compiles as far as the markup is concerned and only shows up as a window
    /// that will not open, or a button that does nothing.
    /// </remarks>
    public class SettingsWindowMarkupTests
    {
        private static readonly XNamespace X = "http://schemas.microsoft.com/winfx/2006/xaml";

        private static string RepoRoot()
        {
            var dir = new DirectoryInfo(AppContext.BaseDirectory);
            while (dir != null && !File.Exists(Path.Combine(dir.FullName, "BatteryGuardian.sln"))
                   && !Directory.Exists(Path.Combine(dir.FullName, "Windows")))
            {
                dir = dir.Parent;
            }
            if (dir == null) throw new InvalidOperationException("repository root not found");
            return dir.FullName;
        }

        private static string WindowXaml() => Xaml("SettingsWindow.xaml");

        private static string Xaml(string fileName)
        {
            var path = Path.Combine(RepoRoot(), "Windows", fileName);
            Assert.True(File.Exists(path), $"{fileName} not found at {path}");
            return File.ReadAllText(path);
        }

        private static string WindowCodeBehind() => CodeBehind("SettingsWindow.xaml.cs");

        private static string CodeBehind(string fileName)
        {
            var path = Path.Combine(RepoRoot(), "Windows", fileName);
            Assert.True(File.Exists(path), $"{fileName} not found at {path}");
            return File.ReadAllText(path);
        }

        private static List<string> ControlNames(string xaml) =>
            XDocument.Parse(xaml).Descendants()
                .Select(e => e.Attribute(X + "Name")?.Value)
                .Where(n => !string.IsNullOrWhiteSpace(n))
                .Select(n => n!)
                .ToList();

        [Fact]
        public void EveryNamedControlIsUnique()
        {
            var names = ControlNames(WindowXaml());
            var duplicates = names.GroupBy(n => n).Where(g => g.Count() > 1).Select(g => g.Key).ToList();
            Assert.True(duplicates.Count == 0, "duplicate x:Name values: " + string.Join(", ", duplicates));
        }

        [Fact]
        public void EveryClickHandlerExistsInTheCodeBehind()
        {
            var xaml = WindowXaml();
            var handlers = Regex.Matches(xaml, "Click=\"([^\"]+)\"")
                .Select(m => m.Groups[1].Value)
                .Distinct()
                .ToList();

            Assert.NotEmpty(handlers);

            var code = WindowCodeBehind();
            var missing = handlers
                .Where(h => !Regex.IsMatch(code, $@"\b(void|Task)\s+{Regex.Escape(h)}\s*\("))
                .ToList();

            Assert.True(missing.Count == 0, "Click handlers with no method: " + string.Join(", ", missing));
        }

        [Fact]
        public void EveryExpectedSettingIsPresent()
        {
            // A snapshot, on purpose. Renaming or dropping a control should be a
            // deliberate edit here as well as in the XAML, so that "the setting
            // vanished" is a build failure rather than a support ticket.
            var expected = new[]
            {
                "HighThresholdBox", "LowThresholdBox", "RepeatIntervalBox",
                "QuietHoursEnabledCheckBox", "QuietStartBox", "QuietEndBox", "RespectFocusAssistCheckBox",
                "HistoryEnabledCheckBox", "IdealZoneLowBox", "IdealZoneHighBox",
                "PlugEnabledCheckBox", "PlugSleepCheckBox", "PlugDeviceIdBox", "PlugHostBox",
                "PlugPortBox", "PlugRelayDpBox", "PlugKeyBox", "TestPlugButton", "PlugStatusText",
                "CheckForUpdatesCheckBox", "DiagnosticLoggingCheckBox",
                "LanguageBox", "LanguageNote",
            };

            var declared = ControlNames(WindowXaml()).ToHashSet(StringComparer.Ordinal);
            var missing = expected.Where(n => !declared.Contains(n)).ToList();
            var added = declared.Where(n => !expected.Contains(n)).ToList();

            Assert.True(missing.Count == 0, "settings missing from the window: " + string.Join(", ", missing));
            Assert.True(added.Count == 0,
                "new controls added without updating this list: " + string.Join(", ", added));
        }

        [Fact]
        public void EverySettingIsReachableFromATab()
        {
            // A control outside a TabItem would never be shown, which is how the
            // smart-plug fields ended up below the fold on the old long page.
            var doc = XDocument.Parse(WindowXaml());
            var inTabs = doc.Descendants()
                .Where(e => e.Ancestors().Any(a => a.Name.LocalName == "TabItem"))
                .Select(e => e.Attribute(X + "Name")?.Value)
                .Where(n => !string.IsNullOrWhiteSpace(n))
                .ToHashSet(StringComparer.Ordinal);

            var all = ControlNames(WindowXaml());
            var stranded = all.Where(n => !inTabs.Contains(n)).ToList();

            Assert.True(stranded.Count == 0,
                "controls not inside any tab, so never visible: " + string.Join(", ", stranded));
        }

        [Fact]
        public void TheReportWindowHasUniqueControlNames()
        {
            var names = ControlNames(Xaml("ReportWindow.xaml"));
            var duplicates = names.GroupBy(n => n).Where(g => g.Count() > 1).Select(g => g.Key).ToList();

            Assert.True(duplicates.Count == 0, "duplicate x:Name values: " + string.Join(", ", duplicates));
            Assert.NotEmpty(names);
        }

        [Fact]
        public void TheReportWindowsHandlersExist()
        {
            var handlers = Regex.Matches(Xaml("ReportWindow.xaml"), "Click=\"([^\"]+)\"")
                .Select(m => m.Groups[1].Value)
                .Distinct()
                .ToList();

            Assert.NotEmpty(handlers);

            var code = CodeBehind("ReportWindow.xaml.cs");
            var missing = handlers
                .Where(h => !Regex.IsMatch(code, $@"\b(void|Task)\s+{Regex.Escape(h)}\s*\("))
                .ToList();

            Assert.True(missing.Count == 0, "Click handlers with no method: " + string.Join(", ", missing));
        }
    }
}
