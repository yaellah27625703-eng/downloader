// Vadila Remote — its own Gradle build, built with: ./gradlew -p remote assembleRelease
plugins {
    id("com.android.application") version "8.7.3"
}

android {
    namespace = "com.vadila.remote"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.vadila.remote"
        minSdk = 23
        targetSdk = 34
        versionCode = 11
        versionName = "1.10"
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
