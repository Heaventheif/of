# Keep JS bridge methods used by the DOCX WebView reader.
-keepclassmembers class org.openfilemanager.reader.DocxReaderState$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
