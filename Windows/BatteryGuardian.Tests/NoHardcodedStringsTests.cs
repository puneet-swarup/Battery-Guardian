using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.RegularExpressions;
using Xunit;

namespace BatteryGuardian.Tests
{
    /// <summary>
    /// The Windows half of the localisation rule: no user-visible string in a layout
    /// or in code, because no translation can reach one written there.
    /// </summary>
    /// <remarks>
    /// The Android app has the same guard. Both exist because the rule was written
    /// down twice and enforced nowhere, which is how the report window stayed English
    /// through four green builds.
    /// </remarks>
    public class NoHardcodedStringsTests
    {
        /// <summary>
        /// Literals that are not language. Each needs a reason, and the list may only
        /// shrink.
        /// </summary>
        private static readonly HashSet<string> Allowed = new(StringComparer.Ordinal)
        {
            // resource keys and log categories, never shown to a user
            "BatteryHistoryAnalyzer", "ThresholdMonitor", "SmartPlug", "BatteryGuardian",
        };

        private static string RepoRoot()
        {
            var dir = new DirectoryInfo(AppContext.BaseDirectory);
            while (dir != null && !Directory.Exists(Path.Combine(dir.FullName, "Windows")))
                dir = dir.Parent;
            if (dir == null) throw new InvalidOperationException("repository root not found");
            return dir.FullName;
        }

        [Fact]
        public void NoXamlAttributeHoldsAnEnglishSentence()
        {
            var files = Directory.GetFiles(Path.Combine(RepoRoot(), "Windows"), "*.xaml");
            Assert.NotEmpty(files);

            var pattern = new Regex("(Text|Content|Header|ToolTip|Title)=\"([A-Z][^\"]{3,})\"");
            var offenders = new List<string>();

            foreach (var file in files)
            {
                foreach (Match m in pattern.Matches(File.ReadAllText(file)))
                {
                    var value = m.Groups[2].Value;
                    // "Height" is a layout attribute value in this codebase, not text.
                    if (value == "Height" || Allowed.Contains(value)) continue;
                    offenders.Add($"{Path.GetFileName(file)}: {m.Groups[1].Value}=\"{value}\"");
                }
            }

            Assert.True(offenders.Count == 0,
                "these strings are written into a layout, so no translation reaches them:\n" +
                string.Join("\n", offenders));
        }

        [Fact]
        public void NoMessageBoxTakesAnEnglishLiteral()
        {
            var files = Directory.GetFiles(Path.Combine(RepoRoot(), "Windows"), "*.cs", SearchOption.AllDirectories)
                .Where(f => !f.Contains("Tests") && !f.EndsWith("Strings.cs"))
                .ToList();

            var pattern = new Regex(@"MessageBox\.Show\(\s*""[A-Z]");
            var offenders = files
                .Where(f => pattern.IsMatch(File.ReadAllText(f)))
                .Select(Path.GetFileName)
                .ToList();

            Assert.True(offenders.Count == 0,
                "a message box is given a literal instead of Strings.*: " + string.Join(", ", offenders));
        }
    }
}
