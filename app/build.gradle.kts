plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.adrielggmotion.toolbox"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.adrielggmotion.toolbox"
        minSdk = 31
        targetSdk = 36
        // Keep in step with BuildInfo in Core.kt and with tools/build.sh.
        versionCode = 17
        versionName = "1.15"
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
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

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
