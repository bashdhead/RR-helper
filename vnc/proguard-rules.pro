# Web content is bundled as assets; no JavaScript bridge or reflection is used.
-keepclassmembers class com.rr.vnc.MainActivity$NativeControls {
    @android.webkit.JavascriptInterface <methods>;
}
# Release unit tests exercise the bridge directly; keep the package-private
# implementation in the minified library as well as the app entry point.
-keep class com.rr.vnc.LocalVncBridge { *; }
