# ── Project-specific R8 / ProGuard rules ─────────────────────────────
# Compose, Coroutines, OkHttp, Room, Lifecycle, and Media ship their own
# embedded consumer rules; keep only reflection/JNI/stack-trace essentials here.

# Preserve file names & line numbers so CrashCapture stack traces remain actionable
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Room entities: preserve model field names matching SQLite column mappings
-keep class com.ioniq.data.model.** { *; }
-dontwarn androidx.room.paging.**

# Optional compile-only / platform-provider annotations referenced by OkHttp & Tink
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Preserve enum values() / valueOf()
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Preserve Parcelable CREATOR fields
-keepclassmembers class * implements android.os.Parcelable {
    public static final android.os.Parcelable$Creator CREATOR;
}
