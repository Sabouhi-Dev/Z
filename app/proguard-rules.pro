# ARAL VPN proguard rules

# Xray core gomobile binding (libv2ray / AndroidLibXrayLite)
-keep class v2ray.** { *; }
-keep class go.** { *; }
-dontwarn go.**
-dontwarn v2ray.**

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**

# zxing-embedded
-keep class com.google.zxing.** { *; }
-keep class com.journeyapps.barcodescanner.** { *; }
