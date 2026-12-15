import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

// iOS SQLCipher (Architecture §7): one hash-verified official archive in the git-ignored build/third-party, shared by
// cinterop, the Kotlin/Native test executables and the Xcode app. There is no fallback to the system SQLite.
val sqlcipherXcframework = "build/third-party/SQLCipher.swift-4.10.0/Sources/SQLCipher/SQLCipher.xcframework"
val sqlcipherIosSlice = rootProject.layout.projectDirectory.dir("$sqlcipherXcframework/ios-arm64_x86_64-simulator").asFile.path
// iPhone device slice for iosArm64 (spec §10.2); verified by the same setup script.
val sqlcipherIosDeviceSlice = rootProject.layout.projectDirectory.dir("$sqlcipherXcframework/ios-arm64").asFile.path
val setupSqlcipherIos by tasks.registering(Exec::class) {
    description = "Download/verify the pinned SQLCipher.swift 4.10.0 Community archive (fails on hash mismatch)."
    workingDir = rootProject.projectDir
    commandLine("bash", "scripts/setup-sqlcipher-ios.sh")
    inputs.file(rootProject.file("scripts/setup-sqlcipher-ios.sh"))
    outputs.dir(sqlcipherIosSlice)
    outputs.dir(sqlcipherIosDeviceSlice)
    // Every build re-verifies the archive and every consumed input; an unchanged output directory is not proof.
    outputs.upToDateWhen { false }
}

// iOS whisper.cpp (spec §10.4, M4): scripts/setup-whisper-ios.sh builds a hash-pinned static libwhisper.a xcframework and
// headers into build/third-party/whisper. Wired only once the M4 files (cinterop def, setup script) are present, so this
// branch builds before the M4 branch is merged.
val whisperDef = project.file("src/nativeInterop/cinterop/whisper.def")
val whisperEnabled = whisperDef.exists() && rootProject.file("scripts/setup-whisper-ios.sh").exists()
val whisperRoot = rootProject.layout.projectDirectory.dir("build/third-party/whisper").asFile.path
val whisperHeaders = "$whisperRoot/headers"
val whisperSlices = mapOf("iosX64" to "$whisperRoot/whisper.xcframework/ios-x86_64-simulator",
    "iosArm64" to "$whisperRoot/whisper.xcframework/ios-arm64")
val whisperLinkerOpts = listOf("-lwhisper", "-framework", "Foundation", "-framework", "Metal", "-framework", "Accelerate", "-lc++")
val setupWhisperIos by tasks.registering(Exec::class) {
    description = "Build/verify the pinned whisper.cpp v1.8.2 xcframework and ggml-small-q5_1 model (fails on hash mismatch)."
    enabled = whisperEnabled
    workingDir = rootProject.projectDir
    commandLine("bash", "scripts/setup-whisper-ios.sh")
    outputs.upToDateWhen { false }
}
val makeWhisperFixture by tasks.registering(Exec::class) {
    description = "Synthetic Korean test question for WhisperSpeechToTextTest (git-ignored build/test-fixtures)."
    enabled = whisperEnabled
    workingDir = rootProject.projectDir
    commandLine("bash", "scripts/make-whisper-fixture.sh")
}

