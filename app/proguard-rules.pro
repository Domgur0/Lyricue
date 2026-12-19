# Keep the metadata of the Kotlin serializers used for Spotify / lyrics JSON.
-keepclassmembers class **$$serializer { *; }
-keepclasseswithmembers class * {
    kotlinx.serialization.KSerializer serializer(...);
}

# OkHttp / Okio optional platform integrations.
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# LSPosed entry point is referenced only from assets/xposed_init, so R8 must keep it.
-keep class com.domgur0.lyricue.lsp.LspModule { *; }
-keep class com.domgur0.lyricue.lsp.LspProtocol { *; }
