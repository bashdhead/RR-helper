# Web content is bundled as assets; no JavaScript bridge or reflection is used.
-keepclassmembers class com.rr.vnc.MainActivity$NativeControls {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.rr.vnc.LocalVncBridge { *; }
