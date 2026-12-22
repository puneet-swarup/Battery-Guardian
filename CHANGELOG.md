# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [2.8.7] - 2026-12-22

**One implementation of every rule, and three bugs that were still shipping.**

### Fixed
- **Battery health read differently on the two platforms.** Android rounded half up
  and Windows rounded to even, so a battery at 8050 of 10000 mWh showed 81% on the
  phone and 80% on the laptop. Health is the shared core's rule now.
- **A date on the battery report was 1,969 years early.** The Windows report counted
  days from year 1 instead of from 1970, so 1 December 2026 rendered as
  1 December 0057, with the wrong weekday. Android was already correct.
- **The drain rate was wrong whenever the battery paused.** Only falling intervals
  counted towards the elapsed time, so a battery held at 90% for five hours and then
  dropping five points reported 300%/h instead of 1%/h, and the time-to-empty said
  13 minutes instead of 65 hours.
- **A failed load of the rule engine could not be diagnosed.** The original error was
  flattened into a string, so no crash report could say whether the file was missing,
  built for the wrong ABI, or refused by the linker.
- **Quiet hours could widen silently.** A window starting at 22:00:30 was treated as
  22:00:00. Both platforms now refuse a value with a seconds component instead of
  quietly changing it.

### Changed
- Every rule - thresholds, validation, alerts, quiet hours, plug decisions, history
  and battery health - is now computed once, in the shared core, and both apps call
  it. What stays in each app is the wording.
- The rule tests live with the rule. Android and Windows replay the same vector file
  through their own bindings, so a mapping mistake fails there rather than in a
  release.

### Notes
- No settings change, no data migration. Existing history and preferences carry over.


## [2.8.6] - 2026-12-19

### Fixed
- **2.8.5's Play bundle shipped without the native library.** The APK built by one
  workflow carried it; the `.aab` built by another did not, because only the first
  built the Rust core. Every Play install of 2.8.5 would have crashed on the first
  threshold check. The AAB is removed from that release; use this one.

  Two checks now guard it: the release job fails if `jniLibs` is empty before the
  build, and again if the produced bundle does not contain all three ABIs.

## [2.8.5] - 2026-12-19

**No behaviour change.** This release changes where the rules live, not what they do.

### Changed
- **The rules are now one implementation, shared by both apps.** Thresholds, the
  hysteresis that stops an alert re-firing on a wobbling battery, threshold
  validation, quiet hours and the plug decision live in a Rust library that Android
  and Windows both call. On Android, alerts and quiet hours are wired too; on Windows
  only the thresholds so far.

  This exists because the same rules were written twice and the copies drifted: in one
  month that produced three released bugs - the two platforms rounding the same
  history to 81 and 80, Android only reporting a failed plug switch while the user was
  snoozed, and the two disagreeing about how many days a history covers.

  The rule set is checked by 41 tests in the library plus a shared file of 41 cases,
  and both apps' existing test suites are unchanged and still pass - which is the
  proof that nothing visible moved.

### Packaging
- The Android APK now contains `libbatteryguardian_core.so` for three ABIs; the
  Windows builds carry `batteryguardian_core.dll`. Nothing to install or configure -
  it ships inside the app - but it is a new file in both packages, which is the reason
  this is a release rather than a silent change.

## [2.8.4] - 2026-12-07

### Fixed - Windows
Nine defects from the vetting pass, all on ordinary paths:
- **The plug controller had disposal races.** It was created, used and disposed from
  the timer, the sleep handler and the settings path without a lock; two callers could
  each build one and leak a socket. One lock now guards all of it.
- **Closing the socket blocked the UI thread.** It is awaited off the UI thread.
- **Cleanup never ran on shutdown.** Session end never raises `Closed`, and choosing
  Exit cleaned up without cutting the plug at all. Both paths now cut, verify and
  dispose.
- **A blanket exception handler swallowed everything**, which is how a cross-thread
  crash on every resume went unnoticed for several releases. Everything is still
  logged; only genuinely recoverable exceptions are marked handled.
- **`ReadStatusAsync` was ungated** and could interleave with a command on one socket.
- **Autostart was rewritten on every launch**; now only when it differs.
- **The sleep cut was never verified** - it is read back now, and says so when the
  relay did not confirm.
- **The diagnostic log was wiped at startup**, so a crash could not be investigated
  after a restart. It rotates.
- **History was written on the UI thread** every 30 seconds.

### Fixed - Android
- **The plug band survived with no plug configured**, so re-enabling it applied
  hysteresis from an arbitrary earlier reading - a HIGH held from 96% switched the
  charger off at 92%.
- **A snooze that lifted did not re-alert** until the repeat interval elapsed, up to
  90 minutes with a 2-hour interval, while Windows re-alerted at once.

### Changed - tests
Three tests that could not fail are replaced with ones that can: the default
thresholds are now asserted against the settings a fresh install actually gets, a
three-day span must report three days, and a battery that never left the ideal zone
must report exactly zero wear.

## [2.8.3] - 2026-12-07

### Fixed - Android
- **The monitor crashed after six hours of background running.** The service is
  declared `dataSync`, and Android 15 allows that type six hours in twenty-four; a
  service that does not stop itself is killed. It now stops cleanly and the watchdog
  restarts it.
- **A malformed Tuya local key crashed the app on every battery change.** The key was
  stored unvalidated and parsed inside the battery broadcast, outside any guard, so a
  pasted key that lost one character became a crash loop. A bad key means no plug, not
  no app.
- **A destroyed service still looked alive**, so after the system killed it the
  watchdog restarted nothing and monitoring stopped until the app was opened.
- **Quick-boot shutdown left the charger live** on devices whose power-off is not
  `ACTION_SHUTDOWN` - the plug stayed on at 100% overnight.
- **The backup rules were never applied.** The Tuya credentials are encrypted with a
  key that stays on the device, so restoring them produced a plug that could never
  work again. They are excluded; settings and history still transfer.
- The settings entry still offered to "choose a language to download", three releases
  after the picker was removed.

### Fixed - release pipeline
- The AAB workflow called `sdkmanager` without a path; it now uses the same
  invocation as the APK workflow.

## [2.8.2] - 2026-12-07

### Fixed - crashes and silent failures
- **Windows crashed on every resume from sleep.** The wake handler called the status
  refresh on a `SystemEvents` thread, which touches controls; the exception was
  swallowed by the blanket handler, so the window simply died. It runs on the
  dispatcher now.
- **A damaged `Settings.json` stopped the app starting, permanently.** The read was
  unguarded and the write was not atomic, so the app could produce the very file it
  could not read. The read is guarded, an unreadable file is kept beside the new one,
  and the write goes through a temp file and a move.
- **A threshold pair the settings screen accepted turned the app off silently.**
  Saving High 95 / Low 93 was allowed; the engine needs a five-point gap and returns
  "unknown" for anything closer, so no alert fired and the plug never switched - with
  no message anywhere. Both platforms refuse it now, and say why.

### Fixed - the two platforms disagreed
- **Every derived statistic rounded differently.** Kotlin's `Math.round` rounds half
  up; C#'s `Math.Round` rounds to even, so the same history reported an average of 81
  on Android and 80 on Windows. Windows rounds away from zero now, and a midpoint test
  on both sides stops it drifting again.
