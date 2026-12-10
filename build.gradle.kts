// Android Gradle Plugin 9 compiles Kotlin itself ("built-in Kotlin"), so there is no separate
// org.jetbrains.kotlin.android plugin any more. The classpath line below only chooses WHICH Kotlin
// version AGP uses. Delete the whole buildscript block to fall back to the version bundled with AGP.
buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
    }
}

plugins {
    id("com.android.application") version "9.5.3" apply false
}
