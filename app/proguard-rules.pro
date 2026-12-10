-keep class org.apache.commons.compress.compressors.gzip.** { *; }
-keep class org.apache.commons.compress.compressors.xz.** { *; }
-dontwarn org.apache.commons.compress.**
-dontwarn org.tukaani.xz.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.objectweb.asm.**
-dontwarn javax.crypto.**

-keepclassmembers enum org.openfilemanager.core.OpKind { *; }
-keepclassmembers enum org.openfilemanager.core.OpState { *; }
-keepclassmembers enum org.openfilemanager.core.ItemState { *; }
-keepclassmembers enum org.openfilemanager.core.OpItemKind { *; }
-keepclassmembers enum org.openfilemanager.core.ConflictPolicy { *; }
-keepclassmembers enum org.openfilemanager.app.media.RepeatMode { *; }

# ViewModels are instantiated reflectively by the default factory (Application ctor); R8 must not strip/rename it.
-keep class * extends androidx.lifecycle.ViewModel { <init>(...); }
-keep class * extends androidx.lifecycle.AndroidViewModel { <init>(android.app.Application); }
