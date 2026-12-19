# Keep rules (minifyEnabled is false by default for easy MT Manager editing)
-keep class com.helium.liquidnative.** { *; }
-keepclassmembers class com.helium.liquidnative.AndroidBridge {
    @android.webkit.JavascriptInterface <methods>;
}
