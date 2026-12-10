plugins {
    id("com.android.application")
    // No Kotlin plugin here: AGP 9 has built-in Kotlin support (see the root build.gradle.kts).
}

android {
    namespace = "com.gameadshield"

    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.gameadshield" // kept so the app still installs over earlier builds
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "2.0"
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
    // Kotlin's jvmTarget follows compileOptions.targetCompatibility automatically with built-in Kotlin.
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
