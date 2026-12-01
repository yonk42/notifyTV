# Ktor / kotlinx.serialization
-dontwarn org.slf4j.**
-dontwarn java.lang.management.**
-dontwarn io.ktor.**
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keep,includedescriptorclasses class io.github.notifytv.**$$serializer { *; }
-keepclassmembers class io.github.notifytv.** { *** Companion; kotlinx.serialization.KSerializer serializer(...); }
