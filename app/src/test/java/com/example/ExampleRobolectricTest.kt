package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.io.CachedCoverRecord
import com.example.io.CoverArtManager
import com.example.io.CoverArtType
import com.example.io.HomebrewClient
import com.example.model.HomebrewCategory
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Wii Manager Mobile", appName)
        assertEquals(
            "https://github.com/mq1/TinyWiiBackupManager",
            context.getString(R.string.credits_original_url)
        )
        assertEquals("GPL-3.0", context.getString(R.string.credits_license_badge))
        assertEquals("https://www.gnu.org/licenses/gpl-3.0.html", context.getString(R.string.credits_license_url))
    }

    @Test
    fun `parse Open Shop Channel v3 catalog JSON`() {
        val sampleJson = """
            [
              {
                "slug": "usbloader_gx",
                "name": "USB Loader GX",
                "author": "blackb0x",
                "version": "r1281",
                "category": "utilities",
                "downloads": 500000,
                "description": {
                  "short": "Load Wii & GameCube backups",
                  "long": "Full USB Loader GX build"
                },
                "assets": {
                  "icon": { "url": "https://hbb1.oscwii.org/api/contents/usbloader_gx/icon.png", "size": 12000 },
                  "binary": { "url": "https://hbb1.oscwii.org/api/contents/usbloader_gx/boot.dol", "size": 2100000 },
                  "meta": { "url": "https://hbb1.oscwii.org/api/contents/usbloader_gx/meta.xml", "size": 1024 },
                  "archive": { "url": "https://hbb1.oscwii.org/api/contents/usbloader_gx/usbloader_gx.zip", "hash": null, "size": 2500000 }
                }
              }
            ]
        """.trimIndent()

        val apps = HomebrewClient.parseCatalogJson(sampleJson)
        assertEquals(1, apps.size)
        val app = apps.first()
        assertEquals("usbloader_gx", app.slug)
        assertEquals("USB Loader GX", app.name)
        assertEquals(HomebrewCategory.UTILITIES, app.category)
        assertEquals("https://hbb1.oscwii.org/api/contents/usbloader_gx/usbloader_gx.zip", app.archiveUrl)
        assertEquals("https://hbb1.oscwii.org/api/contents/usbloader_gx/boot.dol", app.binaryUrl)
        assertEquals("https://hbb1.oscwii.org/api/contents/usbloader_gx/meta.xml", app.metaUrl)
        org.junit.Assert.assertNull(app.archiveMd5Hex)
    }

    @Test
    fun `cover cache index stores and reads cached cover records`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val coverDir = CoverArtManager.getCoversDir(context)
        val fakeCover = File(coverDir, "RMCE01_${CoverArtType.COVER_3D.apiDir}.png")
        fakeCover.writeBytes(ByteArray(512) { 0x42 })

        CoverArtManager.upsertIndexRecord(
            context,
            CachedCoverRecord(
                gameId = "RMCE01",
                title = "Mario Kart Wii",
                system = "Wii",
                region = "USA",
                localPath = fakeCover.absolutePath,
                remoteUrl = "https://art.gametdb.com/wii/cover3D/US/RMCE01.png"
            )
        )

        val records = CoverArtManager.readCachedIndex(context)
        assertTrue(records.any { it.gameId == "RMCE01" && it.title == "Mario Kart Wii" })
    }

    @Test
    fun `app update checker handles empty releases list cleanly`() {
        val result = com.example.io.AppUpdateChecker.parseLatestReleaseFromListJson(
            jsonText = "[]",
            fallbackHtmlUrl = "https://github.com/Demlicc/WiiManager-mobile-/releases/latest",
            currentVersionName = "1.0"
        )
        org.junit.Assert.assertNull(result)
    }

    @Test
    fun `homebrew feeds extract sizes from nested file_size, zip_size, extracted_size, github and custom repos`() {
        val oscJson = """
            [
              {
                "slug": "nested_app",
                "name": "Nested Size App",
                "version": "1.0",
                "category": "utilities",
                "downloads": 100,
                "file_size": { "zip_compressed": 570675, "zip_uncompressed": 1200000 },
                "assets": { "archive": { "url": "https://hbb1.oscwii.org/api/contents/nested_app/nested_app.zip" } }
              },
              {
                "slug": "zip_size_app",
                "name": "Zip Size App",
                "version": "1.1",
                "category": "games",
                "downloads": 90,
                "zip_size": "2048000",
                "assets": { "archive": { "url": "https://hbb1.oscwii.org/api/contents/zip_size_app/zip_size_app.zip" } }
              },
              {
                "slug": "extracted_app",
                "name": "Extracted Size App",
                "version": "2.0",
                "category": "emulators",
                "downloads": 80,
                "extracted_size": 3145728,
                "assets": { "archive": { "url": "https://hbb1.oscwii.org/api/contents/extracted_app/extracted_app.zip" } }
              }
            ]
        """.trimIndent()
        val oscApps = HomebrewClient.parseCatalogJson(oscJson).associateBy { it.slug }
        assertEquals(570675L, oscApps.getValue("nested_app").archiveSizeBytes)
        assertEquals(2048000L, oscApps.getValue("zip_size_app").archiveSizeBytes)
        assertEquals(3145728L, oscApps.getValue("extracted_app").archiveSizeBytes)

        val ghJson = """
            {
              "tag_name": "v4.0",
              "body": "Release notes",
              "assets": [
                {
                  "name": "mytool_wii.zip",
                  "browser_download_url": "https://example.org/mytool_wii.zip",
                  "size": 11114905,
                  "download_count": 42
                }
              ]
            }
        """.trimIndent()
        val ghSpec = com.example.model.CuratedGitHubRepo(
            owner = "tester",
            repo = "mytool",
            slug = "mytool",
            displayName = "My Tool",
            category = HomebrewCategory.UTILITIES,
            fallbackDescription = "Desc"
        )
        val ghApp = com.example.io.HomebrewMultiSourceClient.parseGitHubReleaseJson(ghJson, ghSpec)
        assertEquals(11114905L, ghApp?.archiveSizeBytes)

        val customRepo = com.example.model.CustomHomebrewRepo(
            id = "r1",
            name = "Custom",
            url = "https://example.org/repo.json"
        )
        val customJson = """
            [
              { "name": "App A", "url": "https://example.org/a.zip", "zip_size": 654321 },
              { "name": "App B", "url": "https://example.org/b.dol", "file_size": 98765 }
            ]
        """.trimIndent()
        val customApps = com.example.io.HomebrewMultiSourceClient.parseCustomRepoJson(customJson, customRepo)
            .associateBy { it.name }
        assertEquals(654321L, customApps.getValue("App A").archiveSizeBytes)
        assertEquals(98765L, customApps.getValue("App B").archiveSizeBytes)
    }

    @Test
    fun `background music discovers all bgm raw tracks and persists defaults`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences(
            com.example.audio.BackgroundMusicManager.PREFS_NAME,
            Context.MODE_PRIVATE
        ).edit().clear().commit()

        val discovered = com.example.audio.BackgroundMusicManager.discoverBgmTrackResIds()
        assertEquals(4, discovered.size)
        org.junit.Assert.assertTrue(discovered.contains(R.raw.bgm_morning_menu_routine))
        org.junit.Assert.assertTrue(discovered.contains(R.raw.bgm_rounded_corners))
        org.junit.Assert.assertTrue(discovered.contains(R.raw.bgm_sunday_puzzle_room))
        org.junit.Assert.assertTrue(discovered.contains(R.raw.bgm_tea_on_the_porch))

        // Empty raw class never crashes
        val emptyDiscovered = com.example.audio.BackgroundMusicManager.discoverBgmTrackResIds(Any::class.java)
        assertEquals(0, emptyDiscovered.size)

        val manager = com.example.audio.BackgroundMusicManager(context, discovered)
        assertEquals(true, manager.isEnabled.value)
        assertEquals(0.15f, manager.volume.value, 0.0001f)
        assertEquals(4, manager.trackCount)

        manager.setEnabled(false)
        manager.setVolume(0.42f)
        assertEquals(false, manager.isEnabled.value)
        assertEquals(0.42f, manager.volume.value, 0.0001f)

        // Clamping out-of-range & NaN values
        manager.setVolume(1.5f)
        assertEquals(1.0f, manager.volume.value, 0.0001f)
        manager.setVolume(-0.5f)
        assertEquals(0.0f, manager.volume.value, 0.0001f)
        manager.setVolume(0.35f)

        // Fresh instance restores persisted values from SharedPreferences
        val reloaded = com.example.audio.BackgroundMusicManager(context, discovered)
        assertEquals(false, reloaded.isEnabled.value)
        assertEquals(0.35f, reloaded.volume.value, 0.0001f)

        // Empty track list silently skips without crashing
        val emptyManager = com.example.audio.BackgroundMusicManager(context, emptyList())
        emptyManager.setEnabled(true)
        emptyManager.onAppResume()
        emptyManager.onAppPause()
        emptyManager.release()
    }

    @Test
    fun `shuffled track playlist never repeats consecutively and cycles all tracks`() {
        val tracks = listOf("bgm_a", "bgm_b", "bgm_c", "bgm_d")
        val playlist = com.example.audio.ShuffledTrackPlaylist(tracks, kotlin.random.Random(12345))

        var previous: String? = null
        repeat(20) {
            val cycle = mutableSetOf<String>()
            repeat(tracks.size) {
                val next = playlist.nextTrack()
                org.junit.Assert.assertNotNull(next)
                org.junit.Assert.assertNotEquals("Track repeated back-to-back", previous, next)
                previous = next
                cycle.add(next!!)
            }
            assertEquals(tracks.toSet(), cycle)
        }

        // Different seeds produce varied starting tracks
        val starts = (1..25).map { seed ->
            com.example.audio.ShuffledTrackPlaylist(tracks, kotlin.random.Random(seed)).nextTrack()
        }.toSet()
        org.junit.Assert.assertTrue("Expected randomized starting tracks, got $starts", starts.size >= 2)

        // Single-track and empty-track edge cases
        val single = com.example.audio.ShuffledTrackPlaylist(listOf("bgm_only"))
        assertEquals("bgm_only", single.nextTrack())
        assertEquals("bgm_only", single.nextTrack())
        val empty = com.example.audio.ShuffledTrackPlaylist<String>(emptyList())
        org.junit.Assert.assertNull(empty.nextTrack())
    }

    @Test
    fun `dynamic update checker skips drafts and unsigned apks and compares v1_0_10 over v1_0_9 numerically`() {
        val listJson = """
            [
              {
                "tag_name": "v1.0.12",
                "draft": true,
                "html_url": "https://github.com/Demlicc/WiiManager-mobile-/releases/tag/v1.0.12",
                "published_at": "2026-12-28T15:00:00Z",
                "assets": [
                  {
                    "name": "WiiManagerMobile-v1.0.12.apk",
                    "size": 12345678,
                    "browser_download_url": "https://github.com/Demlicc/WiiManager-mobile-/releases/download/v1.0.12/WiiManagerMobile-v1.0.12.apk"
                  }
                ]
              },
              {
                "tag_name": "v1.0.11",
                "draft": false,
                "html_url": "https://github.com/Demlicc/WiiManager-mobile-/releases/tag/v1.0.11",
                "published_at": "2026-12-28T14:00:00Z",
                "assets": [
                  {
                    "name": "app-release-unsigned.apk",
                    "size": 9999999,
                    "browser_download_url": "https://github.com/Demlicc/WiiManager-mobile-/releases/download/v1.0.11/app-release-unsigned.apk"
                  }
                ]
              },
              {
                "tag_name": "v1.0.9",
                "draft": false,
                "html_url": "https://github.com/Demlicc/WiiManager-mobile-/releases/tag/v1.0.9",
                "published_at": "2026-12-28T12:00:00Z",
                "assets": [
                  {
                    "name": "WiiManagerMobile-v1.0.9.apk",
                    "size": 11111111,
                    "browser_download_url": "https://github.com/Demlicc/WiiManager-mobile-/releases/download/v1.0.9/WiiManagerMobile-v1.0.9.apk"
                  }
                ]
              },
              {
                "tag_name": "v1.0.10",
                "draft": false,
                "body": "Dynamic release notes",
                "html_url": "https://github.com/Demlicc/WiiManager-mobile-/releases/tag/v1.0.10",
                "published_at": "2026-12-28T13:00:00Z",
                "assets": [
                  {
                    "name": "WiiManagerMobile-v1.0.10-unsigned.apk",
                    "size": 12000000,
                    "browser_download_url": "https://github.com/Demlicc/WiiManager-mobile-/releases/download/v1.0.10/WiiManagerMobile-v1.0.10-unsigned.apk"
                  },
                  {
                    "name": "WiiManagerMobile-v1.0.10.apk",
                    "size": 15728640,
                    "browser_download_url": "https://github.com/Demlicc/WiiManager-mobile-/releases/download/v1.0.10/WiiManagerMobile-v1.0.10.apk"
                  }
                ]
              }
            ]
        """.trimIndent()

        val chosen = com.example.io.AppUpdateChecker.parseLatestReleaseFromListJson(
            jsonText = listJson,
            fallbackHtmlUrl = "https://github.com/Demlicc/WiiManager-mobile-/releases/latest",
            currentVersionName = "1.0.9"
        )
        org.junit.Assert.assertNotNull(chosen)
        assertEquals("v1.0.10", chosen!!.tagName)
        assertEquals("WiiManagerMobile-v1.0.10.apk", chosen.apkFileName)
        assertEquals(15728640L, chosen.apkSizeBytes)
        assertEquals(
            "https://github.com/Demlicc/WiiManager-mobile-/releases/download/v1.0.10/WiiManagerMobile-v1.0.10.apk",
            chosen.apkDownloadUrl
        )
        assertTrue(
            com.example.io.AppUpdateChecker.isNewerRelease(
                tagName = "v1.0.10",
                assetTimestampMs = chosen.publishedAtEpochMs,
                currentVersionName = "1.0.9",
                currentBuildTimeMs = chosen.publishedAtEpochMs
            )
        )
        org.junit.Assert.assertFalse(
            com.example.io.AppUpdateChecker.isNewerRelease(
                tagName = "v1.0.9",
                assetTimestampMs = chosen.publishedAtEpochMs,
                currentVersionName = "1.0.10",
                currentBuildTimeMs = chosen.publishedAtEpochMs
            )
        )
    }

    @Test
    fun `update cache cleanup removes installed and stale apks while keeping fresh newer apk`() {
        kotlinx.coroutines.runBlocking {
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val cacheDir = com.example.io.AppUpdateInstaller.updatesCacheDir(context)
            cacheDir.deleteRecursively()
            cacheDir.mkdirs()

            val nowMs = 1_700_000_000_000L
            val installedApk = File(cacheDir, "WiiManagerMobile-v1.0.10.apk").apply {
                writeBytes(ByteArray(2048))
                setLastModified(nowMs - 60_000L)
            }
            val staleApk = File(cacheDir, "WiiManagerMobile-v1.0.99.apk").apply {
                writeBytes(ByteArray(4096))
                setLastModified(nowMs - (49L * 60L * 60L * 1000L))
            }
            val freshNewerApk = File(cacheDir, "WiiManagerMobile-v1.0.15.apk").apply {
                writeBytes(ByteArray(1024))
                setLastModified(nowMs - 60_000L)
            }

            // Verify FileProvider exposes cacheDir/wmm_updates/ cleanly
            val providerUri = androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                freshNewerApk
            )
            assertTrue(providerUri.toString().contains("wmm_updates"))

            com.example.io.AppUpdateInstaller.recordPendingInstall(
                context = context,
                apkFileName = installedApk.name,
                expectedVersion = "v1.0.10",
                expectedVersionCode = 210,
                timestampMs = nowMs - 60_000L
            )

            val report = com.example.io.AppUpdateInstaller.cleanupCachedUpdateApks(
                context = context,
                currentVersionName = "1.0.10",
                currentVersionCode = 210,
                nowMs = nowMs
            )

            assertEquals(2, report.deletedFiles)
            assertEquals(6144L, report.freedBytes)
            org.junit.Assert.assertFalse(installedApk.exists())
            org.junit.Assert.assertFalse(staleApk.exists())
            assertTrue(freshNewerApk.exists())
            cacheDir.deleteRecursively()
        }
    }
}
