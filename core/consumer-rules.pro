# Keep kotlinx.serialization serializers and protocol model classes
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.americandigitalservices.danstvremote.**$$serializer { *; }
-keepclassmembers class com.americandigitalservices.danstvremote.** {
    *** Companion;
}
-keepclasseswithmembers class com.americandigitalservices.danstvremote.** {
    kotlinx.serialization.KSerializer serializer(...);
}
