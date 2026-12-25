# Keep kotlinx.serialization serializers & models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.americandigitalservices.danstvremote.model.**$$serializer { *; }
-keepclassmembers class com.americandigitalservices.danstvremote.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.americandigitalservices.danstvremote.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
