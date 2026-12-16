# Shizuku starts the user service by class name and constructor via reflection.
-keep class app.ferry.shizuku.BackupUserService { <init>(...); *; }
-keep class app.ferry.shizuku.IBackupService** { *; }
-keep class app.ferry.shizuku.IProgressListener** { *; }
-keep class rikka.shizuku.** { *; }

# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-keepclassmembers @kotlinx.serialization.Serializable class app.ferry.** {
    static ** Companion;
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class app.ferry.** { kotlinx.serialization.KSerializer serializer(...); }

# BouncyCastle and commons-compress: optional codecs we never call.

-dontwarn org.bouncycastle.**
-dontwarn org.apache.commons.compress.**
-dontwarn org.brotli.**
-dontwarn org.tukaani.xz.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.objectweb.asm.**
-dontwarn javax.**
