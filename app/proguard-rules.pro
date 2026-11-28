# JNI bridge to libmp3lame — native method names must survive shrinking
-keep class com.turbodownloader.app.convert.LameEncoder { *; }
-keepclasseswithmembernames class * { native <methods>; }

# OkHttp
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
