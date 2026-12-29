# GitNote release shrinker rules.
# Keep annotations and serializers used by kotlinx.serialization at runtime.
-keepattributes *Annotation*, InnerClasses, EnclosingMethod, Signature

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keepclassmembers class com.gitnote.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.gitnote.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.gitnote.app.**$$serializer {
    *;
}
