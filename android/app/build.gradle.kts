plugins {
    id("com.android.application")
}

android {
    namespace = "com.carlife.mirror"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.carlife.mirror"
        // Trusted displays, INJECT_EVENTS and AudioPolicy loopback exist from Android 13.
        minSdk = 33
        targetSdk = 37
        versionCode = 1
        versionName = "1.0.0"
        // Wireless transport (hotspot beacon, car Wi-Fi, Bluetooth auto-start) is always on in this build.
        buildConfigField("boolean", "WIRELESS_BETA", "true")
    }

    buildFeatures {
        buildConfig = true
        aidl = true
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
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
}

dependencies {
    implementation("androidx.annotation:annotation:1.8.1")
    testImplementation("junit:junit:4.13.2")
}