- **Android only reported a failed plug switch while snoozed.** In the ordinary case
  a plug that did not answer left the charger unswitched and the user untold; Windows
  reported it either way. Android matches Windows now.

### Fixed - releases
- **A release could publish with a missing asset.** At v2.8.1 the AAB build failed and
  the release went out with three of its four files. A `verify-release` job now fails
  the build if any asset is absent.
- **The AAB build resolved its dependencies cold on every release**, which is what hit
  Maven Central's rate limit at v2.8.1. It caches Gradle and installs the SDK
  components now.
- A manual dispatch could create a release named after a branch; the release job is
  tag-only. The Windows zips carry the version in their names.

### Added
- `docs/testing.md` - what is tested, what is not, and the rule that a test must fail
  when its behaviour is removed.

## [2.8.1] - 2026-12-06

### Removed
- **Multilingual support, from both apps.** It did not work: the language picker offered
  languages whose screens stayed English, and two attempts - a download system in 2.7.0
  and a switch to platform resources in 2.8.0 - both shipped half-translated. A broken
  feature is worse than an absent one, so it is gone rather than patched again.

  Removed on Android: the translation package (`Translator`, `BundleRepository`,
  `BundleCatalogue`, `TranslationBundle`), the `translations/` folder, the language half
  of the language screen, the language settings entry, and the `languageTag` setting.
  Removed on Windows: `Strings.resx`, `Strings.hi.resx`, the `Strings` class, the
  culture switch at startup, and the Language settings tab.

### Kept
- **The voice controls.** Gender, pitch, speed and the test button are not language
  support and they work. The screen is now called *Voice* and holds only that.

### Unchanged
- Everything in 2.7.2: the settings screens, the text battery report, the sleep rule,
  the smart plug. Both apps are English only, as they were before 2.8.0.

## [2.7.2] - 2026-12-02

### Changed
- **The battery report is text, not bars.** The three proportional zone bars and the seven-day strip of coloured columns are gone on both platforms. A length in pixels told the user nothing they could read, and the numbers were already in the label above each bar. Every value is now written out:
  - each zone row gives the duration and the share of recorded time;
  - the last seven days are one line each — *Mon 1 Dec — average 78%, lowest 60%, highest 95%*.

### Fixed (found by review of the change above)
- The empty-history state still said "each bar shows how much time went into it", on the first screen a new user sees. Both platforms say "each zone" now.
- A day line read **MON 1 dec**: `DayOfWeek.name` and `Month.name` are enum constants — always uppercase, always English — and only the month was lowercased. A date formatter is used instead.
- Two assertions could not fail: one looked for `": 0m"` in a label containing no `": "`, and the day-line test never checked the date, which is exactly what was wrong.
- Dead imports and orphaned parameters left by the removal.

## [2.7.1] - 2026-12-02

An independent review of 2.6.1 and 2.7.0 found two blockers and nine majors. Both blockers meant the release notes described something the code did not do.

### Fixed (blockers)
- **The voice settings did nothing.** `AlertNotifier` never read `voiceGender`, `voicePitch`, `voiceRate` or `languageTag`; the three controls changed only the "Test the voice" button, and every real charge alert spoke in the device language. The alert engine now applies the chosen language and voice when the speech engine becomes ready.
- **No language was applied anywhere.** `Translator` had no call site, so downloading Hindi or Tamil changed nothing on screen. The main screen now looks its labels up through it, on create and on resume, and the picker names that screen instead of implying all of them.

### Fixed (major)
- A bundle's `locale` was used as a filename without validation: `"../../shared_prefs/x"` wrote outside the translations directory. It is validated, must match the requested language, and is written through a temporary file so a half-written bundle cannot survive a process death.
- A JSON `null` became the string `"null"` and was shown to the user. Only real strings are taken.
- The speech callback did not apply the saved voice, so the panel said "engine default" while a voice was saved; it could also run against a destroyed activity.
- A download result could be posted to a finished activity.
- Pitch and rate were written to settings on every seek tick - thirty settings rewritten dozens of times per drag, able to overwrite a snooze the service had just set. They save when the finger lifts.
- Android truncated the day count while Windows rounded up, so the same history read "1 day" on one platform and "2 days" on the other, and the annual wear - scaled by it - disagreed. Android rounds up now.
- Report formatting used the default locale: a comma-decimal device printed "3,5% per hour" beside an integer branch printing "4". Locale-independent now.
- The slider thumb landed one step off the saved value: `0.9f - 0.5f` is `0.39999998`, which truncated to 39. Rounded now.

### Fixed (tests that could not fail)
- The duration assertion checked `contains("m")`, which the word "time" satisfies - deleting the duration kept the suite green. It is a regex now, and the seed data covers all three zones.
- The slider test re-derived the production formula instead of pinning behaviour; it uses literals and covers the rate slider that was never checked.
- The colour test accepted two identical bars out of three; it requires three.

### Added
- `docs/code-review.md`: every change goes through an independent, read-only reviewer before `main`.

## [2.7.0] - 2026-12-02

### Added
- **Language and voice (Android).** The app ships English; other languages are downloaded when the user picks one, so a correction never needs a new build.
  - Ten Indian languages offered: Hindi, Tamil, Telugu, Bengali, Marathi, Kannada, Malayalam, Gujarati, Punjabi, Odia. Hindi and Tamil are translated now; the rest download as their files are added.
  - Every downloaded file is validated before it is used. Wrong format, no strings, broken JSON or blank values mean "not offered" - never a crash and never a half-empty screen.
  - Anything a bundle does not cover stays in English, and a translation whose placeholders do not match falls back rather than throwing.
  - Voice: gender, pitch and speed for the spoken charge alerts, with a "test the voice" button. Android does not expose voice gender, so it is read from the voice name - and an offline voice is preferred, so the first alert is not delayed by a download.

### Honest scope
- The mechanism, the picker and the voice controls are complete and tested. The screens themselves still show English until each one is converted to look its strings up through the translator; the picker says so rather than implying the whole app has changed.

## [2.6.1] - 2026-12-02

### Fixed
- **The report now explains itself.** 2.6.0 drew three bars and a few lines and left the user to guess. Nothing said what the length of a bar meant, all three bars were the same colour, and the levels were never explained.
  - Every row carries the duration and the share of recorded time: *In the ideal zone (20–80%): 5h 10m · 62% of the time*.
  - The above and below rows say what they mean — *held full* and *running out* — not just the number.
  - The three bars are tinted green, orange and red, matching the seven-day strip.
  - A levels line states the zones and says they come from Settings.
  - The strip caption says its columns run 0% at the bottom to 100% at the top.

### Added (tests)
- Tests now assert meaning instead of presence, which is what the 2.6.0 ones missed: each row must contain a duration and a share, the levels must name Settings, the bars must differ in colour, and the three shares must add to about 100%.

### Fixed (CI)
- The Android test task caches Robolectric's artifacts and retries three times. The android-all download failed five times in a row on the runner, twice after the previous one-retry change, each time turning `main` red for a reason unrelated to the code.

## [2.6.0] - 2026-12-02

