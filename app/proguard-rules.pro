# kotlinx.serialization, OkHttp, Hilt, Room, MapLibre and the coroutines
# library ship their own consumer rules. Only libraries that reach classes
# through JNI or reflection without consumer rules are listed here.

# ---- WebRTC (classes are looked up from native code) ----
# Its JNI_OnLoad also resolves the bundled org.jni_zero runtime by name; the
# AAR ships no consumer rules, so a renamed or removed class aborts the load.
-keep class org.webrtc.** { *; }
-keep class org.jni_zero.** { *; }
-dontwarn org.webrtc.**
-dontwarn org.jni_zero.**

