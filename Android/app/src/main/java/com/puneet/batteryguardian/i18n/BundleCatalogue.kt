package com.puneet.batteryguardian.i18n

/**
 * The languages the app offers to download.
 *
 * Deliberately a plain list rather than a server call: the app has to show the
 * picker before it has downloaded anything, and a language list that depends on
 * the network would be empty exactly when the network is.
 *
 * The files live outside the APK. Any host works - these point at the repository
 * so a translation can be corrected without shipping a new build.
 */
data class OfferedLanguage(
    val locale: String,
    /** Name in the language itself, which is what a user looks for. */
    val displayName: String,
    /** English name, for the summary line. */
    val englishName: String,
    val url: String,
)

object BundleCatalogue {

    private const val BASE =
        "https://raw.githubusercontent.com/puneet-swarup/Battery-Guardian/main/translations"

    val languages: List<OfferedLanguage> = listOf(
        OfferedLanguage("hi-IN", "हिन्दी", "Hindi", "$BASE/hi-IN.json"),
        OfferedLanguage("ta-IN", "தமிழ்", "Tamil", "$BASE/ta-IN.json"),
        OfferedLanguage("te-IN", "తెలుగు", "Telugu", "$BASE/te-IN.json"),
        OfferedLanguage("bn-IN", "বাংলা", "Bengali", "$BASE/bn-IN.json"),
        OfferedLanguage("mr-IN", "मराठी", "Marathi", "$BASE/mr-IN.json"),
        OfferedLanguage("kn-IN", "ಕನ್ನಡ", "Kannada", "$BASE/kn-IN.json"),
        OfferedLanguage("ml-IN", "മലയാളം", "Malayalam", "$BASE/ml-IN.json"),
        OfferedLanguage("gu-IN", "ગુજરાતી", "Gujarati", "$BASE/gu-IN.json"),
        OfferedLanguage("pa-IN", "ਪੰਜਾਬੀ", "Punjabi", "$BASE/pa-IN.json"),
        OfferedLanguage("or-IN", "ଓଡ଼ିଆ", "Odia", "$BASE/or-IN.json"),
    )

    fun find(locale: String): OfferedLanguage? =
        languages.firstOrNull { it.locale.equals(locale, ignoreCase = true) }
}
