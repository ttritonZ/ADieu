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
        versionCode = 4
        versionName = "2.2"
    }

    // Stable signing: the same key on every build, so new versions install over old ones and the app can be
    // registered with Google (see docs/RELEASING.md). The key comes from environment variables, which the
    // GitHub workflow sets from repository secrets. Without them, builds are signed with the debug key so
    // local builds still work, but that key differs from machine to machine.
    val keystorePath: String? = System.getenv("ADIEU_KEYSTORE_FILE")
    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("ADIEU_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ADIEU_KEY_ALIAS")
                keyPassword = System.getenv("ADIEU_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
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
