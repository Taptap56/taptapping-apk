# TaptapPing APK ProGuard/R8 rules (release build).
# R8 must not break: Gson (ProfileItem template) or Bouncy Castle.

-keepattributes Signature, *Annotation*

# Gson: the template model is serialized by field name; keep it whole.
-keep class com.taptap.ping.engine.data.ProfileItem { *; }
-keep class com.taptap.ping.engine.data.ConfigType { *; }
-keepclassmembers enum com.taptap.ping.engine.data.ConfigType { *; }
-keep class * extends com.google.gson.reflect.TypeToken
-keep class com.google.gson.reflect.TypeToken { *; }

# Bouncy Castle: TLS client classes are referenced directly; keep the
# provider from being stripped, silence the missing-optional warnings.
-dontwarn org.bouncycastle.**
-keep class org.bouncycastle.tls.** { *; }
-keep class org.bouncycastle.crypto.** { *; }
