import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    // AGP 9.x provides built-in Kotlin support - do NOT apply org.jetbrains.kotlin.android.
    id("com.android.application")
}

/**
 * Derives the app version from the git tag so the Android build stays in sync
 * with the Windows release (which uses MinVer with the same "v" prefix).
 *
 * Resolution order:
 *   1. The exact tag on HEAD (e.g. v1.2.3 on a tagged commit).
 *   2. The nearest reachable tag (e.g. v1.2.3-4-gabc1234 -> 1.2.3).
 *   3. Fallback "1.0.0" when git is unavailable (e.g. a source zip).
 *
 * versionCode is derived as major*10000 + minor*100 + patch, which is
 * monotonically increasing as long as the semantic version increases.
 */
data class AppVersion(val name: String, val code: Int)

fun resolveAppVersion(): AppVersion {
    val fallback = AppVersion("1.0.0", 1)
    return try {
        val process = ProcessBuilder("git", "describe", "--tags", "--always", "--dirty")
            .directory(rootProject.projectDir)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText().trim()
        process.waitFor()
        if (output.isEmpty()) return fallback

        // Strip a leading "v" and any -N-gHASH or -dirty suffix.
        val cleaned = output.removePrefix("v").substringBefore("-")
        val parts = cleaned.split(".")
        if (parts.isEmpty()) return fallback

        val major = parts.getOrNull(0)?.toIntOrNull() ?: return fallback
        val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val patch = parts.getOrNull(2)?.toIntOrNull() ?: 0

        val name = "$major.$minor.$patch"
        val code = major * 10000 + minor * 100 + patch
        AppVersion(name, code)
    } catch (t: Throwable) {
        fallback
    }
}

val appVersion = resolveAppVersion()
val releaseStoreFile = System.getenv("BG_STORE_FILE")
val hasReleaseSigning = !releaseStoreFile.isNullOrBlank()

android {
    namespace = "com.puneet.batteryguardian"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.puneet.batteryguardian"
        minSdk = 28          // Android 9 (Pie)
        targetSdk = 36       // AGP 9 defaults targetSdk to compileSdk; declared explicitly
        versionCode = appVersion.code
        versionName = appVersion.name

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)   // use an ABSOLUTE path in CI
                storePassword = System.getenv("BG_STORE_PASSWORD")
                keyAlias      = System.getenv("BG_KEY_ALIAS")
                keyPassword   = System.getenv("BG_KEY_PASSWORD")

                require(storePassword != null) { "BG_STORE_PASSWORD not set" }
                require(keyAlias != null)      { "BG_KEY_ALIAS not set" }
                require(keyPassword != null)   { "BG_KEY_PASSWORD not set" }
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled   = true
            isShrinkResources = true
            isDebuggable      = false          // explicit; default is already false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            // Enables AGP's built-in JaCoCo coverage for unit tests.
            // Run: gradle createDebugUnitTestCoverageReport
            enableUnitTestCoverage = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        // Required by Robolectric so unit tests can access merged resources,
        // the manifest and Android framework shadows.
        unitTests.isIncludeAndroidResources = true
    }
}


// ---- The shared Rust core -------------------------------------------------
//
// The rules live in ../../core and are compiled into a native library. Two builds
// are needed:
//
//  * one for the host, so the JVM unit tests can load it - they run on the build
//    machine, not on a device, and a test that cannot load the library proves
//    nothing;
//  * one per Android ABI, which Gradle packages from src/main/jniLibs.
//
// The ABI builds are done by core/build-android.sh in CI, which has the NDK
// environment set up; doing it from Gradle would duplicate that setup.
val coreDir = rootProject.file("../core")
val hostLibraryDir = File(coreDir, "target/release")

val cargoBuildHost by tasks.registering(Exec::class) {
    description = "Builds the shared core for this machine, for the unit tests."
    workingDir = coreDir
    // --features jni is essential: the JNI entry points are behind that feature,
    // and without it the library builds with the C ABI only. The tests then load it
    // successfully and fail on the first native call with UnsatisfiedLinkError,
    // which looks like a path problem and is not.
    commandLine("cargo", "build", "--release", "--features", "jni")
    // Only rebuild when the sources changed.
    inputs.dir(File(coreDir, "src"))
    inputs.file(File(coreDir, "Cargo.toml"))
    outputs.dir(hostLibraryDir)
}

