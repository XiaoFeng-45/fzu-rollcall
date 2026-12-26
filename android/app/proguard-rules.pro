# 保留注解与 WebView JavascriptInterface 桥接方法
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,JavascriptInterface

-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class cn.fzu.rollcall.ui.CampusMapJsBridge { *; }

# 保留 ViewModel、数据模型、Room 数据库及后台 Worker / Receiver
-keep class cn.fzu.rollcall.ui.MainViewModel { *; }
-keep class cn.fzu.rollcall.model.** { *; }
-keep class cn.fzu.rollcall.data.** { *; }
-keep class cn.fzu.rollcall.work.** { *; }
-keep class cn.fzu.rollcall.notify.** { *; }

# 高德地图 3D SDK 完整保留（含 JNI 回调与反射类）
-keep class com.amap.api.** { *; }
-keep class com.autonavi.** { *; }
-keep class com.loc.** { *; }
-dontwarn com.amap.api.**
-dontwarn com.autonavi.**
-dontwarn com.loc.**

# AndroidX Security Crypto / Tink 加密组件保留
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.crypto.tink.**

# OkHttp / Okio / 可选运行时反射类
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
-dontwarn kotlin.jvm.internal.**
