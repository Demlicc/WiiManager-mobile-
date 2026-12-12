package com.example.io

import com.example.model.DiscFormat

/**
 * Clean JNI bridge for formats requiring native C/C++ block codecs (RVZ/WIA Zstandard/LZMA2/Purge,
 * Wii partition re-encryption, and NKit recovery).
 *
 * Pure-Kotlin pipelines already handle ISO, WBFS (single & split .wbf1/.wbf2), CISO, and GCZ header
 * inflation without external dependencies.
 *
 * To enable full RVZ/WIA -> ISO and ISO -> RVZ transcoding on Android:
 *   1. Cross-compile Dolphin DiscIO / libnod + libzstd + liblzma + libbz2 for Android ABIs
 *      (arm64-v8a, armeabi-v7a, x86_64) into `app/src/main/jniLibs/<abi>/libtinywii_nod.so`.
 *   2. Expose the C JNI symbols matching package `com.example.io.NativeDiscCodec`:
 *      - `Java_com_example_io_NativeDiscCodec_nativeGetCodecVersion`
 *      - `Java_com_example_io_NativeDiscCodec_nativeTranscodeToIso`
 *      - `Java_com_example_io_NativeDiscCodec_nativeTranscodeToRvz`
 */
object NativeDiscCodec {

    interface NativeProgressCallback {
        fun onNativeProgress(bytesProcessed: Long, totalBytes: Long): Boolean
    }

    val isAvailable: Boolean by lazy {
        try {
            System.loadLibrary("tinywii_nod")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    external fun nativeGetCodecVersion(): String

    external fun nativeTranscodeToIso(
        sourceFd: Int,
        destFd: Int,
        sourceFormatOrdinal: Int,
        callback: NativeProgressCallback
    ): Int

    external fun nativeTranscodeToRvz(
        sourceFd: Int,
        destFd: Int,
        compressionLevel: Int,
        callback: NativeProgressCallback
    ): Int

    fun describeMissingNativeRequirement(format: DiscFormat): String {
        return buildString {
            append("${format.displayName} transcoding requires native library `libtinywii_nod.so` ")
            append("(Dolphin DiscIO / libnod + libzstd + liblzma + libbz2) in `jniLibs/<abi>/`. ")
            append("Header parsing, metadata extraction, splitting, merging, copying, and CRC32/SHA-1 verification ")
            append("remain 100% functional in pure Kotlin.")
        }
    }
}
