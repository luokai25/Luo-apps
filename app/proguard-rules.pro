# Keep the Java/Rust JNI bridge names stable: native symbols are exported by name.
-keep class com.luo.apps.LuoMailTrustNative { *; }

# Tesseract's Android binding resolves JNI entry points by Java class and method names.
-keep class com.googlecode.tesseract.android.** { *; }

# Preserve names of all classes and members that declare native methods.
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
