# AutoTR 混淆规则
# 目标：类名/方法名/字符串别名化，抬高改包成本；同时保证功能完全不变

# 崩溃日志保留行号，方便用户贴日志定位（类名会变，但可用 mapping.txt 还原）
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Shizuku 走反射与 binder，名字不能被改
-keep class rikka.shizuku.** { *; }
-keep class dev.rikka.** { *; }
-dontwarn rikka.**
-dontwarn dev.rikka.**

# 清单里声明的组件（Activity/Service/Provider）由 AGP 自动保留，这里再兜一层
-keep class com.touken.vdtest.MainActivity { *; }
-keep class com.touken.vdtest.VdService { *; }
-keep class com.touken.vdtest.BlackoutActivity { *; }
-keep class com.touken.vdtest.RemoteActivity { *; }
-keep class com.touken.vdtest.Crash { *; }
# 提权宿主进程的入口：由 app_process 按类名直接调用 main()，名字与 main 都不能丢
-keep class com.touken.vdtest.VdShell { public static void main(java.lang.String[]); }
-keepnames class com.touken.vdtest.VdShell


# 系统隐藏 API 只做编译期警告屏蔽，不改名
-dontwarn android.**

# 不要打掉行号与异常堆栈，保证日志可读
-keepattributes Exceptions,InnerClasses,Signature,Deprecated,Annotation

# 不做体积/性能激进优化，保证行为与原版一致
-dontoptimize
