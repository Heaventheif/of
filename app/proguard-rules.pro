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

# More enums that are persisted by name and restored with valueOf()/name
# comparison (RouteCodec, MediaViewModel saved state, FolderSort in AppSettings,
# ReaderStore in :reader). R8 may rename enum constants, which silently resets
# the setting after an update — or crashes route restoration in RouteCodec's
# unguarded valueOf path.
-keepclassmembers enum org.openfilemanager.app.media.LibraryTab { *; }
-keepclassmembers enum org.openfilemanager.core.SortFieldCore { *; }
-keepclassmembers enum org.openfilemanager.core.SortDirectionCore { *; }
-keepclassmembers enum org.openfilemanager.reader.ReaderTheme { *; }
-keepclassmembers enum org.openfilemanager.reader.ReaderFormat { *; }

# Image-editor enums serialized by name in EditorDraftCodec drafts and
# SaveDialog's rememberSaveable round-trip (ExportFormat.valueOf on restore).
# R8 renaming the constants would crash SaveDialog on process death and
# silently invalidate every stored draft.
-keepclassmembers enum org.openfilemanager.imageedit.model.ExportFormat { *; }
-keepclassmembers enum org.openfilemanager.imageedit.model.PipFit { *; }
-keepclassmembers enum org.openfilemanager.imageedit.model.PipMask { *; }
-keepclassmembers enum org.openfilemanager.imageedit.model.TextAlignment { *; }
-keepclassmembers enum org.openfilemanager.imageedit.model.EditorFontFamily { *; }
-keepclassmembers enum org.openfilemanager.imageedit.model.BrushStyle { *; }
-keepclassmembers enum org.openfilemanager.imageedit.model.ShapeKind { *; }
-keepclassmembers enum org.openfilemanager.imageedit.model.CutCombine { *; }

# Operation history rows persist OperationOutcomeState by name; renaming the
# constants would make OperationHistoryStore.valueOf return null and drop
# every history row after the update.
-keepclassmembers enum org.openfilemanager.ops.history.OperationOutcomeState { *; }

# ViewModels are instantiated reflectively by the default factory (Application ctor); R8 must not strip/rename it.
-keep class * extends androidx.lifecycle.ViewModel { <init>(...); }
-keep class * extends androidx.lifecycle.AndroidViewModel { <init>(android.app.Application); }