### Added
- **Battery report, on both platforms.** The app has been recording readings and computing statistics that nobody could see - they were shown as a wall of text in a message box. They now have a screen:
  - where the time went: ideal zone, above the high level, below the low level, as proportional bars;
  - a drain rate measured over the last few hours of discharging, and roughly how long until the low threshold;
  - the estimated annual wear from your habits;
  - the last seven days as a strip, one column per day, coloured by whether that day sat inside the ideal zone.

### Added (analysis)
- `BatteryHistoryStats.Days` / `days`: one entry per calendar day, oldest first.
- `DrainRatePerHour` / `drainRatePerHour` and `EstimatedTimeToEmpty` / `estimatedTimeToEmpty`, measured over the last six hours of discharging readings only. A charging reading is not a drain, a rising reading is not a drain, and a gap longer than 90 minutes is a sleep rather than a fast discharge - ten tests per platform pin exactly those cases.

### Changed
- Windows: the history message box and its formatter are gone; the tray item opens the report window.
- Android: the history dialog is gone; the button opens the report screen, and *Clear history* moved there behind a confirmation instead of sitting one mis-tap away on a dialog.

## [2.5.24] - 2026-11-29

### Documented
- `docs/architecture.md` now states the sleep rule as a rule for **every** implementation, not a Windows decision: never act on remembered plug state, cut on the way out, evaluate the live state on the way back. With the reasoning, so it is not re-decided differently in one app.

### Added (tests)
- `SleepContractTest` (Android) mirrors the Windows guard: it fails if the settings regain a remembered plug state, or if `ShutdownReceiver` stops listening for `ACTION_SHUTDOWN`. `SmartPlugSleepPolicyTests` already fails if `Remember` or `StateToRestore` reappears on Windows. Both halves of the rule are now enforced on both platforms.

## [2.5.23] - 2026-11-29

### Removed
- **Recording the plug's state before sleep, and restoring it on return.** The plug is still cut when the laptop sleeps, hibernates, shuts down or the lid closes - that part stays. What went is the memory: a laptop that sleeps at 80% with the plug on can reach 95% while asleep, and nothing is running to switch the charger off. Restoring "on" afterwards reinstates a decision the battery has already invalidated, so the restore was wrong as often as it was right.
- On return the app now does exactly what it does every 30 seconds: discard the connection that died during sleep, then read the live relay and the live charge and decide. On Windows that evaluation runs immediately on resume instead of waiting for the next tick.
- The same removal on Android: `ACTION_SHUTDOWN` still cuts the plug, but the state is no longer recorded and `BOOT_COMPLETED` no longer restores anything - the service's first evaluation decides.
- Gone with it: the `SmartPlugStateBeforeSleep` and `smartPlugStateBeforeShutdown` settings, the retry budget for a failed restore, and the "state may not have been restored" notice.

## [2.5.22] - 2026-11-29

### Fixed (Android)
- **Section headings open when tapped.** 2.5.21 gave the sections keys, which was necessary but not enough: `PreferenceFragmentCompat.onNavigateToScreen` is **empty by default** — it does not open a nested `PreferenceScreen` for you. Tapping therefore still did nothing. It is implemented now, using `setPreferenceScreen` on the already-inflated tree so every listener bound at startup survives; re-inflating instead would build fresh `Preference` objects and the toggles would silently stop saving.
- **Back inside a section returns to the list** instead of closing the settings window.

### Added (tests)
- `SettingsNavigationTest` (Robolectric) opens the real settings activity, drives `Preference.performClick()` — the path a tap ends in — and asserts the fragment is showing the section it was asked for. It also checks every section opens and that Back returns to the list. This is the test that failed on 2.5.21, which is how the real cause was found after the XML test passed.

## [2.5.21] - 2026-11-29

### Fixed
- **Android: the settings section headings did nothing.** They were nested `PreferenceScreen` elements with no key, so AndroidX handed the fragment a null `rootKey` and re-inflated the screen you were already on. A tap looked like nothing happened. Each section now has an `app:key` — note `app:`, not `android:`; AndroidX ignores the framework attribute, which is how the first attempt at this fix looked correct and changed nothing.
- **Windows: the settings window is no longer one long page.** Five tabs — Alerts, Quiet hours, History, Smart plug, Advanced — with every control keeping its name, so the code-behind is untouched. The smart-plug fields used to sit below the fold and looked missing.

### Added (tests)
- `SettingsPreferencesXmlTest` reads the real `settings_preferences.xml` and fails if a section has no key, if two share one, or if any preference is unkeyed. No emulator needed, and it is what caught the `android:key` mistake.
- `SettingsWindowMarkupTests` checks the window's markup against its code-behind: unique control names, every `Click` handler exists, every expected setting is present, and every control sits inside a tab so none can be stranded off-screen.

## [2.5.20] - 2026-11-24

### Changed (Android)
- **TuyaLan 3.0.0, vendored as `app/libs/tuya-lan-3.0.0.aar`.** The SDK's API is now Java-first: `TuyaDevice` is blocking with listener events, `TuyaDeviceAsync` carries the coroutines, and `TuyaDeviceOptionsBuilder` exists so Java does not need a Kotlin constructor. This app uses the coroutine side, so the only change here is the `*Async` names - `connectAsync`, `getStatusAsync`, `setDpAsync`, `ensureConnectedAsync`.
- Sending a command on a device that was never connected now throws `TuyaException("not connected - call connect() first")` instead of a null pointer from inside the write path.

## [2.5.19] - 2026-11-23

### Added
- **The protocol version ladders down, on both platforms.** The app tried the configured version once; a 3.3 or 3.4 device simply never connected. It now tries 3.5, then 3.4, then 3.3 - but **only when the device answered and rejected the handshake**, which is what a version mismatch looks like. A timeout or a refused connection is a network problem and is reported straight away instead of tripling the wait. The version that works is remembered and tried first from then on, and every attempt is logged with its own error.
- **Android cuts the plug when the phone is switched off**, and restores it on boot - the same contract as Windows. A phone that is off should not sit on a live charger at 100% all night. `ACTION_SHUTDOWN` gives the app a few seconds, so the command goes to a background thread and the remembered state is written first; if the phone dies before the command lands, the log says so.

### Changed (Android)
- **The settings screen is navigable instead of endless.** Each section - Alerts, Notifications, Quiet hours, History, Updates, Smart Plug - is now its own screen, reached from a short list. The preferences themselves are unchanged and every existing key still resolves.

## [2.5.18] - 2026-11-23

### Changed (Android)
- **TuyaLan 2.1.1, vendored as `app/libs/tuya-lan-2.1.1.aar`.** The Kotlin SDK had the same connection-state defect the .NET one had: `isConnected` was `socket.isConnected && !socket.isClosed`, and Java's `isConnected` stays true after the peer closes. A cached device was reused for ever. The AAR is the artefact the SDK's own pipeline built for tag v2.1.1, downloaded from its release.
- The Android adapter uses `ensureConnected()` instead of caching on `isConnected`, and the heartbeat is on: it is what notices a connection that dies between polls.

## [2.5.17] - 2026-11-23

