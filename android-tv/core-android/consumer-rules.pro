# Keep NewPipeExtractor & Rhino JS engine classes (GPLv3+ optional fallback)
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.schabi.newpipe.extractor.**
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.javascript.tools.**
-dontwarn java.beans.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**

# Keep quickjs-kt JNI bridge
-keep class com.dokar.quickjs.** { *; }
-keep class io.github.dokar3.quickjs.** { *; }

# Keep Room database implementations & kotlinx.serialization serializers
-keep class * extends androidx.room.RoomDatabase { *; }
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclassmembers class com.mytube.tv.core.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
