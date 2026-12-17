# R8 / ProGuard 规则（release 构建）
#
# 只保留"混淆后会崩"的部分，其余交给 R8 默认规则。
# 加规则前先问：这条类是靠反射拿的吗？是 → 留名；不是 → 不用管。

# ---------- kotlinx.serialization ----------
# 序列化靠反射找 `Companion.serializer()`，类名和成员名都不能动。
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault

# @Serializable 类自身的成员与内部类
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
    static **$* *;
    <fields>;
}
-keepclasseswithmembers,allowobfuscation class ** {
    kotlinx.serialization.KSerializer serializer(...);
}

# kotlinx.serialization 库自身（JSON 解析器的反射入口）
-keep,includedescriptorclasses class kotlinx.serialization.**$$serializer { *; }
-keepclassmembers class kotlinx.serialization.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-dontwarn kotlinx.serialization.**

# ---------- OkHttp / Okio ----------
# 两者都自带 consumer rules，这里只压住可选依赖缺失导致的警告
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# ---------- Room ----------
# Room 用注解生成实现，不反射业务类；但 DAO/Entity 的注解要留住
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-dontwarn androidx.room.paging.**

# ---------- 本项目 DTO ----------
# data/remote 下的网络模型全部是 @Serializable，保险起见整包留名
-keep class cn.campuslink.app.data.remote.** { *; }
