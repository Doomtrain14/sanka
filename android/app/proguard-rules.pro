# Keep Kotlinx Serialization, Retrofit, OkHttp, and MapLibre JNI bindings
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.sanka.app.data.model.**$$serializer { *; }
-keepclassmembers class com.sanka.app.data.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.sanka.app.data.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class com.sanka.app.data.model.** { *; }

# MapLibre Native JNI classes
-keep class org.maplibre.** { *; }
-dontwarn org.maplibre.**

# Retrofit / OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn retrofit2.**
-keepattributes Signature
-keep class retrofit2.** { *; }
