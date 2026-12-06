using System;
using System.Globalization;
using System.Linq;
using System.Resources;
using Xunit;

namespace BatteryGuardian.Tests
{
    /// <summary>
    /// The Windows localisation mechanism: a resource file, a satellite assembly per
    /// language, and the culture deciding which one is read.
    /// </summary>
    /// <remarks>
    /// These read the ResourceManager directly rather than going through
    /// <see cref="Strings.ApplyCulture"/>, because that sets process-wide state and a
    /// test that changes the culture for everything running beside it is a trap.
    /// </remarks>
    public class StringsTests
    {
        private static readonly ResourceManager Resources =
            new("BatteryGuardian.Strings", typeof(Strings).Assembly);

        private static string? Read(string key, string culture) =>
            Resources.GetString(key, CultureInfo.GetCultureInfo(culture));

        [Fact]
        public void EveryKeyResolvesInEnglish()
        {
            var keys = typeof(Strings)
                .GetProperties(System.Reflection.BindingFlags.Public | System.Reflection.BindingFlags.Static)
                .Where(p => p.PropertyType == typeof(string))
                .Select(p => p.Name)
                .ToList();

            Assert.NotEmpty(keys);

            var missing = keys.Where(k => string.IsNullOrWhiteSpace(Read(k, "en"))).ToList();
            Assert.True(missing.Count == 0, "keys with no English text: " + string.Join(", ", missing));
        }

        [Fact]
        public void TheHindiSatelliteAssemblyIsBuiltAndTranslated()
        {
            // This is the test that proves the mechanism: if the .resx were not
            // embedded, or the satellite assembly not produced, this returns null or
            // the English text.
            var hindi = Read("SettingsTitle", "hi");
            var english = Read("SettingsTitle", "en");

            Assert.False(string.IsNullOrWhiteSpace(hindi),
                "the Hindi satellite assembly is missing or empty - the build did not embed Strings.hi.resx");
            Assert.NotEqual(english, hindi);
        }

        [Fact]
        public void EveryKeyHasAHindiTranslation()
        {
            var keys = typeof(Strings)
                .GetProperties(System.Reflection.BindingFlags.Public | System.Reflection.BindingFlags.Static)
                .Where(p => p.PropertyType == typeof(string))
                .Select(p => p.Name)
                // The product name is the same in every language: a translated brand
                // name is a different product.
                .Where(k => k != nameof(Strings.AppName)
                         && k != nameof(Strings.MainWindowTitle)
                         && k != nameof(Strings.BrandName))
                .ToList();

            var untranslated = keys
                .Where(k => Read(k, "hi") == Read(k, "en"))
                .ToList();

            Assert.True(untranslated.Count == 0,
                "these keys fall back to English in Hindi: " + string.Join(", ", untranslated));
        }

        [Fact]
        public void AnUnknownKeyReturnsTheKeyRatherThanNull()
        {
            // The fallback lives in Strings, not in ResourceManager: read through the
            // class, which is what the windows do.
            Assert.Equal("NoSuchKey", Strings.Text("NoSuchKey"));
        }

        [Fact]
        public void AnUnknownLanguageFallsBackToEnglish()
        {
            Assert.Equal(Read("SettingsTitle", "en"), Read("SettingsTitle", "fr-FR"));
        }

        [Fact]
        public void ApplyingACultureChangesWhatTheClassReturns()
        {
            var original = CultureInfo.CurrentUICulture;
            try
            {
                Strings.ApplyCulture("hi");
                var hindi = Strings.SettingsTitle;

                Strings.ApplyCulture("en");
                var english = Strings.SettingsTitle;

                Assert.NotEqual(english, hindi);
            }
            finally
            {
                CultureInfo.CurrentUICulture = original;
            }
        }
    }
}
