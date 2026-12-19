# The shared core

The rules Battery Guardian runs on - where a reading sits against a pair of levels,
which alert applies, whether the relay should switch, what a history of readings
means - live in one place: `core/`, a Rust library with no dependencies.

## Why

The same rules were written twice, once in Kotlin for Android and once in C# for
Windows, and the two copies drifted. In the month before this was written, that
produced three bugs that reached releases:

| bug | what happened |
|---|---|
| rounding | the same history averaged 81 on Android and 80 on Windows, because Kotlin rounds half up and C# rounds to even |
| plug failures | Android only told the user a plug switch had failed while they were snoozed; Windows told them either way |
| day count | the two disagreed about how many days a history covered, which changes the annual wear figure |

None of those was a mistake in either implementation. Each was two implementations of
one rule. That is the class of bug this removes.

## What is in it

| module | what it decides |
|---|---|
| `threshold` | which band a reading is in, with hysteresis so a wobbling battery does not re-fire an alert or click a relay |
| `alert` | whether a high or low alert applies, given the band and whether the charger is connected |
| `quiet` | whether a moment falls inside a quiet-hours window, including one that spans midnight |
| `history` | averages, time in each zone, drain rate, time to empty, days covered, annual wear |
| `plug` | whether the relay should switch, from the band and the relay's last known state |

What is **not** in it: the message text. Each platform builds that from its own
resource file, because a core that returned English would put the strings back in
code, which is what made them untranslatable in the first place.

## What is wired

| rule | Android | Windows |
|---|---|---|
| thresholds, hysteresis, validation | yes | yes |
| alerts | yes | no |
| quiet hours | yes | no |
| plug decisions | yes | no |
| history analysis | no | no |

Thresholds went first on both platforms because they are upstream of everything else.
The rest follow the same pattern, one at a time, so a mistake in the wiring cannot
hide among several changed behaviours.

History is last because it returns a struct rather than a number: the JNI shape is
different (a packed return or an out-parameter), and that deserves its own review
rather than being folded in with three mechanical changes.

## How the platforms reach it

Every platform calls the same C ABI, declared in `core/include/batteryguardian_core.h`.
There is no generator and no serialisation: the values are plain numbers in
`#[repr(C)]` structs.

- **Windows** - `core.dll` next to the executable, called through `DllImport`.
- **Android** - `libbatteryguardian_core.so` per ABI in `jniLibs`, called through JNI.
- **Anything else** - link the static library, or call the C ABI.

## The rules, as data

`core/vectors/core_vectors.json` holds 41 cases: threshold classification including
the boundaries and the hysteresis, alert combinations, quiet windows on both sides of
midnight, relay decisions including an unreadable relay, and five history analyses
with every expected number written out.

Every platform runs that same file against its own binding. A platform that drifts
fails a test instead of shipping, which is the whole point of the exercise.

## Numbers

Measured in CI on every push (`cargo run --release --example bench`), analysing a
history of readings one every two minutes:

| readings | time per analysis |
|---|---|
| 100 | 0.9 µs |
| 1,000 | 6.7 µs |
| 5,000 | 32.3 µs |

The report is analysed on every screen open, and 5,000 readings is roughly a week of
a laptop in use. At 32 µs it is not measurable against the cost of drawing the
screen, which means the analysis can stay simple and readable rather than optimised.

The library is `no I/O, no clock, no threads, no allocation in the hot paths`, so it
also runs unchanged in a test on any machine.

## Building and testing

```
cd core
cargo test                 # 41 tests: 36 unit, 5 over the shared vectors
cargo clippy --all-targets -- -D warnings
cargo fmt --check
cargo run --release --example bench
```

CI runs all four, and cross-compiles for `aarch64-linux-android`,
`armv7-linux-androideabi`, `x86_64-linux-android` and Windows, so a target that stops
building is caught before a release rather than during one.

## What this does not do

- It does not replace the UI, the notifications, the tray, the widget or the socket.
  Those are platform work and stay where they are.
- It does not touch the Tuya protocol. That lives in the separately published SDK,
  which stays Java and .NET because that is what its users consume.
