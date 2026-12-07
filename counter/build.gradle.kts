// Lens counter: its own Gradle build, built with: ./gradlew -p counter assembleRelease
plugins {
    id("com.android.application") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.4.0"
}

android {
    namespace = "com.vadila.lenscount"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.vadila.lenscount"
        minSdk = 26
        targetSdk = 34
        versionCode = 4
        versionName = "1.3"
    }

    signingConfigs {
        create("release") {
            storeFile = file("../app/release.jks")
            storePassword = "vadila2026"
            keyAlias = "downloader"
            keyPassword = "vadila2026"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    // FileProvider: hands the camera app a file to write the photo into
    implementation("androidx.core:core:1.13.1")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
