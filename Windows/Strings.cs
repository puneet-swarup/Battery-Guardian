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

        /// <summary>Text for a key with placeholders filled in.</summary>
        public static string Format(string key, params object[] args) =>
            string.Format(CultureInfo.CurrentUICulture, Get(key), args);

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

        public static string X01 => Get(nameof(X01));
        public static string BrandName => Get(nameof(BrandName));
        public static string X03 => Get(nameof(X03));
        public static string X04 => Get(nameof(X04));
        public static string X05 => Get(nameof(X05));
        public static string X06 => Get(nameof(X06));
        public static string X09 => Get(nameof(X09));
        public static string X10 => Get(nameof(X10));
        public static string X11 => Get(nameof(X11));
        public static string X12 => Get(nameof(X12));
        public static string X13 => Get(nameof(X13));
        public static string X14 => Get(nameof(X14));
        public static string X15 => Get(nameof(X15));
        public static string X16 => Get(nameof(X16));
        public static string X17 => Get(nameof(X17));
        public static string X18 => Get(nameof(X18));
        public static string X19 => Get(nameof(X19));
        public static string X20 => Get(nameof(X20));
        public static string X21 => Get(nameof(X21));
        public static string X22 => Get(nameof(X22));
        public static string X23 => Get(nameof(X23));
        public static string X24 => Get(nameof(X24));
        public static string X25 => Get(nameof(X25));
        public static string X26 => Get(nameof(X26));
        public static string X27 => Get(nameof(X27));
        public static string X28 => Get(nameof(X28));
        public static string X29 => Get(nameof(X29));
        public static string X30 => Get(nameof(X30));
        public static string X31 => Get(nameof(X31));
        public static string X32 => Get(nameof(X32));
        public static string X33 => Get(nameof(X33));
        public static string X34 => Get(nameof(X34));
        public static string X35 => Get(nameof(X35));
        public static string X36 => Get(nameof(X36));
        public static string X37 => Get(nameof(X37));
        public static string X38 => Get(nameof(X38));
        public static string X39 => Get(nameof(X39));
        public static string X40 => Get(nameof(X40));
        public static string X41 => Get(nameof(X41));
        public static string X42 => Get(nameof(X42));
        public static string X43 => Get(nameof(X43));
        public static string X44 => Get(nameof(X44));

        public static string MsgNoChargeLimit => Get(nameof(MsgNoChargeLimit));
        public static string MsgAlreadyLatest => Get(nameof(MsgAlreadyLatest));
        public static string MsgUpdateCheckFailed => Get(nameof(MsgUpdateCheckFailed));
        public static string ToastReminderTitle => Get(nameof(ToastReminderTitle));
        public static string ToastTestTitle => Get(nameof(ToastTestTitle));
        public static string TitleSmartPlug => Get(nameof(TitleSmartPlug));
        public static string MsgCouldNotReadPlug => Get(nameof(MsgCouldNotReadPlug));
        public static string WarnInvalidNumbers => Get(nameof(WarnInvalidNumbers));
        public static string WarnLowBelowHigh => Get(nameof(WarnLowBelowHigh));
        public static string WarnIdealZone => Get(nameof(WarnIdealZone));
        public static string WarnQuietStart => Get(nameof(WarnQuietStart));
        public static string WarnQuietEnd => Get(nameof(WarnQuietEnd));
        public static string WarnQuietSame => Get(nameof(WarnQuietSame));
        public static string WarnKeyNotStored => Get(nameof(WarnKeyNotStored));
        public static string TitleInvalidInput => Get(nameof(TitleInvalidInput));

        public static string RptRoughGuide => Get(nameof(RptRoughGuide));
        public static string RptLevelsNote => Get(nameof(RptLevelsNote));
        public static string RptAboveHeld => Get(nameof(RptAboveHeld));
        public static string RptAbove => Get(nameof(RptAbove));
        public static string RptWearFmt => Get(nameof(RptWearFmt));
        public static string AlertHigh => Get(nameof(AlertHigh));
        public static string AlertLow => Get(nameof(AlertLow));
        public static string RptBelowRunning => Get(nameof(RptBelowRunning));
        public static string RptBelow => Get(nameof(RptBelow));
        public static string RptDrainFmt => Get(nameof(RptDrainFmt));
        public static string RptIdeal => Get(nameof(RptIdeal));
        public static string RptEmptyExplain => Get(nameof(RptEmptyExplain));
        public static string RptLevelsHead => Get(nameof(RptLevelsHead));
        public static string RptNoDrain => Get(nameof(RptNoDrain));
        public static string RptEmpty => Get(nameof(RptEmpty));
        public static string RptNoWear => Get(nameof(RptNoWear));
        public static string RptLevelsEmptyNote => Get(nameof(RptLevelsEmptyNote));

        public static string TipGoogleSearch => Get(nameof(TipGoogleSearch));
        public static string TipSleepRestore => Get(nameof(TipSleepRestore));

        public static string MsgWholeNumber => Get(nameof(MsgWholeNumber));
        public static string MsgUpdateAvailable => Get(nameof(MsgUpdateAvailable));
        public static string MsgPlugNotConfigured => Get(nameof(MsgPlugNotConfigured));
        public static string TitleChargeLimit => Get(nameof(TitleChargeLimit));

        public static string HealthUnavailable => Get(nameof(HealthUnavailable));
        public static string HealthFmt => Get(nameof(HealthFmt));
        public static string BatteryNa => Get(nameof(BatteryNa));
        public static string StatusUnreadable => Get(nameof(StatusUnreadable));
        public static string StatusUnknown => Get(nameof(StatusUnknown));
        public static string StatusCharging => Get(nameof(StatusCharging));
        public static string StatusPluggedNotCharging => Get(nameof(StatusPluggedNotCharging));
        public static string StatusNotCharging => Get(nameof(StatusNotCharging));
        public static string LastUpdatedFmt => Get(nameof(LastUpdatedFmt));
        public static string WordCharging => Get(nameof(WordCharging));
        public static string WordPluggedIn => Get(nameof(WordPluggedIn));
        public static string WordNotCharging => Get(nameof(WordNotCharging));
        public static string WidgetHealthFmt => Get(nameof(WidgetHealthFmt));

        public static string BatteryPercentFmt => Get(nameof(BatteryPercentFmt));
        public static string HealthGood => Get(nameof(HealthGood));
        public static string HealthFair => Get(nameof(HealthFair));
        public static string HealthPoor => Get(nameof(HealthPoor));
        public static string HealthUnavailableLabel => Get(nameof(HealthUnavailableLabel));
        public static string SettingsButton => Get(nameof(SettingsButton));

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
