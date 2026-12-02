# Code review protocol

Every change goes through an independent review before it reaches `main`. This is
not optional and not a formality: the two most expensive defects in this project's
history — a settings screen whose headings did nothing, and a report that drew bars
nobody could interpret — both passed a green build and a full test suite.

## The rule

1. **A reviewer that did not write the code reads it.** The author's own reading
   does not count; the author knows what they meant, which is exactly why they miss
   what they wrote.
2. **The reviewer is read-only.** It reports findings; it does not fix, commit or
   push. A reviewer that can change code starts defending its own changes.
3. **Every finding is resolved or explicitly accepted**, with the reason written
   down. "Ignored" is not a resolution.
4. **Tests are reviewed as code.** A test that would pass against a broken
   implementation is worse than no test, because it certifies the bug.
5. **Nothing merges while a blocker is open.**

## What the reviewer is asked for

- File and line for every finding, what is wrong, and why it matters.
- Severity: BLOCKER, MAJOR, MINOR.
- A verdict: ship, fix blockers first, or do not ship.
- Silence about code that is correct. A padded report hides the real findings.

## What is checked, at minimum

- **Threading**: work off the UI thread, and results that arrive after the screen
  is gone.
- **Resource lifetimes**: anything opened must be closed on every path, including
  the ones that only happen when something else failed.
- **Untrusted input**: anything downloaded, parsed or read from a file is validated
  and refused, never trusted.
- **Failure behaviour**: what the user sees when the network, the file or the
  hardware is not there.
- **The two implementations agree**: Windows and Android compute the same numbers
  from the same data, or the difference is deliberate and documented.
- **Tests assert meaning**: a value that matters is checked for its value, not for
  being non-null.

## After the review

Findings and their resolutions go in the changelog entry for the release that
carries the fix, so the next reader can see what was wrong and what changed.
