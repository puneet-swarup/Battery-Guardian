# Localisation

Both apps use the mechanism their platform already provides. Neither builds its own
translation system.

| | Android | Windows |
|---|---|---|
| strings live in | `res/values/strings.xml` | `Strings.resx` |
| translation lives in | `res/values-<lang>/strings.xml` | `Strings.<lang>.resx` |
| the OS selects by | app locale (`setApplicationLocales`) | `CurrentUICulture` |
| layouts reference | `@string/name` | `{x:Static res:Strings.Name}` |
| user chooses | the app's picker; Android 13+ also shows it in system Settings | the app's picker |

## Why not download translations at runtime

2.7.0 shipped a runtime bundle system: JSON files fetched from a URL, parsed into a
map, and looked up by hand on every screen. It was built to satisfy a requirement
that translations must not be packaged. It was the wrong trade:

- every screen needed manual conversion, and most were never converted;
- layouts could not use `@string/`, so text set in XML stayed English;
- ~1,000 lines of parsing, validation, caching and fallback code to maintain;
- and the entry point was one row at the bottom of a long settings list, so the
  feature was invisible in practice.

The platform mechanism has none of those costs. Translations ride in the app - a few
kilobytes each - and a correction needs a release. That is the accepted trade.

## What replaced it

Deleted: `Translator`, `BundleRepository`, `BundleCatalogue`, `TranslationBundle`,
their tests, and the download UI.

Kept: the Hindi translation. Tamil was produced for 2.7.0 but came back with two
dozen lines still in English, so it is **not** shipped: a partial file is the failure
this release exists to prevent. It ships when it is complete.

## Rules

1. No user-visible string is written in code or in a layout. It goes in the resource
   file, in every language, or the build fails.
2. A missing translation falls back to English by the platform's own mechanism. No
   custom fallback code.
3. The language picker lists only languages that actually ship. Offering a language
   with no file is how 2.7.0 lied to the user.
4. Adding a language means adding `values-<lang>/strings.xml` and a row in the
   picker. Nothing else.

---

# Amendment 1 — after plan audit

An independent audit of the plan above found three blockers and four majors. All are
accepted. This section replaces the plan where they disagree with it.

## Corrected deletion list

The first plan said "delete `Translator`, `BundleRepository`, `BundleCatalogue`,
`TranslationBundle` and their tests". That list was wrong in two ways.

**`i18n/VoicePreference.kt` is not part of the bundle system.** It holds
`VoiceGender` and `VoiceSelector`, used by `notify/AlertNotifier.kt` for the spoken
charge alerts and by the voice controls. Deleting it would have silently removed
voice selection from alerts - a fix recorded in the 2.7.1 changelog. It moves to
`voice/` and stays, with `VoiceSelectorTest.kt`.

**`OfferedLanguage` is defined inside `BundleCatalogue.kt`** and imported by
`LanguageActivity`. It is replaced by a `SupportedLanguages` list built from the
`values-*` directories that actually exist, not from a hardcoded catalogue.

Deleted: `Translator.kt`, `BundleRepository.kt`, `BundleCatalogue.kt`,
`TranslationBundle.kt`, and the three tests that cover them.

## `LanguageActivity` is two screens, not one

It holds the language picker *and* the voice controls (gender, pitch, rate, test).
It is rewritten in place, keeping the voice half. Deleting it would have left
`voiceGender`, `voicePitch` and `voiceRate` written by nothing and read by
`AlertNotifier`.

Two places resolve the locale from `Settings.languageTag` and must switch to the
app locale: `LanguageActivity.currentLocale()` and `AlertNotifier`'s TTS init.
Otherwise a Hindi user gets English speech forever.

## Coverage: the number that decides whether this ships

| | |
|---|---|
| keys in `values/strings.xml` | 122 |
| keys translated in 2.7.0's bundles | 18, of which 2 are unused |
| **what a Hindi user would have seen** | **16 of 122 keys - 13%** |

Shipping a Hindi picker at 13% would repeat the 2.7.0 failure one layer down: the
app claims Hindi and is 87% English.

So: **Hindi and Tamil ship complete - all 122 keys - or they do not ship.** The
other eight languages are dropped from the picker until their files exist. The
picker lists what is present on disk; it never offers a language the app cannot
speak.

A coverage test enforces it: a `values-<lang>/` directory holding fewer than 95% of
the English keys fails the build.

## Where a translated string comes from, when the class has no Context

