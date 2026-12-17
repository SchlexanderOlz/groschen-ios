# Keep kotlinx.serialization generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class org.groschen.**$$serializer { *; }
-keepclassmembers class org.groschen.** {
    *** Companion;
}
-keepclasseswithmembers class org.groschen.** {
    kotlinx.serialization.KSerializer serializer(...);
}