### Changed (Windows)
- **TuyaLan 2.1.0.** The library's `IsConnected` used to mean "the stream object exists", which stayed true after the socket died - so a host that cached the device, as this app did, reused a dead connection for ever. That was the root cause of the plug never switching after the connection dropped, and 2.5.16 worked around it in the app. 2.1.0 fixes it where it belongs: the property is authoritative, `ConnectAsync` recovers from a dead socket, and `EnsureConnectedAsync` exists so hosts do not have to cache and guess. The library's README now documents the contract - one session per device, `Disconnected` fires once per death, reconnection belongs to the host.

## [2.5.16] - 2026-11-23

### Fixed (Windows)
- **A dead connection was reused for ever.** The SDK raises `Disconnected` when its receive loop or heartbeat notices the socket is gone; nothing in the app subscribed to it, and the adapter only reconnects when `IsConnected` is false - which stays true while the socket object still exists. So a connection that died overnight, or while the machine was asleep, was reused indefinitely: every read and every command timed out, nothing reconnected, and no switch happened again until the app was restarted. The app now listens for the event, and any failed read or command drops the socket so the next attempt reconnects.
- The connection is discarded on wake from sleep, because it certainly died there.

## [2.5.15] - 2026-11-23

### Fixed (Windows)
- **The 3.4 fallback from 2.5.14 is gone.** The owner knows the device speaks 3.5; guessing at the protocol doubled the time to fail and was my idea, not a requirement. The configured version is used, and the attempt is logged with the address and the exact error.
- **Every silent exit in the plug path now says why.** There were three ways for the plug to do nothing forever without a trace: no stored local key, a configuration the controller rejects, and a stored key that cannot be parsed (that one threw into a catch that only writes when logging is on). Each now writes a `PLUG:` line naming the cause.
- **A switch that was needed and did not happen reaches the user.** The notice used to be limited to a snooze; it now fires whenever the band is High or Low and the plug did not answer, once per outage, and carries the reason. `SmartPlugFailurePolicy` and its tests are gone with the old rule.

## [2.5.14] - 2026-11-23

### Fixed (Windows)
- **The app spoke 3.5 to every plug, whatever the setting said.** `TuyaSmartPlug` hardcoded the protocol version and never read `SmartPlugProtocolVersion`. 3.4 and 3.5 do not share a frame layout, so a 3.4 device never answered a handshake - which looks exactly like an unreachable plug, and is indistinguishable from one in the log. The configured version is used now, and if it fails the other one is tried; both attempts are written to the log with the reason each failed. This is the first thing that would explain a plug that has never switched, on or off.

## [2.5.13] - 2026-11-22

### Added (Windows)
- **The plug now says what it decided.** A crossing that did nothing used to leave no evidence: the alert path logged into a log that is off, and the plug only wrote something when it threw. Every band change and every change in the plug's answer is now written unconditionally, so a failure can be read rather than guessed.

## [2.5.12] - 2026-11-22

### Changed (repository)
- **The screenshots are gone.** They showed a version without the smart plug, and a picture that is wrong is worse than no picture. The README section that displayed them, an unreferenced diagram, and the two places that described the folder as holding screenshots have all gone with them.
- `CONTRIBUTING.md` now says what the rule is: no screenshots until someone can take them from the current release, and a picture that a change makes wrong is replaced in the same pull request.

## [2.5.11] - 2026-11-22

### Changed
- **One set of levels for the alerts and the plug.** They had their own pairs, so a reading could alert at 95 and leave the charger running: two pairs meant two opinions about the same battery. The plug now follows the High and Low levels set in Settings, and its own pair is gone from both platforms.
- **The levels have hysteresis.** Entering a band needs the level; leaving it needs the level plus three points. A reading that wobbles across 95 - 95, 94, 96 - used to clear the alert and re-fire it, which is the pair of notifications users reported seeing one after the other. It now stays in the band, and the relay does not click either.
- **An unusable reading no longer clears the band.** Reporting "unknown" for one reading dropped an active alert, which then fired again on the next good one - the same double notification by another route. An unknown reading now leaves the band where it was; only a genuinely broken configuration clears it.

## [2.5.10] - 2026-11-22

### Changed
- **One place classifies a battery reading, on both platforms.** The alerts and the smart plug each compared a percentage against their own thresholds in their own code, with their own state - two pipelines reading the same number, which is how they drifted apart and why every plug fix landed in a different corner. A pure `ThresholdMonitor` now returns a signal carrying both a level ("at or above high right now") and an edge ("this is the reading that crossed"); the plug consumes the level because a switch must be correct even if it missed the crossing, and the alerts consume the edge because a reminder fires once. Same type, same semantics and the same test table on Windows and Android.
- No behaviour is meant to change. The plug is still level-driven and idempotent, the alerts still fire once per crossing, and each pair of levels stays independent.
- `docs/architecture.md` describes the pipeline, the patterns and the reasoning; [ADR 0007](docs/adr/0007-threshold-signals-drive-consumers.md) records the decision and its costs.

## [2.5.9] - 2026-11-22

### Fixed
- **2.5.8 built, but three of its own tests failed and the Android suite did not compile.** The tests still asserted the old contract, where a command wrote its own value into the observed relay; the Kotlin test used `assertFalse` without importing it. Both caught by CI, both fixed here. No behaviour change from 2.5.8.

## [2.5.8] - 2026-11-22

### Changed (Windows)
- **One command path for the plug.** There were two: the threshold evaluation (took the gate, retried, read first) and a second one for sleep and restore (took nothing, retried nothing, never read). Two sets of rules for the same hardware is why every fix landed in a different corner. `SetRelayAsync` is now the only way to change the relay; the evaluation, the sleep cut and the wake restore all go through it and differ only in the arguments they pass.
- **Observation and intent are separate fields, and now actually behave that way.** `Status.Relay` is written only by a successful read; `IntendedRelay` only by a send. Previously a command wrote its own value into `Status.Relay` and the two were indistinguishable, so an unconfirmed command could be read back later as if the plug had reported it.
- The restore now verifies: it re-reads after switching and records what the plug actually reports, instead of assuming the command worked.
- Smaller fixes in the same pass: the restore path logs where it can be seen; a new sleep resets the retry budget instead of inheriting a spent one; the connection test waits five seconds at most instead of queueing behind an evaluation; the refresh interval and the evaluation cap are named constants that refer to each other; a doc comment that had drifted onto the wrong method is back where it belongs; the unused `known` parameter is gone.

## [2.5.7] - 2026-11-22

### Fixed (Windows)
- **Sleep no longer delays the machine.** The switch-off blocked the UI thread for up to three seconds while it opened a socket and read the plug first - which is exactly what holds a laptop awake on the way to suspend and drains it. The read is gone, the command is handed to a background task, and the handler returns at once. The plug still goes off; the app just stops standing in the door.
- **The socket is kept warm.** The heartbeat was disabled, so every idle period ended in a half-open connection and the next command paid for a fresh handshake - slow enough to miss the few seconds a suspend allows, and the likely reason the charger did not come back on at the low threshold either. The heartbeat is on.
- The plug is now switched off on sleep regardless of whether its state could be read; the remembered state is best effort, and the low threshold brings the charger back if nothing else does.

## [2.5.6] - 2026-11-22

### Fixed (Windows)
- **The sleep path decided from a cached state, which is why it looked stale.** The switching rules already read the plug on every battery change - that part was never stale. The sleep path was the exception: it read `Status.Relay`, the last known value, which can be hours old when the lid closes, and gave up when that value was Unknown. It now reads the plug at the moment of the decision, and falls back to the last instruction the app sent rather than to a stale observation. The controller also records that instruction separately, so "what we asked for" and "what the plug last said" are no longer the same field.

