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
        }
        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.sqlcipher.android)
            implementation(libs.androidx.sqlite)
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
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

tasks.matching { it.name.startsWith("cinteropSqlcipher") }.configureEach { dependsOn(setupSqlcipherIos) }

// The Core ML embedder test reads build/app-assets (scripts/build-rag-bundle.py, scripts/build-coreml-e5.py) from the
// repository; the Simulator test process gets the path through the SIMCTL_CHILD_ environment.
tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest>().configureEach {
    environment("SIMCTL_CHILD_CAREFULL_REPO", rootProject.projectDir.absolutePath)
    environment("CAREFULL_REPO", rootProject.projectDir.absolutePath)
}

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
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
