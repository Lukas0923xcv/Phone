import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The version code is the number of commits. It only ever grows, so Android
// accepts every newer build as an update and never asks for an uninstall,
// which would throw away the launcher's own layout.
val commitCount: Int = runCatching {
    providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }
        .standardOutput.asText.get().trim().toInt()
}.getOrDefault(1)

// CI writes this file from the KEYSTORE_BASE64 secret. Without it the release
// build stays unsigned and is not published.
val releaseKeystore = rootProject.file("release.jks")
// Trimmed, so that a secret pasted with a line break at its end still opens the keystore.
val releaseKeystorePassword: String? = System.getenv("KEYSTORE_PASSWORD")?.trim()

android {
    namespace = "io.github.lukas0923xcv.phonelauncher"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.lukas0923xcv.phonelauncher"
        minSdk = 33
        targetSdk = 36
        versionCode = commitCount
        versionName = "1.0.$commitCount"
    }

    signingConfigs {
        if (releaseKeystore.exists()) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = releaseKeystorePassword
                keyAlias = "phonelauncher"
                keyPassword = releaseKeystorePassword
            }
        }
    }

    buildTypes {
        release {
            // No code shrinking: the release build runs exactly the code that
            // the tests exercise.
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            // A debug build can sit next to the release build on one phone.
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = false
        textReport = true
        // Version nags about SDK and plugin releases are not defects in the app.
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "OldTargetApi")
        // The German texts use Swiss spelling ("Schliessen"), which the spell check takes for typos.
        disable += "Typos"
        // Asks for plural forms on texts whose number is fixed, such as "three times".
        disable += "PluralsCandidate"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    // The JSON and XML parsers that Android ships in the framework, for JVM unit tests.
    testImplementation("org.json:json:20250517")
    testImplementation("net.sf.kxml:kxml2:2.3.0")
}
