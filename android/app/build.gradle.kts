import java.util.Properties

plugins {
    id("com.android.application")
}

// Release key lives outside the project: %USERPROFILE%\.android-keys\carlife-mirror-release.properties
val releaseProps = Properties().apply {
    val f = file("${System.getProperty("user.home")}/.android-keys/carlife-mirror-release.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.carlife.mirror"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.carlife.mirror"
        minSdk = 33
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        // 无线（热点/蓝牙自启）默认开启：方案里它是主路径之一，不再是"beta"。
        buildConfigField("boolean", "WIRELESS_BETA", "true")
    }

    buildFeatures {
        buildConfig = true
        aidl = true
    }

    signingConfigs {
        if (releaseProps.isNotEmpty()) {
            create("release") {
                storeFile = file(releaseProps.getProperty("storeFile"))
                storePassword = releaseProps.getProperty("storePassword")
                keyAlias = releaseProps.getProperty("keyAlias")
                keyPassword = releaseProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // 调试运输：与 PC 上的车机模拟器直连 TCP
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
        // smoke：debug 源码 + 独立 applicationId，可与 release 同机对照
        create("smoke") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".smoke"
            versionNameSuffix = "-smoke"
            matchingFallbacks += listOf("debug")
        }
    }

    sourceSets {
        getByName("smoke") {
            kotlin.srcDir("src/debug/java")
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
    // android.jar 在单测里是空壳（isReturnDefaultValues），需要真的 org.json
    testImplementation("org.json:json:20240303")
}