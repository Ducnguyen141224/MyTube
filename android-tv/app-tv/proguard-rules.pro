# MyTube Android TV ProGuard / R8 rules
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod

# App core models, InnerTube, EJS bridge, and generated i18n lookup
-keep class com.mytube.tv.core.** { *; }
-keep class com.mytube.tv.i18n.GeneratedI18n { *; }
-keep class com.google.zxing.** { *; }

# QuickJS JNI bridge (io.github.dokar3:quickjs-kt) — prevent stripping native methods & callbacks
-keep class com.dokar.quickjs.** { *; }
-keep class io.github.dokar3.quickjs.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# NewPipeExtractor + Mozilla Rhino JS engine (reflection & optional desktop JDK APIs)
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-dontwarn java.awt.**
-dontwarn org.slf4j.**
-dontwarn java.beans.BeanDescriptor
-dontwarn java.beans.BeanInfo
-dontwarn java.beans.IntrospectionException
-dontwarn java.beans.Introspector
-dontwarn java.beans.PropertyDescriptor
-dontwarn javax.script.AbstractScriptEngine
-dontwarn javax.script.Bindings
-dontwarn javax.script.Compilable
-dontwarn javax.script.CompiledScript
-dontwarn javax.script.Invocable
-dontwarn javax.script.ScriptContext
-dontwarn javax.script.ScriptEngine
-dontwarn javax.script.ScriptEngineFactory
-dontwarn javax.script.ScriptException
-dontwarn javax.script.SimpleBindings
-dontwarn jdk.dynalink.CallSiteDescriptor
-dontwarn jdk.dynalink.DynamicLinker
-dontwarn jdk.dynalink.DynamicLinkerFactory
-dontwarn jdk.dynalink.NamedOperation
-dontwarn jdk.dynalink.Namespace
-dontwarn jdk.dynalink.NamespaceOperation
-dontwarn jdk.dynalink.Operation
-dontwarn jdk.dynalink.RelinkableCallSite
-dontwarn jdk.dynalink.StandardNamespace
-dontwarn jdk.dynalink.StandardOperation
-dontwarn jdk.dynalink.linker.GuardedInvocation
-dontwarn jdk.dynalink.linker.GuardingDynamicLinker
-dontwarn jdk.dynalink.linker.LinkRequest
-dontwarn jdk.dynalink.linker.LinkerServices
-dontwarn jdk.dynalink.linker.TypeBasedGuardingDynamicLinker
-dontwarn jdk.dynalink.linker.support.CompositeTypeBasedGuardingDynamicLinker
-dontwarn jdk.dynalink.linker.support.Guards
-dontwarn jdk.dynalink.support.ChainedCallSite

# kotlinx.serialization runtime serializers
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class * {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.mytube.tv.**$$serializer { *; }
-keepclassmembers class com.mytube.tv.** {
    *** Companion;
}

# Room generated implementations
-keep class * extends androidx.room.RoomDatabase
-keep class **_Impl { *; }

# Media3 / ExoPlayer session & track classes
-keep class androidx.media3.** { *; }