About 131 literals sit in `core/`, `domain/`, `notify/`, `service/` and `widget/`,
and most of those classes are deliberately Android-free - `core/AlertEvaluator`'s
KDoc says so.

Decision: **pure classes return `@StringRes Int` plus arguments, and the edges
resolve it.** `AlertEvaluator` returns a resource id and a percent, not a sentence;
`AlertNotifier` and the notification builders turn that into text with their own
`Resources`. No `Context` is pushed into `core/`.

The same rule applies to notification channels, the widget, and the ongoing
notification - the last three built from service or application contexts, which on
API 32 and below do not inherit the AppCompat locale. They resolve through
`createConfigurationContext` with the chosen locale.

## Rule 1 becomes mechanical

"Or the build fails" had nothing behind it. Now it does:

- `./gradlew lint` with `abortOnError` and `HardcodedText`, `SetTextI18n`,
  `MissingTranslation`, `ExtraTranslation`, `StringFormatCount` as errors;
- a JVM scan test over `*.kt`, `res/layout`, `res/xml` and the manifest, with a
  checked-in allowlist as the only escape - the same pattern already used by
  `SettingsWindowMarkupTests`;
- the Windows equivalent: a test that fails on any literal `Text=`, `Content=`,
  `Header=`, `ToolTip=` or `Title=` not in the allowlist.

**What is actually enforced today**, stated precisely because an earlier draft
overstated it:

- `HardcodedStringScanTest` (Android) scans `res/layout/*.xml` and
  `res/xml/settings_preferences.xml`. It does **not** scan Kotlin sources or the
  manifest - those still carry literals, and the report screen is the largest
  offender.
- `TranslationCoverageTest` (Android) fails if a language file falls behind.
- `StringsTests` (Windows) fails if a key is missing from either `.resx`.
- The lint block exists in `build.gradle.kts` but **no workflow runs lint**, so it
  enforces nothing in CI, and there is no baseline file.

## Android platform work the first plan did not list

- **`android:localeConfig`** - without it the app never appears in the system's
  App Languages screen. With AGP 9.2 this is `generateLocaleConfig = true` plus
  `res/resources.properties`.
- **`AppLocalesMetadataHolderService`** with `autoStoreLocales` - `minSdk` is 28,
  and below API 33 the choice is not persisted without it.
- **Recreation** - `setApplicationLocales` recreates the calling activity; the
  language screen must survive that.
- **API 32 and below** - the AppCompat locale reaches `AppCompatActivity` contexts
  only, so services and notifications need `createConfigurationContext`.

## Windows: the mechanism as first described does not work

- There is no `.resx` in the repository and no `EmbeddedResource` in the csproj.
  `Strings.resx` is new work, not a move.
- `{x:Static}` is evaluated once when XAML loads, and a BAML window cannot reload in
  place. Changing the language therefore does **not** update an open window. The
  honest choices are to recreate the windows or ask for a restart - and `MainWindow`
  owns the alarm timer, the speech synthesizer and the tray icon.
- Culture must be set **before** `base.OnStartup`, because `App.xaml`'s `StartupUri`
  creates `MainWindow` inside it.
- Scale is larger than first stated: about 150 literals in C#, 39 literal `Text=`
  and 26 `Content`/`Header`/`ToolTip`/`Title`.
- The self-contained publish must carry `<lang>/BatteryGuardian.resources.dll`, and
  the installer scripts copy a file list into both outputs.

## Also corrected

- The first plan claimed "~1,000 lines" of bundle code. The real figure is 244
  production lines, 428 with tests. The argument stands on the true reason: only the
  main screen was ever converted.
- **Migration**: `Settings.languageTag` is the only record of a 2.7.x user's choice.
  It is read once on upgrade, applied, then the field and its repository lines are
  deleted.
- **Notification channels** keep their names until deleted. `createNotificationChannel`
  on an existing id does not rename it, and deleting it would discard the user's
  sound and importance choices - so the app does not try, and the limitation is
  stated rather than worked around. (An earlier draft of this document told the
  implementer to re-run `ensureCreated`; that was wrong and is superseded here.)
- **Windows speech** stays English unless a voice is chosen for the UI culture -
  Android has gender, pitch and rate; Windows has nothing. In scope now, because
  `docs/code-review.md` requires the two implementations to agree.
- **The Windows picker adds a sixth tab**, and `SettingsWindowMarkupTests`'s exact
  `x:Name` snapshot must be updated in the same commit, or the build goes red on the
  first one.
- `translations/` is kept as the translators' source of truth even though the app no
  longer downloads from it.