## [2.5.5] - 2026-11-22

### Added (Windows)
- **Read Smart Plug Now.** A tray item that asks the plug for its relay state and shows what it answered, without switching anything. It turns "is the plug on?" from a guess into a reading that can be compared with the physical socket, which is what was missing every time this feature was reported broken.

## [2.5.4] - 2026-11-22

### Fixed (Windows)
- **The sleep path was invisible, so it could not be diagnosed.** Every line it wrote went through the diagnostic log, which is off by default - so a plug that stayed on left no trace of why: whether the event fired, whether the feature was on, whether the relay state was readable, or whether the command was sent at all. The sleep path now always writes a handful of lines, whatever the setting says, and every branch says what it decided.
- **New tray item: Test Sleep Handling.** It runs the same code without closing the lid - cut the plug, wait three seconds, put it back - and names the log file. The lid test no longer has to be the only way to find out.

## [2.5.3] - 2026-11-22

### Fixed (smart plug)
- **The charger still did not come back on at the low threshold.** The decision had been taught to act on an unknown relay state, but the controller read the state first and gave up when that read failed - so the decision was never asked. The plug sits idle for hours before the low level arrives, which is exactly when the read fails, while cutting the power works because the plug is awake and answering. A failed read now means "state unknown, act anyway": the command is sent, both commands being idempotent. If there was nothing to do and the read failed, the failure is reported rather than passed off as a clean result. Same fix on Android.
- Three controller tests on Windows and two on Android, including the exact case: a plug whose state read throws must still be switched on at 10%.

## [2.5.2] - 2026-11-22

### Fixed (Windows)
- **2.5.1 described two safety rules that were not actually wired in.** The policy and its tests shipped, but the code that calls them did not: the plug was still cut when the state could not be recorded, and a failed restore was still forgotten. Both are now connected, and this release is the one that behaves as 2.5.1 described.

## [2.5.1] - 2026-11-22

### Fixed (Windows)
- **The plug is no longer cut when its state could not be recorded.** Sleep handling cut the charger whenever the feature was on, even when the relay state came back unknown and nothing could be put back on return. Between the thresholds the rules deliberately do nothing, so the charger would have stayed cut until the battery fell to the low level. The plug is now left alone in that case.
- **A restore that fails is retried instead of forgotten.** The recorded state was cleared before the attempt, so one unanswered command at wake left the charger cut with no second chance. The record now survives a failure and is retried on each reading, up to six times, before the app says it gave up.

## [2.5.0] - 2026-11-22

### Added (Windows)
- **The plug is cut when the laptop goes away, and put back when it returns.** Sleep, hibernate and shutdown are all listened for, so a closed lid no longer leaves the charger running into a laptop that is off. The relay state is recorded before the machine goes away and restored on wake or on the next start; the threshold rules then take over. Without the remembered state the plug would stay off until the battery fell to the low level, because a sleeping laptop at 80% is between the thresholds, where the rules deliberately do nothing.
- The command on the way out is a single attempt capped at three seconds, because a shutdown gives the app about five. If the plug does not answer, the app says so rather than pretending the charger was cut.
- New setting under Smart Plug: *Switch the plug off when the laptop sleeps or shuts down*, on by default.

## [2.4.6] - 2026-11-21

### Added
- **A failed switch now breaks through a snooze.** Snoozing keeps the plug running, so the one thing a snooze must not hide is the plug failing to answer: you would be left believing the charger was cut when it was not. A failure is reported once per outage, silently, and the notice clears when a command succeeds again. Outside a snooze nothing changes - the ordinary alerts already carry it.

## [2.4.5] - 2026-11-21

### Changed
- **Snooze now says what it does.** Snoozing has always silenced the alerts while leaving smart-plug control running - "stop telling me, keep protecting me" - but nothing said so, and the opposite reading is just as reasonable. The snooze menu items carry that sentence as a tooltip, the smart-plug guide has a section on it, and the code comments at both call sites record the decision so it is not quietly reversed later.

## [2.4.4] - 2026-11-21

### Fixed (smart plug)
- **Switching the charger back on never happened.** The decision refused to act unless it had first read the relay state successfully, and treated an unknown state as "do nothing". Cutting the charger at the high threshold worked because the plug was on and answering; hours later, with the plug idle, the state read came back unknown and the app sat there - so the plug had to be turned back on by hand. The battery level now decides the action and the relay state only decides whether the command is redundant: turning an already-on plug on is harmless, and so is the reverse. The unused `Query` action is gone.

## [2.4.3] - 2026-11-21

### Changed
- **The smart plug is now visible where users actually look.** It shipped in 2.4.1 and appeared in neither About screen nor the top-level README, so the only way to discover that the app can switch a charger was to read the changelog. Both About screens now list what the app does and offer a plain search link explaining what a Tuya smart plug is, and the README has a short section pointing at the setup guide.

## [2.4.2] - 2026-11-21

### Fixed (Windows)
- **Settings could lose fields without a word.** The dialog rebuilt the settings object property by property, so any field added later was dropped on every save - which is why the smart-plug configuration kept resetting. It now clones the object, and tests fail if a writable property is missing from the clone or from the JSON round-trip.
- **The update check only ran at startup.** An app left running in the tray for a week never looked again, despite promising a daily check. The 24-hour rule is now a tested policy, checked on the refresh tick as well.

### Fixed (Android)
- **The automatic update check never ran.** `UpdateCheckReceiver` is declared in the manifest and nothing ever sent it the broadcast - no alarm, no worker, no caller. The service now triggers it from the battery broadcast, gated by a tested 24-hour policy.

### Fixed (smart plug)
- **The plug only switched when the settings were saved.** One evaluation could hold the controller for up to two minutes of retries, every 30-second reading added another waiter, and the queue never drained - so the app appeared to ignore the battery entirely until a save rebuilt the controller. Evaluations are now skipped when one is already running, and a single evaluation is capped at 20 seconds so it always finishes inside a refresh. Android had the same shape: a thread per reading, queued on one lock.

## [2.4.1] - 2026-11-21

### Fixed (Windows)
- **The smart plug had no settings screen.** The configuration could only be edited by hand in the JSON file, and the settings dialog rebuilt the object field by field without copying the eight plug fields, so opening and saving Settings silently reset them. The window now has a Smart Plug section - enable, device ID, IP, port, relay data point, both thresholds, the local key, and a Test connection button that reports what the plug answered.
- A change to the smart-plug settings now takes effect immediately; the cached controller was reused with the old configuration until the app restarted.



### Fixed (smart plug)
- The two plug levels now have to be at least 5 points apart. Nothing stopped a 96 / 95 setting, which made the relay click on and off once per percent, wearing the contacts and cycling the charger. Enforced in the controller configuration on both platforms and in the settings screen before you save.

## [2.4.0] - 2026-11-21