tasks.withType<Test>().configureEach {
    dependsOn(cargoBuildHost)

    // The absolute path of the built library. java.library.path is not reliable in
    // a forked test worker, so the loader is told exactly where the file is - as a
    // property and as an environment variable, because the property alone did not
    // reach the worker.
    // The name differs per host, and hardcoding the Linux one made `gradlew test`
    // impossible on Windows and macOS - which matters, because the Windows app is a
    // first-class target in this repo.
    val hostLibraryName = when {
        org.gradle.internal.os.OperatingSystem.current().isWindows -> "batteryguardian_core.dll"
        org.gradle.internal.os.OperatingSystem.current().isMacOsX -> "libbatteryguardian_core.dylib"
        else -> "libbatteryguardian_core.so"
    }
    val library = File(hostLibraryDir, hostLibraryName)
    systemProperty("batteryguardian.core.path", library.absolutePath)
    environment("BATTERYGUARDIAN_CORE_PATH", library.absolutePath)
    // Belt and braces: jvmArgs reaches the forked worker even when the property map
    // does not.
    jvmArgs("-Dbatteryguardian.core.path=${library.absolutePath}")

    // Fail with the real reason rather than a hundred UnsatisfiedLinkErrors.
    doFirst {
        check(library.exists()) {
            "the shared core was not built: ${library.absolutePath} is missing. " +
                "cargoBuildHost should have produced it."
        }
        // The task's declared output is the whole cargo directory, which Gradle cannot
        // tell apart from a build without the jni feature. A library with no JNI
        // symbols loads and then fails on the first native call, which reads like a
        // path problem and is not one.
        val symbols = ProcessBuilder("nm", "-D", "--defined-only", library.absolutePath)
            .redirectErrorStream(true)
            .start()
            .inputStream.bufferedReader()
            .readText()
        check(symbols.contains("Java_com_puneet_batteryguardian_core_BatteryCore_")) {
            "${library.absolutePath} has no JNI symbols. Rebuild it with " +
                "cargo build --release --features jni."
        }
    }
}

// AGP 9 replaces android.kotlinOptions with this top-level block.
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.preference:preference-ktx:1.2.1")

    // Coroutines for background work (update checks etc.)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Tuya LAN protocol, from the SDK's published release. The SDK is not on
    // Maven yet, so the AAR is vendored; replacing this line with a coordinate
    // is the only change needed once it is. Update with:
    //   curl -L -o app/libs/tuya-lan-<version>.aar \
    //     https://github.com/puneet-swarup/tuya-lan-sdk/releases/download/v<version>/tuya-lan-v<version>.aar
    implementation(files("libs/tuya-lan-3.0.0.aar"))

    // Unit testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("io.mockk:mockk:1.13.12")
    // Robolectric lets JVM unit tests exercise Android framework classes
    // (SharedPreferences, Context, notifications) without a device.
    testImplementation("org.robolectric:robolectric:4.14.1")

    // Robolectric 4.14.1 bundles an ASM that cannot read class files produced by
    // JDKs newer than 21, and fails every instrumented test with
    // "Unsupported class file major version" - in tests that have nothing to do
    // with the code being blamed. A newer ASM on the test classpath fixes it
    // without changing the JDK the build runs on. Gradle keeps the highest
    // version, so this wins over Robolectric's own copy.
    testImplementation("org.ow2.asm:asm:9.9.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    // FragmentScenario for Robolectric fragment tests.
    debugImplementation("androidx.fragment:fragment-testing:1.8.5")
    // Instrumented testing
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
}

// An APK without the native library starts, shows a notification and then fails every
// rule. Nothing else in the build notices, so this does.
val checkNativeLibraryIsPackaged by tasks.registering {
    description = "Fails if the native core is not in jniLibs, which the APK needs."
    val jniLibs = file("src/main/jniLibs")
    doLast {
        val found = jniLibs.walkTopDown()
            .filter { it.name == "libbatteryguardian_core.so" }
            .count()
        check(found >= 1) {
            "src/main/jniLibs has no libbatteryguardian_core.so. The APK would ship " +
                "without the shared core and every rule would fail at runtime. Run " +
                "core/build-android.sh with ANDROID_NDK_HOME set."
        }
    }
}

tasks.named("preBuild").configure { dependsOn(checkNativeLibraryIsPackaged) }
