-keepattributes SourceFile,LineNumberTable
-keepattributes Exceptions,InnerClasses,Signature

# Logger（Timber：无需 keep；slf4j-api 仅接口，混淆不影响）
-keepattributes *Annotation*

-keepnames class * extends java.lang.Exception

# 判断SVG库是否存在 (io.noties.markwon.image.svg.SvgSupport)
-keepnames class com.caverock.androidsvg.SVG

# 保持 ViewBinding 实现类中的所有名称以 “inflate” 开头的方法不被混淆
-keepclassmembers class * implements androidx.viewbinding.ViewBinding {
    public static ** inflate(...);
}

-assumenosideeffects class android.util.Log {
#    public static *** e(...);
    public static *** d(...);
    public static *** i(...);
    public static *** v(...);
#    public static *** w(...);
    public static *** wtf(...);
    public static *** println(...);
}
#-assumenosideeffects class java.io.PrintStream {
#    public *** println(...);
#    public *** print(...);
#}

# Keep `Companion` object fields of serializable classes.
# This avoids serializer lookup through `getDeclaredClasses` as done for named companion objects.
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}

# Keep `serializer()` on companion objects (both default and named) of serializable classes.
-if @kotlinx.serialization.Serializable class ** {
    static **$* *;
}
-keepclassmembers class <2>$<3> {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep `INSTANCE.serializer()` of serializable objects.
-if @kotlinx.serialization.Serializable class ** {
    public static ** INSTANCE;
}
-keepclassmembers class <1> {
    public static <1> INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}

# @Serializable and @Polymorphic are used at runtime for polymorphic serialization.
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault

# Serializer for classes with named companion objects are retrieved using `getDeclaredClasses`.
# If you have any, uncomment and replace classes with those containing named companion objects.
#-keepattributes InnerClasses # Needed for `getDeclaredClasses`.
#-if @kotlinx.serialization.Serializable class
#com.example.myapplication.HasNamedCompanion, # <-- List serializable classes with named companions.
#com.example.myapplication.HasNamedCompanion2
#{
#    static **$* *;
#}
#-keepnames class <1>$$serializer { # -keepnames suffices; class is kept when serializer() is kept.
#    static <1>$$serializer INSTANCE;
#}

# markwon 自带 GifMediaDecoder，但我们没引 android-gif-drawable（阅读器不播 GIF）：
# R8 建议的 -dontwarn，走不到的死引用，直接忽略
-dontwarn pl.droidsonroids.gif.GifDrawable

# ---- sherpa-onnx（二期本地 TTS）----
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepclassmembers class com.k2fsa.sherpa.onnx.** { *; }
-keep class com.github.maplesukid.tts.local.SherpaTtsEngine$PcmCallback {
    java.lang.Integer invoke(float[]);
}
-keepclassmembers class com.github.maplesukid.tts.local.** {
    java.lang.Integer invoke(float[]);
}

# ---- ONNX Runtime（端侧对白分类 JNI）----
-keep class ai.onnxruntime.** { *; }
-keepclassmembers class ai.onnxruntime.** { *; }