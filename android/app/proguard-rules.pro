# Keep Kotlinx Serialization and Retrofit models
-keepattributes *Annotation*, InnerClasses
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
