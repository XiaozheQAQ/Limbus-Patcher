# Shizuku 远程服务需要通过反射/类名加载，禁止混淆
-keep class rikka.shizuku.** { *; }
-keep class com.example.limbuspatcher.shizuku.FileCopyService { *; }
-keep class com.example.limbuspatcher.IFileCopyService { *; }
-keep class com.example.limbuspatcher.IFileCopyService$Stub { *; }
-keep class com.example.limbuspatcher.IFileCopyService$Stub$Proxy { *; }

# 保留注解与泛型信息（Compose / Retrofit 风格反射类库需要）
-keepattributes *Annotation*,InnerClasses,Signature,EnclosingMethod
-dontwarn org.jetbrains.annotations.**

# Shizuku 与 AIDL 不能被裁剪
-keep class rikka.shizuku.** { *; }
-keep class com.example.limbuspatcher.shizuku.** { *; }
-keep class com.example.limbuspatcher.IFileCopyService { *; }
-keep class com.example.limbuspatcher.IFileCopyService$* { *; }

# 自动监听回调（AIDL）不能被裁剪/重命名
-keep class com.example.limbuspatcher.IAutoPatchCallback { *; }
-keep class com.example.limbuspatcher.IAutoPatchCallback$* { *; }
