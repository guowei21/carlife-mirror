// AGP 9.4.1 内置 Kotlin 2.2.10；这里显式用 2.4.20 是因为 AGP 从 classpath 取 KGP。
// 已去掉 compose 插件：全新 UI 是原生 View，工程内不再有 @Composable。
buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.20")
    }
}

plugins {
    id("com.android.application") version "9.4.1" apply false
}