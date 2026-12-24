# Keep JavascriptInterface methods for WebView bridge
-keepclassmembers class com.vibecode.vibetube.MainActivity$VibeJsBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
-keepattributes *Annotation*