### Changed (Windows)
- **Smart plug control now uses the Tuya LAN SDK.** `TuyaSmartPlug` is an adapter over `TuyaLan.TuyaLocalDevice` (NuGet `TuyaLan` 2.0.0) instead of a private copy of the protocol. The copy was built from a description that does not match real 3.5 firmware - a frame layout without the reserved bytes, IV, tag or footer; the 3.4 session-key derivation on a 3.5 device; control on `0x07` with a bare `dps` body; and the status query on `0x08`, which is a push. It could not have switched a physical plug. Removed: `TuyaCrypto`, `TuyaMessageCodec`, `TuyaMessageCipher`, `TuyaSession`, `TuyaSession_Messaging` and their two test files.

### Changed (Android)
- **Smart plug control now uses the Tuya LAN SDK**, the same move as Windows. `TuyaSmartPlug.kt` is an adapter over `com.tuyalan.devices.TuyaLocalDevice`, vendored as `app/libs/tuya-lan-2.0.0.aar` because the SDK is not on Maven yet. Removed: `TuyaCrypto`, `TuyaMessageCodec`, `TuyaMessageCipher`, `TuyaSession`. The plug never worked from the phone for the same reason it never worked on Windows.
- The adapter honours the protocol version already stored in Settings (3.3 / 3.4 / 3.5) instead of assuming one, and passes the device id the SDK needs.
- `proguard-rules.pro` gains `-dontwarn` entries for the SDK's unused cloud client (OkHttp), so release builds stay clean without shipping an HTTP stack.

### Added (Android)
- `TuyaLocalKey` (Kotlin), matching the C# one: 16 characters or 32 hex digits, and a 32-character ASCII key is now rejected instead of silently producing an unusable 32-byte key.
- `SmartPlug` and `RelayState` moved to their own file, so the interface no longer lives inside the Tuya implementation.

### Added (Windows)
- `TuyaLocalKey` parses the local key (16 characters or 32 hex digits) and rejects anything that is not a 16-byte AES key. A 32-character ASCII key used to be accepted silently and could never have worked.
- `TuyaSmartPlugTests` covers the relay mapping and key parsing, replacing the tests that asserted the old wire format.
- `SmartPlugController` classifies a plug timeout as `SmartPlugError.Timeout` rather than `Unreachable`.

### Fixed (Windows)
- **Battery history rewrote the whole file on every reading.** `Append` serialised the entire list - up to 5000 entries - once per entry, which is O(n^2) and made two unit tests take over four minutes. Writes are now coalesced: an append inside a 2-second window is deferred, and `Flush()` (called on window close) forces the pending write. In normal use a reading arrives every few minutes, so every append still writes immediately and nothing changes for users.

### Changed (repository)
- **Windows sources moved into `Windows/`**, mirroring `Android/`. The root now holds only the shared documents, `docs/`, `.github/` and the two platform folders, so another stack can be added without a second round of moving files. Solution, test project, installer scripts and CI paths moved with it; `dotnet` commands are now run against `Windows/BatteryGuardian.slnx`.
- New `Windows/README.md`, matching the shape of `Android/README.md`: layout, build and test commands, output locations, versioning, and where the smart-plug protocol actually lives.

### Docs
- `docs/smart-plug.md` protocol section rewritten: it documented the incorrect wire format as if it were fact.

## [2.3.0] - 2026-11-16

### Added
- **Smart-plug control** on Windows and Android. The app switches a Tuya plug off at the high threshold and on at the low threshold, holding state between them so the relay does not chatter. Settings take the device id, IP, local key, port and relay data point; the key is stored with DPAPI on Windows and the Android Keystore on the phone.
- `docs/smart-plug.md`, the reference for the feature on both platforms.

### Fixed
- Windows build errors in the smart-plug code.

> The protocol in this release was a private implementation that does not match 3.4/3.5 firmware, so plug control did not work against real hardware. It is replaced in the next release; see Unreleased.

## [2.2.0] - 2026-11-06

### Summary
- Fixes the Android Snooze/Stop notification actions, adds a notification-health banner and a monitoring watchdog (Phase 2), and expands the Android test suite to 280 tests.


### Fixed (Android)
- Notification Snooze/Stop buttons now respond when tapped from the shade. They previously started the monitor service with `PendingIntent.getService()`, which cannot legally launch a foreground service from a background context and threw an uncaught `IllegalStateException`, so the taps appeared dead (reported on a Lenovo Tab M10, Android 10). They now use `PendingIntent.getForegroundService()`, and the service posts its foreground notification before acting so it satisfies the foreground-start contract. Snooze also carries an explicit duration so its behaviour is deterministic. No change to phone behaviour.

### Added (Android)
- Notification health diagnostics. New `NotificationHealthChecker` reports when app notifications are disabled, either channel is blocked (importance NONE), or the app is not exempt from battery optimisation - the silent conditions that made alerts vanish on tablets. Additive, read-only, no behaviour change.
- Service action plan. The `onStartCommand` dispatch is factored into a pure `ServiceActionPlan` so START/STOP/SNOOZE resolution and snooze-duration defaults are unit-testable without constructing the Android service.
- Notification health banner (Phase 2). The main screen now shows a dismissible advisory banner for the highest-priority silent-failure condition, with a fix-it action that deep-links to app notification settings, the specific channel settings, or the battery-optimisation exemption dialog (falling back gracefully when a deep link is unavailable). Pure presentation logic lives in HealthBannerPresenter.
- Monitoring watchdog (Phase 2). ServiceWatchdog compares the desired monitoring state with the service live running flag on every resume and restarts a service that OEM battery management killed, or stops one the user turned off.

### Tests (Android)
- Added `OngoingNotificationActionsTest` (both CTAs target the monitor service via foreground-service pending intents; snooze carries a positive duration), `ServiceActionPlanTest` (action resolution and snooze defaults), `NotificationHealthCheckerTest` (disabled notifications, blocked channels, exemption detection), `HealthBannerPresenterTest` (banner priority order, channel targeting, fall-through) and `ServiceWatchdogTest` (restart/stop/no-op decisions). Suite is now 280 tests across 33 classes, all passing.

### Docs (Android)
- README gains a tablet-troubleshooting section (notifications disabled, channel blocked, battery optimisation, missing TTS data), a note on the Snooze/Stop fix, and a new section documenting the Phase 2 notification-health banner and service watchdog.

## [2.1.2] - 2026-10-03

### Changed (Android)
- **Simpler quiet-hours time picker.** The previous version used the Material clock-face dialog, which was visually busy (circular dial, dots, white surface) and clashed with the app's dark theme. It is replaced with a plain, minimal dialog: two number pickers (hours and minutes) separated by a colon, on the app's normal dark surface. Same `HH:mm` value, same stored minutes-since-midnight format — no behaviour change.

## [2.1.1] - 2026-10-03

### Fixed (Android)
- **Quiet-hours window now uses a native time picker.** The settings previously asked users to type a number of minutes past midnight (e.g. `1320` for 22:00), which required mental arithmetic. The start and end fields now open the platform time-picker dialog and display a familiar `HH:mm` value. Internally the value is still stored as minutes, so no other code changed. Selecting a start identical to the end is rejected. Android suite: 249 tests.

## [2.1.0] - 2026-10-03

