# 8. Put the shared rules in a Rust core

Date: 2026-12-19

## Status

Accepted. Supersedes nothing.

## Context

Battery Guardian ships as two applications - Android in Kotlin, Windows in C# - with
the same product rules written once in each. Both codebases carry a comment saying
"direct port of" the other, which is an accurate description of the risk: two
implementations of one rule, maintained by hand.

That risk materialised repeatedly. In the month before this decision, three bugs
reached releases that were, in each case, the two copies disagreeing: midpoint
rounding, when a failed plug switch is reported, and how many days a history covers.

The alternatives considered:

1. **Keep both copies, share a test vector file.** Cheap, catches drift after the
   fact, but leaves two implementations to keep in step and does not stop the drift
   from being written.
2. **Write the rules in Rust and call them from both.** One implementation, one set
   of semantics, verified by one test suite and by the shared vectors.
3. **Rewrite the whole applications in Rust.** Rejected: roughly 5,200 lines of the
   two codebases are WPF, tray icons, toasts, TTS, Android services and widgets.
   Rust has no equivalent, so this would mean replacing every platform integration
   that already works, for no gain the user could see.

## Decision

Option 2, for the rule layer only: thresholds, alerts, quiet hours, history analysis
and plug decisions. The core is a dependency-free Rust library with a C ABI, plus a
JSON file of test vectors that every platform runs.

The boundary is deliberate: pure functions over numbers, no I/O, no clock, no threads,
no platform types. Everything with a side effect - notifications, sockets, the
registry, the widget - stays in the platform code.

## Consequences

- The rules can no longer disagree between platforms, because there is one
  implementation.
- A new platform gets the rules by binding to the C ABI rather than by porting.
- The build gains a toolchain: `cargo` in CI, the NDK for Android, and a DLL to ship
  on Windows. That is a real cost and it is accepted for the correctness.
- The message text stays in each platform's resource files. The core returns which
  alert applies, not what it says.
- The Tuya protocol is deliberately out of scope. It is published as a Java/.NET
  library for other people to use, and turning it into a Rust library with JNI
  wrappers would make it harder for its users, not easier.
