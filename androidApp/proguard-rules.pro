# Sherpa-ONNX native JNI bridge and callback contract
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepnames class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

-keep class com.oneread.speech.SherpaAndroidTtsCallback {
    public java.lang.Integer invoke(float[]);
    *;
}
-keepclassmembers class * implements kotlin.jvm.functions.Function1 {
    public java.lang.Integer invoke(float[]);
}

# Android System TTS progress listener
-keep class * extends android.speech.tts.UtteranceProgressListener { *; }

# SQLDelight & SQLite drivers
-keep class app.cash.sqldelight.** { *; }
-keep class com.oneread.database.** { *; }
-dontwarn app.cash.sqldelight.**

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.oneread.**$$serializer { *; }
-keepclassmembers class com.oneread.** {
    *** Companion;
}
-keepclasseswithmembers class com.oneread.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Koin
-keep class org.koin.** { *; }
-dontwarn org.koin.**

# Media3 / ExoPlayer / Session
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# PDFBox-Android, JSoup, CommonMark, Commons Compress
-keep class com.tom_roush.pdfbox.** { *; }
-dontwarn com.tom_roush.pdfbox.**
-dontwarn org.bouncycastle.**
-dontwarn org.jsoup.**
-dontwarn org.commonmark.**
-dontwarn org.apache.commons.compress.**

# FileProvider & AndroidX Update Installer
-keep class androidx.core.content.FileProvider { *; }

# Preserve line numbers for readable crash diagnostics
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
