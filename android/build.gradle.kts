buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        // Версия Kotlin задаётся здесь: AGP берёт KGP из classpath скрипта.
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.20")
    }
}

plugins {
    id("com.android.application") version "9.4.1" apply false
}