### Added
- **Battery history & trends** (Windows + Android). Periodic readings are recorded locally (at most one every 5 minutes, capped at 5000 entries) and summarised as average/range, time spent in the ideal charge zone, time above/below it, and a heuristic estimated annual wear. A "Battery History & Trends" view is available from the Windows tray menu and the Android main screen.
- **Quiet hours / Do Not Disturb awareness** (Windows + Android). A configurable daily window (default 22:00-07:00, midnight-spanning supported) plus OS Do Not Disturb detection (Windows Focus Assist; Android interruption filter) silence audible alerts while still showing the notification.
- **Battery charge-limit integration** (Windows). Tray menu action that detects a vendor WMI interface (Lenovo, Dell presets, ASUS) and applies a charge limit (40-100%).
- **Battery charge-limit guidance** (Android). Detects the device manufacturer (Samsung, Pixel, OnePlus/Oppo/Realme, Xiaomi) and deep-links to the OEM battery settings, since Android provides no API for third-party apps to set a charge limit.
- **Home-screen widget** (Android). A resizable widget showing live battery level, charging status and (where available) health; tapping it opens the app.

### Changed
- **Windows Settings dialog** now persists all settings fields, fixing a latent bug where saving could drop unrelated values (e.g. snooze state).
- Settings on both platforms gained sections for battery history and quiet hours.

### Fixed
- Windows Settings window now scrolls, so the added options remain reachable on small screens.

### Tests
- **Windows:** suite grew from 41 to **141 tests** (history analytics + store, quiet hours, time-of-day parsing, charge-limit controllers/factory/preset mapping).
- **Android:** suite grew from 178 to **242 tests across 27 classes** (history analytics + formatter + store, quiet hours schedule + evaluator, charge-limit resolver, widget presentation, audible-suppression in the alert coordinator).

## [2.0.1] - 2026-10-01

### Fixed (Android)
- **Voice alerts now work on Android 11+.** Added the `android.intent.action.TTS_SERVICE` entry to a `<queries>` block in the manifest. Since Android 11 (API 30), apps must declare package visibility to bind the system Text-To-Speech engine; without it, `TextToSpeech` initialization failed silently and every spoken alert was skipped while notification/beep/vibration kept working.
- **First alert on a cold start is no longer dropped.** Text-To-Speech initializes asynchronously, so an alert arriving before the engine was ready used to be discarded. `AlertNotifier` now queues the pending utterance and speaks it once the engine reports ready, and falls back to US English when the device language is unsupported by the engine.
- **Battery receiver action corrected.** The manifest declared the invalid action `android.intent.action.ACTION_BATTERY_CHANGED`; corrected to `android.intent.action.BATTERY_CHANGED`.
- **Snooze duration is now honoured.** The UI offers 30 minutes / 1 hour / 2 hours, but the service always snoozed for 30 minutes and ignored the `minutes` extra. The chosen duration is now applied.

### Changed (Android)
- `fragment-testing` is declared with `debugImplementation` (not `testImplementation`), per Android lint guidance, so its `EmptyActivity` manifest merges into the debug variant for `FragmentScenario`.

### Added (Android)
- **`AlertNotifierTest`** — Robolectric tests covering the notification/alert dispatch logic and the TTS init/queue paths. Android suite is now **178 tests across 20 classes**.

## [2.0.0] - 2026-09-30

### Added
- **Android app** (Kotlin) — a native port of Battery Guardian for Android 9 (Pie) and newer. Foreground service monitoring, high/low alerts with notification + beep + text-to-speech + vibration, snooze, battery-health display, battery-optimisation exemption, in-app update check, and diagnostic logging.
- **Android CI workflow** (`android.yml`) — builds and tests the APK on every push, and publishes a signed release APK on `v*` tags.
- **Root README** now documents both platforms with build badges, a Platforms comparison, and an Android section.

## [1.12.0] - 2026-09-25

### Added
- **About dialog** accessible from the tray menu. Shows the current version, author, license, and quick links to the GitHub repository and latest release.
- **Architecture Decision Records** (`docs/adr/`) documenting six significant technical decisions.
- **Screenshots** in the README.
- **SECURITY.md** — vulnerability disclosure policy.
- **CODE_OF_CONDUCT.md** — Contributor Covenant v2.1.
- **.editorconfig** — consistent code style across editors.
- **Dependabot configuration** — automated dependency update PRs.

## [1.11.0] - 2026-09-25

### Added
- **Snooze alerts**: right-click the tray icon and choose "Snooze 30 minutes" or "Snooze 1 hour". While snoozed, all alerts (toast, beep, speech, repeat timer) are silent. Alerts resume automatically when the snooze expires, or manually via "Resume Alerts".
- The tray tooltip now shows remaining snooze time, e.g. `Battery Guardian - 32% (Not Charging) [Snoozed 24m]`.
- The "Resume Alerts" menu item shows a live countdown.
- **Tray tooltip** shows remaining snooze time, e.g. `Battery Guardian - 32% (Not Charging) [Snoozed 24m]`.
- **Diagnostic logging** — optional toggle in Settings. When enabled, writes a detailed log to `%LocalAppData%\BatteryGuardian\diagnostic.log`, useful for troubleshooting.
- **"Open Diagnostic Log"** tray menu item to open the log file directly.
- Installer now stops any running instance before copying files, and relaunches the app after install completes.