kotlin {
    androidTarget {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    // Intel(x86_64) host: automated tests run on the iosX64 Simulator only (Architecture G1). iosArm64 is added for
    // installing on a real iPhone (spec §10.2, 2026-11-25 decision); its test binaries are built but never run here.
    listOf(iosX64() to sqlcipherIosSlice, iosArm64() to sqlcipherIosDeviceSlice).forEach { (target, slice) ->
        target.compilations.getByName("main").cinterops.create("sqlcipher") {
            defFile(project.file("src/nativeInterop/cinterop/sqlcipher.def"))
            compilerOpts("-F$slice", "-DSQLITE_HAS_CODEC=1")
        }
        // The Kotlin/Native test executables dlopen the framework from the verified build directory; the app embeds it.
        target.binaries.getTest("DEBUG").linkerOpts("-F$slice", "-framework", "SQLCipher", "-rpath", slice)
        if (whisperEnabled) {
            target.compilations.getByName("main").cinterops.create("whisper") {
                defFile(whisperDef)
                compilerOpts("-I$whisperHeaders")
            }
            // Static archive: linked into executables (tests here, the app in Xcode), never into the static framework.
            target.binaries.getTest("DEBUG").linkerOpts(listOf("-L${whisperSlices.getValue(target.name)}") + whisperLinkerOpts)
        }
        target.binaries.framework {
            baseName = "ComposeApp"
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(libs.kotlinx.datetime)
            implementation(libs.kotlinx.coroutines.core)
            // Approved HTTP client, used only by carefull/qa/llm (allow-list in scripts/check-network-capability.sh).
            implementation(libs.ktor.client.core)
        }
        if (whisperEnabled) {
            iosMain.get().kotlin.srcDir("src/iosWhisper/kotlin")
            iosTest.get().kotlin.srcDir("src/iosWhisperTest/kotlin")
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.sqlcipher.android)
            implementation(libs.androidx.sqlite)
            implementation(libs.ktor.client.okhttp)
            // Kakao login (user API only: access token for our relay). Native app key from android-secrets.properties.
            implementation(libs.kakao.user)
        }
        // The shared adapter contract suite (commonTest) must also run on the emulator against the encrypted store.
        // A srcDir is used instead of dependsOn(): a manual dependsOn disables the default source-set hierarchy and
        // detaches iosMain from iosX64Main.
        androidInstrumentedTest.get().kotlin.srcDir("src/commonTest/kotlin")
        androidInstrumentedTest.dependencies {
            implementation(libs.androidx.test.runner)
            implementation(libs.androidx.test.ext.junit)
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock) // the shared relay tests (commonTest) use MockEngine
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
    }
}

tasks.matching { it.name.startsWith("cinteropSqlcipher") }.configureEach { dependsOn(setupSqlcipherIos) }
tasks.matching { it.name.startsWith("cinteropWhisper") }.configureEach { dependsOn(setupWhisperIos) }
tasks.matching { it.name == "iosX64Test" }.configureEach { if (whisperEnabled) dependsOn(makeWhisperFixture) }

// The Core ML embedder test reads build/app-assets (scripts/build-rag-bundle.py, scripts/build-coreml-e5.py) from the
// repository; the Simulator test process gets the path through the SIMCTL_CHILD_ environment.
tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest>().configureEach {
    environment("SIMCTL_CHILD_CAREFULL_REPO", rootProject.projectDir.absolutePath)
    environment("CAREFULL_REPO", rootProject.projectDir.absolutePath)
}

// Android build secrets: the voice Q&A relay host and install token and the Kakao native app key, from the git-ignored
// android-secrets.properties (scripts/write-android-secrets.sh, from iosApp/iosApp/Secrets.xcconfig) or the environment.
// Missing values stay empty: Q&A answers "지금은 답할 수 없어요" and the login button reports "not available" (as on iOS).
val androidSecrets = Properties().apply {
    rootProject.file("android-secrets.properties").takeIf { it.exists() }?.reader()?.use { load(it) }
}
fun androidSecret(name: String): String = (androidSecrets.getProperty(name) ?: System.getenv(name) ?: "").trim()
fun buildConfigString(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "carefull"
    compileSdk = 35

    defaultConfig {
        applicationId = "carefull.foundation.dev"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-foundation"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        val relayHost = androidSecret("CAREFULL_RELAY_HOST")
        val kakaoKey = androidSecret("KAKAO_NATIVE_APP_KEY")
        buildConfigField("String", "CAREFULL_RELAY_URL", buildConfigString(if (relayHost.isEmpty()) "" else "https://$relayHost"))
        buildConfigField("String", "CAREFULL_RELAY_TOKEN", buildConfigString(androidSecret("CAREFULL_RELAY_TOKEN")))
        buildConfigField("String", "KAKAO_NATIVE_APP_KEY", buildConfigString(kakaoKey))
        // Kakao returns to the app through kakao<native app key>://oauth; without a key a harmless placeholder scheme is
        // registered, never the bare "kakao" (same rule as the iOS KAKAO_URL_SCHEME).
        manifestPlaceholders["kakaoScheme"] = if (kakaoKey.isEmpty()) "carefull-kakao-unset" else "kakao$kakaoKey"
    }
    // Release signing: keystore.properties lives outside the repo (CAREFULL_KEYSTORE_PROPERTIES, default
    // ~/carefull-release/keystore.properties). Without it the release build stays unsigned.
    val keystoreProps = Properties().apply {
        val f = File(System.getenv("CAREFULL_KEYSTORE_PROPERTIES") ?: "${System.getProperty("user.home")}/carefull-release/keystore.properties")
        if (f.exists()) f.reader().use { load(it) }
    }
    signingConfigs {
        if (keystoreProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        getByName("release") { signingConfigs.findByName("release")?.let { signingConfig = it } }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
