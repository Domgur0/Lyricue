import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.File
import java.util.Base64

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
        versionName = if (findProperty("canary") == "true") "1.0.0-canary" else "1.0.0"
        resourceConfigurations += listOf("zh", "en")
    }

    buildFeatures {
        buildConfig = true
    }

    // Optional release signing, shared with :app (same 4 CI secrets). Without
    // them the slim APK stays unsigned, which LSPatch can still embed.
    val keystoreBase64 = System.getenv("LYRICUE_KEYSTORE_BASE64")?.filterNot { it.isWhitespace() }
    val keystoreFile = keystoreBase64?.takeIf { it.isNotBlank() }?.let { b64 ->
        val out = layout.buildDirectory.file("release-keystore.jks").get().asFile
        out.parentFile.mkdirs()
        val bytes = runCatching { Base64.getDecoder().decode(b64) }.getOrElse {
            throw GradleException(
                "LYRICUE_KEYSTORE_BASE64 is not valid Base64 (length=${b64.length}). " +
                    "Regenerate it with: [Convert]::ToBase64String([IO.File]::ReadAllBytes('lyricue-release.jks')) " +
                    "and make sure only the Base64 text is stored in the secret.",
            )
        }
        out.writeBytes(bytes)
        out
    }
    signingConfigs {
        if (keystoreFile != null) {
            create("release") {
                storeFile = keystoreFile
                storePassword = System.getenv("LYRICUE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("LYRICUE_KEY_ALIAS")
                keyPassword = System.getenv("LYRICUE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // Debug variants are only for local checks; LSPatch embeds the release.
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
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
