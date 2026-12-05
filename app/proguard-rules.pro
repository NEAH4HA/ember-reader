# JavaScript bridge methods are called by name from reader.js
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
