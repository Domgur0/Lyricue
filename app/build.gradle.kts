import java.util.Base64

plugins {
    id("com.android.application")

    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.domgur0.lyricue"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.domgur0.lyricue"
        minSdk = 26
        targetSdk = 36
        versionCode = 7
        // Canary builds (CI on push to main) use the same package name but a
        // "-canary" versionName so they can be told apart from a tagged release.
        versionName = if (findProperty("canary") == "true") "2.0.6-canary" else "2.0.6"
        resourceConfigurations += listOf("zh", "en")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    // Optional release signing from CI secrets. When the environment variables are
    // absent the release build stays unsigned (usable for local/CI artifact builds).
    // Secrets are often pasted with line breaks or surrounding whitespace; Base64
    // tolerates that once stripped, so clean the value before decoding.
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
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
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

    testOptions {
        unitTests {
            // android.util.Log is used inside the shared HTTP helper; return defaults
            // so the network-facing providers stay testable on the JVM.
            isReturnDefaultValues = true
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


dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)

    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("androidx.savedstate:savedstate-ktx:1.4.0")

    implementation("top.yukonga.miuix.kmp:miuix-ui-android:0.9.4")
    implementation("top.yukonga.miuix.kmp:miuix-preference-android:0.9.4")
    implementation("top.yukonga.miuix.kmp:miuix-icons-android:0.9.4")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")

    // Xposed API is provided by LSPosed at runtime; never packaged into the APK.
    compileOnly("de.robv.android.xposed:api:82")

    testImplementation("junit:junit:4.13.2")
}
