package com.example.io

import com.example.model.DiscFormat

/**
 * Clean JNI bridge for optional native C/C++ compression features (ISO -> RVZ creation,
 * GCZ block compression, and specialized NKit recovery).
 *
 * Pure-Kotlin pipelines handle ISO, WBFS (single & split .wbf1/.wbf2), CISO, and direct RVZ/WIA -> ISO
 * decompression without external dependencies.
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
            append("${format.displayName} native encoding requires `libtinywii_nod.so` in `jniLibs/<abi>/`. ")
            append("Note: RVZ/WIA → ISO decoding is fully supported in pure Kotlin without native libraries.")
        }
    }
}
