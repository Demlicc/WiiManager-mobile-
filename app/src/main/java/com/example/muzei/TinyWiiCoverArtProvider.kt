package com.example.muzei

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.io.CoverArtManager
import com.example.io.CoverArtType
import com.google.android.apps.muzei.api.provider.Artwork
import com.google.android.apps.muzei.api.provider.MuzeiArtProvider
import com.google.android.apps.muzei.api.provider.ProviderContract
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Muzei Live Wallpaper Art Provider backed by locally cached Wii & GameCube covers
 * downloaded from GameTDB for the user's scanned backup library.
 */
class TinyWiiCoverArtProvider : MuzeiArtProvider() {

    override fun onLoadRequested(initial: Boolean) {
        val ctx = context ?: return
        val artworks = buildArtworkList(ctx)
        if (artworks.isNotEmpty()) {
            setArtwork(artworks)
        }
    }

    override fun openFile(artwork: Artwork): InputStream {
        val ctx = context ?: throw FileNotFoundException("Provider context unavailable")
        val uri = artwork.persistentUri
        if (uri != null && uri.scheme == "file") {
            val path = uri.path
            if (!path.isNullOrBlank()) {
                val file = File(path)
                if (file.exists() && file.length() > 0L) {
                    return FileInputStream(file)
                }
            }
        }
        val token = artwork.token
        if (!token.isNullOrBlank()) {
            val fallback = CoverArtManager.getLocalCoverFile(ctx, token, CoverArtType.COVER_FULL)
                ?: CoverArtManager.getLocalCoverFile(ctx, token, CoverArtType.COVER_3D)
                ?: CoverArtManager.getLocalCoverFile(ctx, token, CoverArtType.COVER_2D)
            if (fallback != null && fallback.exists()) {
                return FileInputStream(fallback)
            }
        }
        throw FileNotFoundException("Cached cover art not found for ${artwork.title}")
    }

    companion object {
        const val MUZEI_PACKAGE = "net.nurik.roman.muzei"

        fun authority(context: Context): String = "${context.packageName}.muzei"

        fun buildArtworkList(context: Context): List<Artwork> {
            val records = CoverArtManager.readCachedIndex(context)
            return records.mapNotNull { rec ->
                val file = CoverArtManager.getLocalCoverFile(context, rec.gameId, CoverArtType.COVER_FULL)
                    ?: File(rec.localPath).takeIf { it.exists() && it.length() > 256L }
                    ?: return@mapNotNull null

                Artwork(
                    title = rec.title,
                    byline = "${rec.gameId} • ${rec.system} • ${rec.region}",
                    token = rec.gameId,
                    persistentUri = Uri.fromFile(file),
                    webUri = Uri.parse("https://www.gametdb.com/Wii/${rec.gameId}")
                )
            }
        }

        suspend fun syncLibraryCoversToMuzei(context: Context): Int = withContext(Dispatchers.IO) {
            val artworks = buildArtworkList(context)
            if (artworks.isEmpty()) return@withContext 0
            val client = ProviderContract.getProviderClient(context, authority(context))
            client.setArtwork(artworks)
            artworks.size
        }

        fun isMuzeiInstalled(context: Context): Boolean {
            return context.packageManager.getLaunchIntentForPackage(MUZEI_PACKAGE) != null
        }

        fun createOpenMuzeiIntent(context: Context): Intent {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(MUZEI_PACKAGE)
            return launchIntent?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } ?: Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://play.google.com/store/apps/details?id=$MUZEI_PACKAGE")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }
}
