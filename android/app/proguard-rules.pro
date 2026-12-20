# Keep Kotlinx Serialization, Retrofit, OkHttp, ViewModel reflection, and MapLibre JNI bindings
-keepattributes *Annotation*, InnerClasses, EnclosingMethod, Signature, Exceptions
-dontnote kotlinx.serialization.AnnotationsKt
-keep class com.sanka.app.data.api.** { *; }
-keep class com.sanka.app.ui.SankaViewModel { *; }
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

# Jetpack Credential Manager & Google Sign-In (Play Services provider loaded via reflection)
-keep class androidx.credentials.playservices.** { *; }
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-keep class com.google.android.gms.auth.api.identity.** { *; }
