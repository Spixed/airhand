# Rust 核心按名字找 JNI 方法（Java_app_airhand_android_core_Native_*）
-keep class app.airhand.android.core.Native { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# dev.spixed.atelier custom views, theme builders, keys, and enums
-keep public class dev.spixed.atelier.** { *; }
-keepclassmembers enum dev.spixed.atelier.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keep public class * extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}
