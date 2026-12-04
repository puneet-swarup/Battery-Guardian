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

Kept: the translations themselves. Hindi and Tamil were produced for 2.7.0 and are
reused as `values-hi/` and `values-ta/`.

## Rules

1. No user-visible string is written in code or in a layout. It goes in the resource
   file, in every language, or the build fails.
2. A missing translation falls back to English by the platform's own mechanism. No
   custom fallback code.
3. The language picker lists only languages that actually ship. Offering a language
   with no file is how 2.7.0 lied to the user.
4. Adding a language means adding `values-<lang>/strings.xml` and a row in the
   picker. Nothing else.
