plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The nightly workflow gives each build a number. A nightly is an app of its own, so it installs next
// to the normal one and both keep their settings.
val nightly = providers.gradleProperty("nightly").orNull

android {
    namespace = "io.github.adrielggmotion.toolbox"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.adrielggmotion.toolbox"
        minSdk = 30
        targetSdk = 36
        // Keep in step with tools/build.sh.
        versionCode = nightly?.toInt() ?: 22
        versionName = "1.0.1"
    }

    signingConfigs {
        // Put your own key in tools/debug.keystore to always sign with the same one. It never goes
        // into git.
        // Without it, Android Studio uses the test key it makes for every computer.
        val key = rootProject.file("tools/debug.keystore")
        if (key.exists())
            getByName("debug") {
                storeFile = key
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        // Only the release workflow sets these. Without them, a release build stays unsigned.
        val file = System.getenv("SIGNING_KEY_FILE")
        if (!file.isNullOrEmpty())
            create("release") {
                storeFile = File(file)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (nightly != null) {
                applicationIdSuffix = ".nightly"
                versionNameSuffix = "-nightly.$nightly"
            }
        }
    }

    // Another name and another color, so you can tell the two icons apart.
    if (nightly != null) sourceSets.getByName("release").res.srcDir("src/nightly/res")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // Installed by hand, not from a store.
        disable += setOf("ExpiredTargetSdkVersion", "OldTargetApi")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
