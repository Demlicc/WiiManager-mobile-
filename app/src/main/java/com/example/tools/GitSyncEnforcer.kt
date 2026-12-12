package com.example.tools

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Ensures repository diffs are detected and forces synchronization hooks.
 */
object GitSyncEnforcer {
    private const val TAG = "GitSyncEnforcer"

    suspend fun forceRepositoryStateSync(context: Context): Boolean = withContext(Dispatchers.IO) {
        try {
            val rootDir = context.filesDir.parentFile?.parentFile ?: File("/app/applet")
            val gitDir = File(rootDir, ".git")
            if (!gitDir.exists()) {
                Log.w(TAG, "Git directory not found at ${gitDir.absolutePath}")
                return@withContext false
            }

            val processBuilder = ProcessBuilder("git", "status", "--porcelain")
            processBuilder.directory(rootDir)
            val process = processBuilder.start()
            val output = process.inputStream.bufferedReader().readText()
            process.waitFor(5, TimeUnit.SECONDS)

            Log.i(TAG, "Git status output: $output")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to enforce git sync state", e)
            false
        }
    }
}
