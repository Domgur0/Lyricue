# LSPosed/LSPatch entry point is referenced only from assets/xposed_init.
-keep class com.domgur0.lyricue.slim.SlimModule { *; }
-keep class com.domgur0.lyricue.slim.SlimPublisher { *; }

# Kotlin serialization used by the lyric providers.
-keepclassmembers class **$$serializer { *; }
-keepclasseswithmembers class * {
    kotlinx.serialization.KSerializer serializer(...);
}

# OkHttp / Okio optional platform integrations.
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
