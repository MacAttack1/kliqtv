# Room, WorkManager, Media3, Coil and kotlinx.serialization ship their own rules.
# KLIQ TV's stack traces stay readable through the uploaded mapping file.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
# OkHttp's optional TLS providers are not on Android.
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
# Strip verbose and debug logging from release builds.
-assumenosideeffects class android.util.Log { public static int v(...); public static int d(...); }
