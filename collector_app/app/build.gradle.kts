plugins {
    id("com.android.application")
}

android {
    namespace = "org.openfyt.collector"
    compileSdk = 36

    defaultConfig {
        applicationId = "org.openfyt.collector"
        minSdk = 29
        targetSdk = 29
        versionCode = 4
        versionName = "0.2.2"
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

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        // targetSdk 29 потрібен для requestLegacyExternalStorage на Android 10;
        // застосунок не публікується в Google Play.
        disable += "ExpiredTargetSdkVersion"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
