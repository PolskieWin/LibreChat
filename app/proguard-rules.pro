-keep class com.polskiewin.librechat.nativebridge.** { *; }
-keepclassmembers class * implements com.polskiewin.librechat.nativebridge.NativeEventListener {
    public void onCoreEvent(java.lang.String);
    public void onScreenShareFrame(java.lang.String, int, int, boolean, long, byte[]);
}
-keepclasseswithmembers class * {
    native <methods>;
}
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class kotlinx.serialization.** { *; }
-keep,includedescriptorclasses class com.polskiewin.librechat.model.** { *; }
-keepclassmembers class com.polskiewin.librechat.ui.LibreChatViewModel$NativeResponseEnvelope* { *; }
