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
# Also keep @Serializable classes in protocol packages (e.g. HapCredentials)
-keep,includedescriptorclasses class com.americandigitalservices.danstvremote.protocol.**$$serializer { *; }
-keepclassmembers class com.americandigitalservices.danstvremote.protocol.** {
    *** Companion;
}
-keepclasseswithmembers class com.americandigitalservices.danstvremote.protocol.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Quick Settings Tile service instantiated by Android SystemUI
-keep class com.americandigitalservices.danstvremote.tile.TVRemoteTileService { *; }

# BouncyCastle (used for Ed25519/X25519/ChaCha20-Poly1305/SRP/X.509 mTLS certs)
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**

# OkHttp / Okio optional platform classes
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
-dontwarn okhttp3.internal.platform.**
