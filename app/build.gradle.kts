plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.harsh.drivedeck"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.harsh.drivedeck"
        minSdk = 29
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    // One fixed key, so every new build installs over the old one (settings kept).
    signingConfigs {
        create("shared") {
            storeFile = file("drivedeck.keystore")
            storePassword = "drivedeck"
            keyAlias = "drivedeck"
            keyPassword = "drivedeck"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("shared")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}
