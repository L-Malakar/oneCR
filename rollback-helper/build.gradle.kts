import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import java.util.Properties

// oneCR Rollback Helper 2.0 (v0.3.23) — the visible guide that walks a
// rollback across oneCR's uninstall.
//
// The v0.3.13–v0.3.21 helper was an invisible automaton: silent, iconless,
// self-deleting, dancing in the background — and when its automation
// stalled the user saw "App not found" and nothing else. Helper 2.0 is the
// opposite on every axis: a launcher icon you can find after oneCR is gone,
// a four-step checklist with ONE BUTTON PER STEP, live state from the
// system's own package broadcasts, and nothing — nothing — happens without
// a tap (docs/ROLLBACK-PLAN.md, Way A).
//
// Deliberately dependency-free (no AndroidX, no Compose): one activity, one
// provider, one receiver. The APK also rides inside the main app's assets
// (app/src/main/assets/oneCR-rollback-helper.apk) so the guided way can be
// offered offline.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// Same local keystore pattern as :app — every shipped artifact one key.
val keystoreProperties = Properties().apply {
    val f = rootProject.file(".signing/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val hasReleaseKeystore = keystoreProperties.isNotEmpty()

android {
    namespace = "com.lmalakar.onecr.rollbackhelper"

    compileSdk = 35

    defaultConfig {
        // Same applicationId as the retired v1.x helper: installing Helper
        // 2.0 cleanly replaces any leftover from v0.3.13–v0.3.21.
        applicationId = "com.lmalakar.onecr.rollbackhelper"
        minSdk = 26
        targetSdk = 35
        // v2.0 (versionCode 7): the rebuild for v0.3.23 — visible guide,
        // user-paced steps, holds APK + backup in its own storage.
        versionCode = 7
        versionName = "2.0"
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

// Bundling for :app — the main app offers the helper install offline from
// its assets. Run from the repo root:
//   ./gradlew :rollback-helper:exportReleaseApk   (then build :app)
val exportHelperApk = tasks.register<Copy>("exportReleaseApk") {
    dependsOn("assembleRelease")
    from(layout.buildDirectory.file("outputs/apk/release/rollback-helper-release.apk"))
    into(rootProject.file("app/src/main/assets"))
    rename { "oneCR-rollback-helper.apk" }
}
