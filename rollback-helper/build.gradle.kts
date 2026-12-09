import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import java.util.Properties

// oneCR Rollback Helper (v0.3.13) — the tiny second app the rollback sheet's
// "Helper app" way installs. Deliberately dependency-free (no AndroidX, no
// Compose): the whole feature is one activity, and the APK rides inside the
// main app's assets, so every kilobyte here is a kilobyte of download.

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// Same local keystore pattern as :app — when .signing/ exists the helper is
// signed with it too (irrelevant for installs, since the helper is its own
// applicationId, but it keeps every shipped artifact one key).
val keystoreProperties = Properties().apply {
    val f = rootProject.file(".signing/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val hasReleaseKeystore = keystoreProperties.isNotEmpty()

android {
    namespace = "com.lmalakar.onecr.rollbackhelper"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.lmalakar.onecr.rollbackhelper"
        minSdk = 26
        targetSdk = 35
        // v0.3.17: bumped so the automated build replaces any v1.2 helper
        // already installed (versionCode must be >= installed to be accepted).
        // v1.3 fixes the post-uninstall "App not found" stall and carries the
        // data-backup courier (the zip rides back into the reinstalled app).
        // v1.4 (v0.3.20): mirrors the courier zip into public Downloads after
        // the rollback lands (the second lifeline), retries the restore push
        // and stays alive 60 s so a large restore finishes first.
        // v1.5 (v0.3.21): installs the saved APK through a PackageInstaller
        // session (no content-URI grant race, no resolver — the "App not
        // found" class of failure is gone), and for pre-v0.3.17 targets it
        // keeps the courier copy alive instead of self-deleting (the later
        // update's automatic restore needs it).
        versionCode = 6
        versionName = "1.5"
        resourceConfigurations += listOf("en")
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // No resources, no reflection, no multi-dex surface — R8 shrinks
            // the (auto-added) Kotlin stdlib down to the classes in use.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = if (hasReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
    }
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

/**
 * v0.3.13: the main app bundles this module's release APK under
 * app/src/main/assets/oneCR-rollback-helper.apk so the rollback sheet can
 * offer the helper way offline. The copy is wired into :app's asset merge
 * (see app/build.gradle.kts) — building :app alone still produces a complete
 * release APK.
 */
val exportHelperApk = tasks.register<Copy>("exportReleaseApk") {
    dependsOn("assembleRelease")
    from(layout.buildDirectory.file("outputs/apk/release/rollback-helper-release.apk"))
    into(rootProject.file("app/src/main/assets"))
    rename { "oneCR-rollback-helper.apk" }
}
