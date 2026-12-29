# GitNote release shrinker rules.
# Firebase Components discovers ComponentRegistrar implementations by reflection.
# firebase-components' consumer rule keeps the class names but not their constructors,
# so R8 removes the no-arg constructors and ML Kit registers no components in release
# builds (RemoteModelManager.getInstance() then returns null). Keep the constructors.
-keepclassmembers class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
}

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
