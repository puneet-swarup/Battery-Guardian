# Testing

What is tested, what is not, and how to run it. The point of this page is that the
gaps are written down: a test suite whose limits are unstated gets trusted for more
than it does.

## Running the tests

Android, from `Android/`:

```
./gradlew testDebugUnitTest
```

Windows, from the repository root:

```
dotnet test Windows/BatteryGuardian.slnx
```

Both run in CI on every push to `main` and on every pull request that touches the
relevant platform. Neither runs on a release tag for the Android AAB workflow - that
build is signed and published, not tested; see the note at the end.

## What is covered

**The rule engine, on both platforms.** `ThresholdMonitor` and `ThresholdPair` are
tested with the same table of cases on Android and Windows: a reading exactly at the
level, the hysteresis margin, a tight pair, an inverted pair, a pair closer than the
minimum gap, and a reading outside 0..100. These are the tests that matter most,
because everything else in the app is downstream of that classification.

**The battery report.** Zone boundaries, the day count, the drain rate, time to empty
and the wear estimate, including a one-entry history and a zero-length span. Midpoint
rounding is pinned on both sides so the two platforms cannot drift apart.

**Quiet hours and snooze.** The pure evaluator on both platforms, plus the mapping
from stored settings to a schedule.

**The smart plug.** The decision table - when to switch, when to leave it alone, and
what to do when the relay state cannot be read.

**The local key.** Sixteen-character and hex forms, and the three inputs that must be
refused.

**Settings validation.** The pair the settings screen must refuse, on both platforms,
including the 95/93 case that used to silence the app.

## What is not covered

Stated plainly, because these are the places a bug will survive CI:

- **No instrumented tests.** `Android/app/src/androidTest` does not exist. Nothing
  exercises a real device, a real notification, the widget, or a real service
  lifecycle. The `testInstrumentationRunner` and `androidTestImplementation` entries
  in `build.gradle.kts` are there for when that changes, and no workflow would run
  them yet.
- **No UI automation on either platform.** `MainWindow` has no tests at all, so the
  repeat-interval timer and the resume-from-sleep path are unproven - the latter is
  why a cross-thread crash on every wake went unnoticed.
- **No test crosses midnight.** The day count and the `365 / days` wear scaling are
  therefore unpinned in the only case where they are interesting.
- **The sleep rule is guarded by name, not by behaviour.** `SleepContractTest` looks
  for settings fields called `BeforeShutdown` or `BeforeSleep`; a restore path with a
  different name would pass. It catches a regression, not a redesign.
- **The smart plug against real hardware.** The protocol is tested against a fake
  device; whether a particular Tuya plug answers is not.

## Rules for adding a test

A test must fail when the behaviour it describes is removed. These have all happened
in this repository and are worth naming:

- Asserting a value the test itself supplied, so deleting the production constant
  changes nothing.
- Asserting "is not negative" against a default of zero, which passes when the formula
  is deleted.
- Asserting that a field exists rather than that it is used.
- Writing the test from the code instead of from the requirement, which certifies
  whatever the code happens to do - including a bug.

If a test cannot fail, it is worse than no test: it reports safety that is not there.
