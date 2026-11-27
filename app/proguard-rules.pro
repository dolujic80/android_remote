# Accessibility and foreground services are referenced from the manifest and kept automatically.

# libadb-android loads Conscrypt and its SPAKE2 JNI bindings reflectively / from native code.
-keep class org.conscrypt.** { *; }
-keep class io.github.muntashirakon.** { *; }
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn io.github.muntashirakon.**
