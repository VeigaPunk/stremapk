# R8 rules for the release build. AndroidX, Media3, Compose and coroutines ship their own
# consumer rules; only what those cannot know about is listed here.

# Shrink and optimize, but keep every name. The source is GPL, so obfuscation protects
# nothing, while real names keep JNI lookups, crash logs and the exception names shown on
# the boot screen and in download errors as they are in an unshrunk build.
-dontobfuscate

# window.StremioNative: the WebView finds these methods by reflection, by annotation.
-keepattributes RuntimeVisibleAnnotations
-keepclassmembers class dev.veigapunk.stremapk.bridge.NativeBridge {
    @android.webkit.JavascriptInterface <methods>;
}

# libtorrent4j has no consumer rules. Java calls into JNI are ordinary references (native
# methods that nothing calls may go), but its SWIG glue also calls back: at load time it
# looks up libtorrent_jni.SwigDirector_* and, per callback object, the methods of the three
# director classes, all by name and signature. A miss breaks the library or its alerts.
-keepclassmembers class org.libtorrent4j.swig.libtorrent_jni {
    static *** SwigDirector_*(...);
}
-keep class org.libtorrent4j.swig.alert_notify_callback { *; }
-keep class org.libtorrent4j.swig.list_files_listener { *; }
-keep class org.libtorrent4j.swig.set_piece_hashes_listener { *; }

# libtorrent4j maps native values to its enums (Priority, AlertType) with
# Class.getEnumConstants(), which calls values() by reflection.
-keepclassmembers enum org.libtorrent4j.** {
    public static **[] values();
}
