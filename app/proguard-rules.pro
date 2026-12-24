# SkyTools R8 rules (applies when isMinifyEnabled is turned on).
# Shizuku binder IPC uses AIDL parcels: keep the whole API surface.
-keep class moe.shizuku.** { *; }
-keep class rikka.** { *; }
# ZXing is used via direct API calls; keep its public entry points for safety.
-keep class com.google.zxing.** { *; }
-dontwarn moe.shizuku.**
-dontwarn rikka.**
