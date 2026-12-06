-keep class com.polskiewin.librechat.nativebridge.** { *; }
-keepclasseswithmembers class * {
    native <methods>;
}
-keepattributes Signature,InnerClasses,EnclosingMethod
-keep class kotlinx.serialization.** { *; }
