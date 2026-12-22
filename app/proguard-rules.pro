# Keep the Java/Rust JNI bridge names stable: native symbols are exported by name.
-keep class com.luo.apps.LuoMailTrustNative { *; }

# Tesseract's Android binding resolves JNI entry points by Java class and method names.
-keep class com.googlecode.tesseract.android.** { *; }

# Preserve names of all classes and members that declare native methods.
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Rhino's Java-to-JSON converter optionally references java.beans APIs that
# exist on desktop Java but are not part of Android. Luo's embedded runtime
# deliberately disables the Java bridge, so this optional converter path is
# unavailable and these references can safely be ignored by R8.
-dontwarn java.beans.**
