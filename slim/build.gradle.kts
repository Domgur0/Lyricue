import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.serialization")
}

/**
 * Copies the selected UI-free sources from :app. A slim build must not pull in
 * Compose / Miuix, so only these files are shared (the rest of the module is the
 * LSPatch entry point and publisher).
 */
abstract class CopySharedSources : DefaultTask() {
    @get:InputDirectory
    abstract val appJava: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val root = appJava.get().asFile
        val out = outputDir.get().asFile
        out.deleteRecursively()
        SHARED_FILES.forEach { rel ->
            val src = File(root, rel)
            if (!src.isFile) throw IllegalStateException("Missing shared source: $src")
            val dst = File(out, rel)
            dst.parentFile.mkdirs()
            src.copyTo(dst, overwrite = true)
        }
    }

    companion object {
        val SHARED_FILES = listOf(
            "com/domgur0/lyricue/core/Http.kt",
            "com/domgur0/lyricue/data/model/Models.kt",
            "com/domgur0/lyricue/data/lyrics/LrcParser.kt",
            "com/domgur0/lyricue/data/lyrics/LyricsProvider.kt",
            "com/domgur0/lyricue/data/lyrics/TextMatch.kt",
            "com/domgur0/lyricue/data/lyrics/QueryVariants.kt",
            "com/domgur0/lyricue/data/lyrics/providers/NeteaseProvider.kt",
            "com/domgur0/lyricue/data/lyrics/providers/LrclibProvider.kt",
            "com/domgur0/lyricue/data/lyrics/providers/QqMusicProvider.kt",
            "com/domgur0/lyricue/lsp/PlaybackSnapshot.kt",
            "com/domgur0/lyricue/platform/FlymeTicker.kt",
            "com/domgur0/lyricue/platform/SuperLyricPublisher.kt",
            "com/domgur0/lyricue/platform/StatusLyricRules.kt",
        )
    }
}

android {
    namespace = "com.domgur0.lyricue.slim"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.domgur0.lyricue.slim"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        resourceConfigurations += listOf("zh", "en")
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        debug {
            // Debug variants are only for local checks; LSPatch embeds the release.
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/*.version",
                "/kotlin/**",
                "DebugProbesKt.bin",
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

val copySharedSources = tasks.register<CopySharedSources>("copySharedSources") {
    appJava.set(project(":app").layout.projectDirectory.dir("src/main/java"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.java?.addGeneratedSourceDirectory(
            copySharedSources,
            CopySharedSources::outputDir,
        )
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")

    // Xposed API is provided by LSPatch/LSPosed at runtime; never packaged.
    compileOnly("de.robv.android.xposed:api:82")
}
