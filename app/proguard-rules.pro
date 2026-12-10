# Xirmo Auto — R8 shrinks the libraries (AndroidX, Material); our own code is kept as-is (safe: no surprises in
# services, receivers, the accessibility service or JSON handling).
-keep class so.xirmo.auto.** { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable
# security-crypto (Tink) annotations that are not shipped at runtime
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn com.google.api.client.**
-dontwarn org.joda.time.**