### Fixed
- Reminder intervals longer than 30 seconds previously failed to fire (the timer's countdown was being reset by the periodic refresh cycle).
- `install.ps1` now stops any running instance before copying files (fixes the "file is being used by another process" error during updates).

### Notes
- Snooze is currently tray-menu only. A snooze button inside the Windows toast is planned for a future release.

## [1.10.0] - 2026-09-24

### Added
- **Two release variants**:
  - **Self-Contained** (~200 MB) — bundles the .NET 10 runtime; works on any Windows 10/11 machine with zero setup.
  - **Framework-Dependent** (~25 MB) — for users who already have the .NET 10 Desktop Runtime installed. 87% smaller download.
- Both variants include the same installer scripts and are attached to every GitHub Release.

### Changed
- Removed `<SelfContained>true</SelfContained>` from `BatteryGuardian.csproj`. The publish step now controls this via the `--self-contained` flag, allowing both variants to be built from the same source.
- CI workflow now builds, uploads, and releases both variants.

### Fixed
- `install.ps1` now correctly copies `uninstall.bat` and `uninstall.ps1` into the install folder so users can remove the app from the install directory itself.

## [1.9.0] - 2026-09-24

### Added
- **Automatic update check**: On startup (once every 24 hours), the app queries GitHub Releases for a newer version. If one is available, a dialog offers to open the download page in the default browser.
- **Manual "Check for Updates"** in the tray right-click menu, for on-demand checks.
- **Automatic versioning via MinVer**: The app's version number is now derived from Git tags — no more manual editing in the `.csproj`.
- **11 new unit tests** for version parsing and comparison (total: 41).

### Changed
- Settings window now has a "Check for updates automatically" checkbox (default: enabled).

### Notes
- The update check is fully silent if the network is down or GitHub is unreachable — it never interferes with normal use.
- Rate-limited by GitHub to 60 requests/hour per IP; we throttle to 1 automatic check per 24 hours.

## [1.8.0] - 2026-09-23

### Added
- **Installer scripts** (`install.bat` / `install.ps1` / `uninstall.bat` / `uninstall.ps1`) for a proper per-user installation experience. Users extract the release ZIP and double-click `install.bat`. Files install to `%LocalAppData%\Programs\BatteryGuardian\`, a Start Menu shortcut is created, and the app appears in **Settings → Apps** for clean uninstall.

### Changed
- **Published build is now a folder, not a single file.** Removed `<PublishSingleFile>true</PublishSingleFile>` from the project file. This fixes the `System.DllNotFoundException` crash (`0xC000041D`) that occurred when running the single-file EXE from a user-profile install location (a known .NET/WPF issue where native WPF DLLs cannot be extracted from the bundle in certain paths).

### Removed
- The abandoned WiX Toolset MSI approach — validation errors (ICE38/43/57/64) and the resulting `setup.bat` detour were not worth the complexity for a small utility.

### Notes
- The install/uninstall scripts write only to `HKCU` and `%LocalAppData%` — no admin rights required.
- The release ZIP now contains ~200 files (folder publish) instead of a single EXE. This is the same approach used by VS Code, Discord, and most modern Windows apps.

## [1.7.1] - 2026-09-23

### Removed
- Reverted the optional "blinking tray icon" feature. The Windows 11 shell hides new tray icons inside the overflow menu by default, and the blink effect was not reliably visible there. The native Windows toast notification (added in v1.5.0) already provides strong visual alerting, so the blink was not essential.

### Notes
- The Hardcodet.NotifyIcon.Wpf migration from v1.7.0 remains in place.
- If you'd like the tray icon always visible on the taskbar, drag it out of the overflow menu once, or enable it in **Settings → Personalization → Taskbar → Other system tray icons**.

## [1.7.0] - 2026-09-23

### Changed
- **Tray icon library replaced**: migrated from the raw `WinForms.NotifyIcon` to [Hardcodet.NotifyIcon.Wpf](https://github.com/hardcodet/wpf-notifyicon) — a mature, WPF-native library that correctly manages Windows icon handles.
- The tray icon now uses the battery-themed `Assets/app.ico` file instead of the generic Windows application icon.

### Removed
- Deleted the manual GDI bitmap-drawing code that was used to render a colored battery icon dynamically (`UpdateTrayIcon` is now a no-op).

### Notes
- This is Stage A of the tray icon modernization. Stage B (optional blinking during alerts) is planned as a follow-up release.
- Hardcodet correctly handles icon lifetime, so the `0xc000041d` GDI crash we hit in earlier sprints cannot recur.

## [1.6.0] - 2026-09-23

### Added
- **Custom application icon** — a battery-themed icon now appears in the window title bar, the Windows taskbar, and the `.exe` file itself in Windows Explorer. Replaces the generic Windows application icon.

### Notes
- An attempt to migrate to a Fluent Windows 11 theme via WPF-UI was reverted in this session. The library's custom window chrome proved unreliable (missing title bar buttons, backdrop conflicts). The app keeps its plain, proven WPF styling. UI modernization will be revisited in a future sprint with a more careful, one-change-at-a-time approach.

## [1.5.1] - 2026-09-23

### Fixed
- **Reminder alerts now fire the full alert**: previously, the repeat timer only played the beep and spoke the message, but never showed a toast notification. Now the toast + beep + voice fire together on every reminder.
- **Changed repeat interval now takes effect immediately** when a new alert starts, instead of only applying the next time the app restarts.

### Added
- **Test menu items** in the tray right-click menu ("Test High Alert" and "Test Low Alert") for verifying alerts without waiting for a real battery event.

## [1.5.0] - 2026-09-23

### Changed
- **Native Windows toast notifications** — replaced the custom WPF popup and balloon tip with real Windows 10/11 Action Center toasts (the same style used by Outlook, Teams, and WhatsApp).
- Toasts now persist in the Action Center, so you can see them later.
- Clicking a toast brings Battery Guardian's main window to the front (no duplicate instance).

### Added
- `ToastService` — a thin wrapper around `Microsoft.Toolkit.Uwp.Notifications` for sending native toasts.
- Toast activation handling in `App.xaml.cs`.

### Technical
- Target framework bumped from `net10.0-windows` to `net10.0-windows10.0.17763.0` (Windows 10 1809+) to enable the Windows SDK notification APIs.
- Added NuGet package `Microsoft.Toolkit.Uwp.Notifications` v7.1.3.

## [1.4.0] - 2026-09-23

### Added
- **Battery Health display** in the main window: shows the current full-charge capacity vs. original design capacity as a percentage, with a qualitative label (Good / Fair / Poor). Data is sourced from WMI (`BatteryStaticData` and `BatteryFullChargedCapacity`).
- **`BatteryHealthService`** and **`BatteryHealthInfo`** — new classes for querying and representing battery wear data.
- **10 new unit tests** (total: 25) covering battery health calculation and label thresholds.
- GitHub issue templates and pull request template (from `v1.2.0`).

### Notes
- Battery health is queried once per app session (it changes very slowly). Some laptops do not report this data; in that case the UI shows "Battery health: Unavailable".

## [1.3.0] - 2026-09-23

### Added
- **Unit tests** (`BatteryGuardian.Tests` project) using xUnit, covering 15 scenarios for the alert-evaluation logic.
- **`BatteryAlertEvaluator`** — a new pure class that decides when High/Low alerts should be active, fully decoupled from WPF and testable in isolation.

### Changed
- `MainWindow.EvaluateAlerts` now delegates all decision-making to `BatteryAlertEvaluator`. Existing behavior is unchanged, but the code is now maintainable and regression-safe.
- GitHub Actions CI now runs the test suite on every push to `main` and every pull request.

### Developer Notes
- The alert logic is now unit tested. If you're adding a new rule (e.g., "alert only if charger connected for >2 minutes"), write a test first, then implement the change.

## [1.2.1] - 2026-09-23

### Fixed
- Estimated time remaining now uses a hybrid approach: first the native Windows API, then falls back to WMI (`Win32_Battery.EstimatedRunTime`) if the native API returns an unknown value.
- This resolves the "Calculating..." message on laptops whose drivers do not report `BatteryLifeTime` via the standard API.

### Changed
- Tray icon tooltip also benefits from the WMI fallback.
...

## [1.2.0] - 2026-09-23

### Added
- Estimated time remaining (when discharging) and time to full (when charging), shown in the main window.
- Tray icon tooltip now includes battery percentage and charging status at a glance.
- GitHub Issue templates (bug report, feature request) and Pull Request template.
- This `CHANGELOG.md` file.

### Changed
- README updated to document the new time-estimate and tooltip features.

## [1.1.0] - 2026-08-26

### Added
- Configurable repeat alert interval (default: 5 minutes).
- Voice message and beep now repeat until the user acts on the alert.

### Fixed
- Alert now stops immediately when the charger is plugged in or unplugged (uses AC line status instead of the charging flag).
- Prevented the reminder timer from being inadvertently stopped by the other alert's cleared condition.

## [1.0.0] - 2026-08-07

### Added
- Initial public release.
- Real-time battery percentage and charging status display.
- Automatic refresh every 30 seconds and manual refresh button.
- High (95%) and Low (15%) threshold alerts with voice, beep, and toast notification.
- Dynamic system tray icon (color-coded by battery level).
- Settings window for configuring thresholds.
- Auto-start registration with Windows.
