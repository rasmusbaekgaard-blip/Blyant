plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dk.blyant.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "dk.blyant.app"
        minSdk = 30
        targetSdk = 34
        val run = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionCode = run + 1
        versionName = "2.0.$run"
    }

    // Fast nøgle, så nye versioner kan installeres oven på de gamle.
    signingConfigs {
        getByName("debug") {
            storeFile = file("blyant-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.print:print:1.0.0")
}
