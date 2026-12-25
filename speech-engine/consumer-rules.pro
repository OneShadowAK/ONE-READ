# Preserve Sherpa-ONNX JNI callback contracts and native bridge classes
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepnames class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

# libsherpa-onnx-jni.so resolves invoke([F)Ljava/lang/Integer; via JNI GetMethodID
-keep class com.oneread.speech.SherpaAndroidTtsCallback {
    public java.lang.Integer invoke(float[]);
    *;
}
-keepclassmembers class * implements kotlin.jvm.functions.Function1 {
    public java.lang.Integer invoke(float[]);
}
