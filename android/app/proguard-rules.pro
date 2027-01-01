# libXray / gomobile generated JNI bindings must retain native class and method names.
-keep class libXray.** { *; }
-keep class go.** { *; }
-dontwarn libXray.**
-dontwarn go.**
-dontwarn java.lang.invoke.StringConcatFactory

# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class app.happ.vpn.**$$serializer { *; }
-keepclassmembers class app.happ.vpn.** {
    *** Companion;
}
-keepclasseswithmembers class app.happ.vpn.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# zxing
-dontwarn com.google.zxing.**
