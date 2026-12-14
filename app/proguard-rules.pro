# Freaky release rules: shrink and optimise libraries, but keep app code, native bridges
# and reflection-based libraries intact so nothing breaks at run time.
-dontobfuscate
-keep class com.freaky.assistant.** { *; }
-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-dontwarn java.awt.**
-dontwarn com.sun.jna.**
-dontwarn org.vosk.**
