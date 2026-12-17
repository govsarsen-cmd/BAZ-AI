plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.bazassistant.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.bazassistant.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-mic-test"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
