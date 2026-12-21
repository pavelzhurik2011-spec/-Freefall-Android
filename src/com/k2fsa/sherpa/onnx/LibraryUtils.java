package com.k2fsa.sherpa.onnx;

/** Freefall: on Android the native libraries are packaged in the APK, so just load them by name. */
public class LibraryUtils {
    public static void load() {
        System.loadLibrary("sherpa-onnx-jni");
    }
}
