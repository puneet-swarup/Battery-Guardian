using System;
using System.Globalization;
using System.Resources;

namespace BatteryGuardian
{
    /// <summary>
    /// The app's user-visible text, in the language the user chose.
    /// </summary>
    /// <remarks>
    /// Wraps <see cref="ResourceManager"/> directly rather than relying on a generated
    /// designer class, so the fallback is explicit: a missing entry returns the key
    /// name rather than null, and a missing satellite assembly returns English. Both
    /// are visible in a test rather than as a blank label.
    ///
    /// The culture is set once, before any window is created - see App.OnStartup.
    /// XAML `{x:Static}` is evaluated when a window loads, so a window already open
    /// does not change language; that is stated in the settings screen instead of
    /// being pretended away.
    /// </remarks>
    public static class Strings
    {
        private static readonly ResourceManager Resources =
            new("BatteryGuardian.Strings", typeof(Strings).Assembly);

        /// <summary>The culture in use, for tests and for the picker.</summary>
        public static CultureInfo Culture => CultureInfo.CurrentUICulture;

        private static string Get(string key) =>
            Resources.GetString(key, CultureInfo.CurrentUICulture) ?? key;

        /// <summary>
        /// Text for a key, falling back to the key name.
        ///
        /// Public so the fallback can be tested: a blank label is a bug nobody
        /// notices, a label reading "SettingsTabAlerts" is one somebody reports.
        /// </summary>
        public static string Text(string key) => Get(key);

        public static string AppName => Get(nameof(AppName));
        public static string MainWindowTitle => Get(nameof(MainWindowTitle));
        public static string TrayOpen => Get(nameof(TrayOpen));
        public static string TraySettings => Get(nameof(TraySettings));
        public static string TrayAbout => Get(nameof(TrayAbout));
        public static string TrayExit => Get(nameof(TrayExit));
        public static string TrayHistory => Get(nameof(TrayHistory));
        public static string TraySnooze => Get(nameof(TraySnooze));
        public static string TrayReadPlug => Get(nameof(TrayReadPlug));
        public static string TrayTestSleep => Get(nameof(TrayTestSleep));
        public static string TrayTestHigh => Get(nameof(TrayTestHigh));
        public static string TrayTestLow => Get(nameof(TrayTestLow));
        public static string TrayDiagnostics => Get(nameof(TrayDiagnostics));
        public static string TrayChargeLimit => Get(nameof(TrayChargeLimit));
        public static string TraySnooze30 => Get(nameof(TraySnooze30));
        public static string TraySnooze60 => Get(nameof(TraySnooze60));
        public static string TrayResume => Get(nameof(TrayResume));
        public static string SettingsTitle => Get(nameof(SettingsTitle));
        public static string SettingsTabAlerts => Get(nameof(SettingsTabAlerts));
        public static string SettingsTabQuietHours => Get(nameof(SettingsTabQuietHours));
        public static string SettingsTabHistory => Get(nameof(SettingsTabHistory));
        public static string SettingsTabSmartPlug => Get(nameof(SettingsTabSmartPlug));
        public static string SettingsTabAdvanced => Get(nameof(SettingsTabAdvanced));
        public static string SettingsTabLanguage => Get(nameof(SettingsTabLanguage));
        public static string SettingsHighThreshold => Get(nameof(SettingsHighThreshold));
        public static string SettingsLowThreshold => Get(nameof(SettingsLowThreshold));
        public static string SettingsRepeatInterval => Get(nameof(SettingsRepeatInterval));
        public static string SettingsSave => Get(nameof(SettingsSave));
        public static string SettingsLanguageHeading => Get(nameof(SettingsLanguageHeading));
        public static string SettingsLanguageExplain => Get(nameof(SettingsLanguageExplain));
        public static string SettingsLanguageRestartNote => Get(nameof(SettingsLanguageRestartNote));
        public static string LanguageEnglish => Get(nameof(LanguageEnglish));
        public static string LanguageHindi => Get(nameof(LanguageHindi));
        public static string ReportTitle => Get(nameof(ReportTitle));
        public static string ReportClose => Get(nameof(ReportClose));
        public static string ReportLastSevenDays => Get(nameof(ReportLastSevenDays));
        public static string ReportWhereTimeWent => Get(nameof(ReportWhereTimeWent));

        /// <summary>Applies a language tag for the rest of the process.</summary>
        public static void ApplyCulture(string languageTag)
        {
            var culture = string.IsNullOrWhiteSpace(languageTag)
                ? CultureInfo.GetCultureInfo("en")
                : CultureInfo.GetCultureInfo(languageTag);

            CultureInfo.DefaultThreadCurrentUICulture = culture;
            CultureInfo.CurrentUICulture = culture;
            CultureInfo.DefaultThreadCurrentCulture = culture;
            CultureInfo.CurrentCulture = culture;
        }
    }
}
