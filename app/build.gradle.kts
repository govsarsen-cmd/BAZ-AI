import java.io.File
import java.net.URL

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "com.bazassistant.app"
    compileSdk = 36

    buildFeatures {
        compose = true
    }

    defaultConfig {
        ndk {
            abiFilters += setOf("arm64-v8a")
        }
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


val emotionSoundResources = layout.buildDirectory.dir("generated/emotionSounds")
val includeEmotionSoundAssets = providers.gradleProperty("baz.downloadEmotionSounds")
    .map { it.equals("true", ignoreCase = true) }
    .getOrElse(false)

val downloadEmotionSounds by tasks.registering {
    outputs.dir(emotionSoundResources)
    onlyIf {
        if (!includeEmotionSoundAssets) {
            logger.lifecycle(
                "Emotion sound downloads are disabled for reproducible offline builds. " +
                    "Use -Pbaz.downloadEmotionSounds=true to include them."
            )
        }
        includeEmotionSoundAssets
    }
    doLast {
        val rawDir = emotionSoundResources.get().dir("raw").asFile
        rawDir.mkdirs()
        fun isValidOgg(file: File): Boolean {
            if (!file.isFile || file.length() < 1_000L) return false
            return file.inputStream().use { input ->
                val header = ByteArray(4)
                input.read(header) == 4 && header.contentEquals(byteArrayOf(79, 103, 103, 83))
            }
        }

        val sources = mapOf(
            "emotion_laugh.ogg" to "https://commons.wikimedia.org/wiki/Special:Redirect/file/Laughter.ogg",
            "emotion_chuckle.ogg" to "https://commons.wikimedia.org/wiki/Special:Redirect/file/En-us-hehe.ogg",
            "emotion_sigh.ogg" to "https://commons.wikimedia.org/wiki/Special:Redirect/file/Three_sighs.ogg",
            "emotion_hmm.ogg" to "https://commons.wikimedia.org/wiki/Special:Redirect/file/Mmm_sound.ogg",
            "emotion_gasp.ogg" to "https://commons.wikimedia.org/wiki/Special:Redirect/file/Dragon_wheeze.ogg",
            "emotion_snort.ogg" to "https://commons.wikimedia.org/wiki/Special:Redirect/file/Nl-snort.ogg"
        )

        sources.forEach { (fileName, sourceUrl) ->
            val target = File(rawDir, fileName)
            if (!isValidOgg(target)) {
                var downloaded = false
                var lastError: Exception? = null

                for (attempt in 1..3) {
                    val temporary = File(rawDir, "$fileName.download")
                    try {
                        val connection = URL(sourceUrl).openConnection().apply {
                            connectTimeout = 15_000
                            readTimeout = 30_000
                            setRequestProperty("User-Agent", "BAZ-Android/1.0 (emotion sound assets)")
                        }
                        connection.getInputStream().use { input ->
                            temporary.outputStream().use { output -> input.copyTo(output) }
                        }
                        if (!isValidOgg(temporary)) {
                            throw IllegalStateException("Downloaded audio asset is not a valid OGG file: $fileName")
                        }
                        if (target.exists()) target.delete()
                        check(temporary.renameTo(target)) { "Could not move downloaded asset into place: $fileName" }
                        downloaded = true
                        break
                    } catch (error: Exception) {
                        lastError = error
                        temporary.delete()
                        if (attempt < 3) Thread.sleep(1_000L * attempt)
                    }
                }

                if (!downloaded) {
                    val fallback = rawDir.listFiles()
                        ?.firstOrNull { it != target && isValidOgg(it) }
                    if (fallback != null) {
                        fallback.copyTo(target, overwrite = true)
                        logger.warn(
                            "Could not download $fileName after 3 attempts; using ${fallback.name} as a valid OGG fallback. " +
                                "Last error: ${lastError?.message}"
                        )
                    } else {
                        // Emotion resources are optional and looked up dynamically by name.
                        // A missing sound disables only that reaction; it must not break APK assembly.
                        target.delete()
                        logger.warn(
                            "Could not download optional emotion asset $fileName after 3 attempts; " +
                                "that reaction will be skipped. Last error: ${lastError?.message}"
                        )
                    }
                }
            }
            if (!isValidOgg(target)) {
                logger.warn("Optional emotion asset $fileName is unavailable; the app will continue without it.")
            }
        }
    }
}

android.sourceSets.getByName("main").res.srcDir(emotionSoundResources.get().asFile)
tasks.named("preBuild").configure {
    dependsOn(downloadEmotionSounds)
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation("junit:junit:4.13.2")
    implementation(files("libs/sherpa-onnx-2.0.4.aar"))
    implementation("androidx.core:core:1.17.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:4.12.0")
}