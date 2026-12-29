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

    @Test
    fun `smart repo detector enforces HTTPS and classifies JSON, Forge, MediaWiki, direct files, and plain HTML`() {
        // Strict HTTPS-only enforcement
        assertEquals(
            com.example.io.RepoDetectionErrorKind.HTTP_NOT_ALLOWED,
            com.example.io.HomebrewRepoDetector.validateHttpsUrl("http://wiibrew.org/w/api.php")
        )
        org.junit.Assert.assertNull(
            com.example.io.HomebrewRepoDetector.validateHttpsUrl("https://wiibrew.org/w/api.php")
        )

        // Forge URL auto-resolution (Cases B & C)
        val ghResolved = com.example.io.HomebrewRepoDetector.resolveForgeApiUrl("https://github.com/wiidev/usbloadergx")
        assertEquals(com.example.model.HomebrewRepoType.GITHUB_RELEASES, ghResolved?.first)
        assertEquals("https://api.github.com/repos/wiidev/usbloadergx/releases", ghResolved?.second?.first)

        val ghSearch = com.example.io.HomebrewRepoDetector.resolveForgeApiUrl(
            "https://api.github.com/search/repositories?q=topic:wii-homebrew"
        )
        assertEquals(com.example.model.HomebrewRepoType.GITHUB_SEARCH, ghSearch?.first)

        val glResolved = com.example.io.HomebrewRepoDetector.resolveForgeApiUrl("https://gitlab.com/team/wii-tool")
        assertEquals(com.example.model.HomebrewRepoType.GITLAB_RELEASES, glResolved?.first)
        assertEquals("https://gitlab.com/api/v4/projects/team%2Fwii-tool/releases", glResolved?.second?.first)

        val cbResolved = com.example.io.HomebrewRepoDetector.resolveForgeApiUrl("https://codeberg.org/dev/homebrew-app")
        assertEquals(com.example.model.HomebrewRepoType.CODEBERG_RELEASES, cbResolved?.first)
        assertEquals("https://codeberg.org/api/v1/repos/dev/homebrew-app/releases", cbResolved?.second?.first)

        // Case A: libget JSON + Wii U marker detection
        val libgetRes = com.example.io.HomebrewRepoDetector.classifyPayload(
            originalUrl = "https://wiiu.cdn.fortheusers.org/repo.json",
            contentType = "application/json",
            body = """{"packages":[{"name":"nuspli","title":"NUSspli","author":"V10lator","version":"1.0"}]}"""
        ) as com.example.io.RepoDetectionResult.SupportedRepo
        assertEquals(com.example.model.HomebrewRepoType.LIBGET_JSON, libgetRes.detectedType)
        assertTrue(libgetRes.isWiiUOnly)
        assertEquals(1, libgetRes.previewCount)

        // Case D: MediaWiki HTML marker detection
        val wikiRes = com.example.io.HomebrewRepoDetector.classifyPayload(
            originalUrl = "https://wiibrew.org/wiki/Main_Page",
            contentType = "text/html; charset=UTF-8",
            body = """<!DOCTYPE html><html><head><title>WiiBrew</title><meta name="generator" content="MediaWiki 1.40"/></head><body></body></html>"""
        ) as com.example.io.RepoDetectionResult.SupportedRepo
        assertEquals(com.example.model.HomebrewRepoType.MEDIAWIKI, wikiRes.detectedType)
        assertEquals("https://wiibrew.org/w/api.php", wikiRes.resolvedApiUrl)

        // Case E: Direct archive download Content-Type
        val zipRes = com.example.io.HomebrewRepoDetector.classifyPayload(
            originalUrl = "https://example.org/files/my_homebrew.zip",
            contentType = "application/zip",
            body = ""
        ) as com.example.io.RepoDetectionResult.DirectDownloadFile
        assertEquals("my_homebrew", zipRes.suggestedSlug)
        assertEquals(".zip", zipRes.fileExtension)

        // Case F: Plain HTML website returns clean PLAIN_WEBSITE_HTML instead of JSON parse error
        val plainHtml = com.example.io.HomebrewRepoDetector.classifyPayload(
            originalUrl = "https://example.org/blog",
            contentType = "text/html",
            body = "<!DOCTYPE html><html><head><title>Normal Website</title></head><body>Hello</body></html>"
        ) as com.example.io.RepoDetectionResult.Unsupported
        assertEquals(com.example.io.RepoDetectionErrorKind.PLAIN_WEBSITE_HTML, plainHtml.errorKind)
    }

    @Test
    fun `libget and GitHub search parsers produce clean entries and source toggles persist in SharedPreferences`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences(
            com.example.repository.HomebrewSourcePreferences.PREFS_NAME,
            Context.MODE_PRIVATE
        ).edit().clear().commit()

        val prefs = com.example.repository.HomebrewSourcePreferences(context)
        val defaults = prefs.currentToggles()
        assertTrue(defaults.oscEnabled)
        assertTrue(defaults.githubCuratedEnabled)
        org.junit.Assert.assertFalse(defaults.wiibrewEnabled)
        org.junit.Assert.assertFalse(defaults.githubSearchEnabled)
        org.junit.Assert.assertFalse(defaults.forTheUsersWiiUEnabled)

        // Disabling built-in sources leaves hasAnyEnabledSource == false when no custom repos are active
        prefs.setOscEnabled(false)
        prefs.setGitHubCuratedEnabled(false)
        org.junit.Assert.assertFalse(prefs.currentToggles().hasAnyEnabledSource(emptyList()))
        assertEquals(0, prefs.currentToggles().enabledCount(emptyList()))

        // Enabling a preset persists across fresh instance creation
        prefs.setPresetEnabled(com.example.model.HomebrewPresetId.WIIBREW_WIKI, true)
        val reloaded = com.example.repository.HomebrewSourcePreferences(context)
        org.junit.Assert.assertFalse(reloaded.currentToggles().oscEnabled)
        assertTrue(reloaded.currentToggles().wiibrewEnabled)
        assertTrue(reloaded.currentToggles().hasAnyEnabledSource(emptyList()))

        // Verify libget parser marks Wii U packages and builds HTTPS archive URL
        val libgetRepo = com.example.model.CustomHomebrewRepo(
            id = "preset_ftu",
            name = "ForTheUsers",
            url = "https://wiiu.cdn.fortheusers.org/repo.json",
            repoType = com.example.model.HomebrewRepoType.LIBGET_JSON,
            isWiiUOnly = true
        )
        val libgetApps = com.example.io.HomebrewMultiSourceClient.parseLibgetRepoJson(
            """{"packages":[{"name":"savemii","title":"SaveMii","author":"Ryuzaki","version":"1.6","category":"tool","description":"Manage Wii U saves","filesize":512}]}""",
            libgetRepo
        )
        assertEquals(1, libgetApps.size)
        assertEquals("https://wiiu.cdn.fortheusers.org/zips/savemii.zip", libgetApps.first().archiveUrl)
        assertTrue(libgetApps.first().isWiiUOnly)
        assertTrue(libgetApps.first().isDirectDownloadable)

        // Verify GitHub Search parser builds clean discovery entries with safe Releases pageUrl
        val ghSearchRepo = com.example.model.CustomHomebrewRepo(
            id = "preset_github_search",
            name = "GitHub Search",
            url = "https://api.github.com/search/repositories?q=topic:wii-homebrew",
            repoType = com.example.model.HomebrewRepoType.GITHUB_SEARCH
        )
        val searchApps = com.example.io.HomebrewMultiSourceClient.parseGitHubSearchJson(
            """{"items":[{"name":"WiiTool","full_name":"dev/WiiTool","html_url":"https://github.com/dev/WiiTool","description":"Utility for Wii","stargazers_count":42,"owner":{"login":"dev"}}]}""",
            ghSearchRepo
        )
        assertEquals(1, searchApps.size)
        org.junit.Assert.assertFalse(searchApps.first().isDirectDownloadable)
        assertEquals("https://github.com/dev/WiiTool/releases", searchApps.first().pageUrl)
    }

    @Test
    fun `ftp preferences persist settings and ftp manager validates paths, large files, and scrubs passwords`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences(
            com.example.ftp.FtpPreferences.PREFS_NAME,
            Context.MODE_PRIVATE
        ).edit().clear().commit()

        val prefs = com.example.ftp.FtpPreferences(context)
        val initial = prefs.loadConfig(fallbackHost = "192.168.178.42")
        assertEquals("192.168.178.42", initial.host)
        assertEquals(21, initial.port)
        assertEquals("anonymous", initial.effectiveUsername)
        assertTrue(initial.passiveMode)

        val custom = com.example.ftp.FtpConnectionConfig(
            host = "192.168.1.50",
            port = 2121,
            username = "wii",
            password = "secret-password",
            passiveMode = false
        )
        prefs.saveConfig(custom)
        val reloaded = prefs.loadConfig()
        assertEquals(custom, reloaded)

        // Validation
        assertEquals(
            com.example.ftp.FtpErrorKind.INVALID_HOST,
            com.example.ftp.WiiFtpManager.validateConfig(custom.copy(host = "ftp://192.168.1.50"))
        )
        assertEquals(
            com.example.ftp.FtpErrorKind.INVALID_PORT,
            com.example.ftp.WiiFtpManager.validateConfig(custom.copy(port = 0))
        )
        org.junit.Assert.assertNull(com.example.ftp.WiiFtpManager.validateConfig(custom))

        // 100 MB large file warning threshold
        org.junit.Assert.assertFalse(com.example.ftp.WiiFtpManager.isLargeFileWarningRequired(100L * 1024L * 1024L))
        assertTrue(com.example.ftp.WiiFtpManager.isLargeFileWarningRequired(100L * 1024L * 1024L + 1L))

        // Path normalization & traversal protection
        assertEquals("/apps/usbloadergx", com.example.ftp.WiiFtpManager.normalizeDirPath("/apps/usbloadergx/"))
        assertEquals("/apps", com.example.ftp.WiiFtpManager.parentRemotePath("/apps/usbloadergx"))
        assertEquals("/", com.example.ftp.WiiFtpManager.parentRemotePath("/apps"))
        org.junit.Assert.assertFalse(com.example.ftp.WiiFtpManager.isValidRemoteName(".."))
        org.junit.Assert.assertFalse(com.example.ftp.WiiFtpManager.isValidRemoteName("../evil"))
        assertTrue(com.example.ftp.WiiFtpManager.isValidRemoteName("boot.dol"))

        // Speed formatting & password scrubbing for logs
        assertEquals("512 KB/s", com.example.ftp.WiiFtpManager.formatSpeed(512L * 1024L))
        assertEquals("1.50 MB/s", com.example.ftp.WiiFtpManager.formatSpeed((1.5 * 1024.0 * 1024.0).toLong()))
        val scrubbed = com.example.ftp.WiiFtpManager.sanitizeLogText(
            "530 Login failed for secret-password\r\n",
            password = "secret-password"
        )
        org.junit.Assert.assertFalse(scrubbed.contains("secret-password"))
        assertTrue(scrubbed.contains("***"))
    }

    @Test
    fun `cloud and nas client validates HTTPS WebDAV, parses PROPFIND XML, checks cache space, and cleans up temp files`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences(
            com.example.cloud.CloudNasPreferences.PREFS_NAME,
            Context.MODE_PRIVATE
        ).edit().clear().commit()

        // 1. Preferences persistence for NAS servers & SAF folders
        val prefs = com.example.cloud.CloudNasPreferences(context)
        val webdavServer = com.example.cloud.SavedCloudServer(
            id = "srv_webdav",
            name = "Home Nextcloud",
            protocol = com.example.cloud.CloudServerProtocol.WEBDAV_HTTPS,
            hostOrUrl = "https://nas.local/remote.php/dav/files/alex/",
            port = 443,
            username = "alex",
            password = "top-secret-password",
            startPath = "/WiiGames"
        )
        prefs.upsertServer(webdavServer)
        prefs.upsertSafFolder(
            com.example.cloud.LinkedCloudSafFolder(
                id = "saf_1",
                displayName = "Google Drive / Wii",
                treeUriString = "content://com.google.android.apps.docs.storage/tree/test"
            )
        )
        val reloaded = com.example.cloud.CloudNasPreferences(context)
        assertEquals(1, reloaded.serversFlow.value.size)
        assertEquals("Home Nextcloud", reloaded.serversFlow.value.first().name)
        assertEquals("/WiiGames", reloaded.serversFlow.value.first().startPath)
        assertEquals(1, reloaded.safFoldersFlow.value.size)

        // 2. WebDAV strictly requires HTTPS (rejects plaintext HTTP)
        org.junit.Assert.assertNotNull(
            com.example.cloud.CloudNasClient.validateServerConfig(
                webdavServer.copy(hostOrUrl = "http://nas.local/webdav")
            )
        )
        org.junit.Assert.assertNull(
            com.example.cloud.CloudNasClient.validateServerConfig(webdavServer)
        )

        // 3. Supported file extensions check
        listOf("game.rvz", "game.wia", "game.iso", "game.wbfs", "game.wbf1", "gc.gcz", "gc.gcm", "pack.zip", "pack.7z", "mario.n64", "zelda.z64", "metroid.sfc").forEach {
            assertTrue("Expected $it to be supported", com.example.cloud.CloudSupportedExtensions.isSupported(it))
        }
        org.junit.Assert.assertFalse(com.example.cloud.CloudSupportedExtensions.isSupported("notes.txt"))

        // 4. WebDAV PROPFIND XML parsing skips self directory & unsupported files
        val propfindXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:multistatus xmlns:d="DAV:">
              <d:response>
                <d:href>/dav/WiiGames/</d:href>
                <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
              </d:response>
              <d:response>
                <d:href>/dav/WiiGames/GameCube/</d:href>
                <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
              </d:response>
              <d:response>
                <d:href>/dav/WiiGames/Mario%20Galaxy.rvz</d:href>
                <d:propstat><d:prop><d:resourcetype/><d:getcontentlength>1450000000</d:getcontentlength></d:prop></d:propstat>
              </d:response>
              <d:response>
                <d:href>/dav/WiiGames/readme.txt</d:href>
                <d:propstat><d:prop><d:resourcetype/><d:getcontentlength>128</d:getcontentlength></d:prop></d:propstat>
              </d:response>
            </d:multistatus>
        """.trimIndent()
        val entries = com.example.cloud.CloudNasClient.parseWebDavPropfindXml(
            xmlText = propfindXml,
            requestDirUrl = "https://nas.local/dav/WiiGames/"
        )
        assertEquals(2, entries.size)
        assertTrue(entries[0].isDirectory)
        assertEquals("GameCube", entries[0].name)
        org.junit.Assert.assertFalse(entries[1].isDirectory)
        assertEquals("Mario Galaxy.rvz", entries[1].name)
        assertEquals(1450000000L, entries[1].sizeBytes)

        // 5. StatFs storage evaluation with 32 MiB safety margin
        val enough = com.example.cloud.CloudNasClient.evaluateStorageSpace(
            availableBytes = 200L * 1024L * 1024L,
            expectedFileBytes = 100L * 1024L * 1024L
        )
        assertTrue(enough is com.example.cloud.CloudStorageCheckResult.EnoughSpace)
        val tooSmall = com.example.cloud.CloudNasClient.evaluateStorageSpace(
            availableBytes = 110L * 1024L * 1024L,
            expectedFileBytes = 100L * 1024L * 1024L
        )
        assertTrue(tooSmall is com.example.cloud.CloudStorageCheckResult.InsufficientSpace)

        // 6. Confined temp file creation & cleanup
        val tempFile = com.example.cloud.CloudNasClient.createSafeTempFile(context, "../../SuperMario.rvz")
        tempFile.writeBytes(ByteArray(16))
        assertTrue(tempFile.exists())
        assertTrue(tempFile.name.endsWith(".rvz"))
        assertTrue(tempFile.canonicalPath.startsWith(com.example.cloud.CloudNasClient.tempCacheDir(context).canonicalPath))
        com.example.cloud.CloudNasClient.deleteTempFileQuietly(tempFile)
        org.junit.Assert.assertFalse(tempFile.exists())
    }

    @Test
    fun `cloud upload client sanitizes target folders, builds HTTPS WebDAV PUT URLs, and streams with cancellation`() {
        // 1. Target folder sanitization & default folder suggestions
        assertEquals(
            "/WiiSaves",
            com.example.cloud.CloudNasUploadClient.sanitizeTargetFolderPath("/WiiSaves/", "/WiiSaves/")
        )
        assertEquals(
            "/WiiGames/Sub",
            com.example.cloud.CloudNasUploadClient.sanitizeTargetFolderPath("../../WiiGames\\Sub//", "/WiiGames/")
        )
        assertEquals(
            listOf("WiiSaves", "Mario"),
            com.example.cloud.CloudNasUploadClient.folderSegments("/WiiSaves/Mario/")
        )

        // 2. Save files are browsable but not flagged as convertible game ROMs
        listOf("data.bin", "zelda.gci", "memcard.raw", "pokemon.sav").forEach {
            assertTrue("Expected $it to be recognized as save file", com.example.cloud.CloudSupportedExtensions.isSaveFile(it))
            assertTrue("Expected $it to be browsable", com.example.cloud.CloudSupportedExtensions.isBrowsableFile(it))
            org.junit.Assert.assertFalse("Save $it should not be marked convertible game", com.example.cloud.CloudSupportedExtensions.isSupported(it))
        }

        // 3. WebDAV PUT URL builder enforces HTTPS and encodes spaces safely
        val httpsServer = com.example.cloud.SavedCloudServer(
            id = "srv_dav",
            name = "Nextcloud",
            protocol = com.example.cloud.CloudServerProtocol.WEBDAV_HTTPS,
            hostOrUrl = "https://nas.local/remote.php/dav/files/alex/",
            port = 443
        )
        val putUrl = com.example.cloud.CloudNasClient.buildWebDavFileUrl(httpsServer, "/WiiSaves/", "Mario Save.gci")
        assertEquals("https://nas.local/remote.php/dav/files/alex/WiiSaves/Mario%20Save.gci", putUrl)
        org.junit.Assert.assertNull(
            com.example.cloud.CloudNasClient.buildWebDavFileUrl(
                httpsServer.copy(hostOrUrl = "http://nas.local/dav"),
                "/WiiSaves/",
                "data.bin"
            )
        )

        // 4. Streaming RequestBody transfers exact payload without buffering whole file and respects cancel()
        val payload = ByteArray(150_000) { idx -> (idx % 251).toByte() }
        val handle = com.example.cloud.CloudNasClient.DownloadHandle()
        var lastReportedBytes = 0L
        val body = com.example.cloud.CloudNasUploadClient.createStreamingUploadBody(
            openInput = { java.io.ByteArrayInputStream(payload) },
            fileName = "data.bin",
            totalBytes = payload.size.toLong(),
            handle = handle,
            onBytesWritten = { written, _ -> lastReportedBytes = written }
        )
        assertEquals(payload.size.toLong(), body.contentLength())
        val sink = okio.Buffer()
        body.writeTo(sink)
        assertEquals(payload.size.toLong(), lastReportedBytes)
        org.junit.Assert.assertArrayEquals(payload, sink.readByteArray())

        // Cancelled handle aborts immediately with DownloadCancelledException
        val cancelledHandle = com.example.cloud.CloudNasClient.DownloadHandle().apply { cancel() }
        val cancelledBody = com.example.cloud.CloudNasUploadClient.createStreamingUploadBody(
            openInput = { java.io.ByteArrayInputStream(payload) },
            fileName = "data.bin",
            totalBytes = payload.size.toLong(),
            handle = cancelledHandle,
            onBytesWritten = { _, _ -> }
        )
        var caughtCancel = false
        try {
            cancelledBody.writeTo(okio.Buffer())
        } catch (_: com.example.cloud.CloudNasClient.DownloadCancelledException) {
            caughtCancel = true
        }
        assertTrue("Expected cancelled upload stream to abort cleanly", caughtCancel)
    }

    @Test
    fun `background music manager loads prefs synchronously, retries transient focus denial, and never disables prefs on error`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences(
            com.example.audio.BackgroundMusicManager.PREFS_NAME,
            Context.MODE_PRIVATE
        )
        prefs.edit()
            .clear()
            .putBoolean(com.example.audio.BackgroundMusicManager.KEY_BGM_ENABLED, true)
            .putFloat(com.example.audio.BackgroundMusicManager.KEY_BGM_VOLUME, 0.2f)
            .commit()

        val focusCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val playerCreations = java.util.concurrent.atomic.AtomicInteger(0)
        val loggedEvents = mutableListOf<Pair<com.example.model.LogSeverity, String>>()

        // Use an invalid raw resource id on purpose to also verify prepare errors never turn off KEY_BGM_ENABLED
        val manager = com.example.audio.BackgroundMusicManager(
            context = context,
            trackResIds = listOf(123456),
            retryDelayMs = 10L,
            externalMusicCheck = { false },
            audioFocusRequester = {
                if (focusCalls.incrementAndGet() == 1) {
                    android.media.AudioManager.AUDIOFOCUS_REQUEST_FAILED
                } else {
                    android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                }
            },
            playerFactory = {
                playerCreations.incrementAndGet()
                android.media.MediaPlayer()
            }
        )

        // 1. Synchronous preference read before first start
        assertTrue(manager.isEnabled.value)
        assertEquals(0.2f, manager.volume.value, 0.001f)

        // 2. First ON_RESUME gets transient focus denial -> schedules delayed retry & buffers startup log
        manager.onAppResume()
        assertEquals(1, focusCalls.get())
        assertEquals(0, playerCreations.get())

        // Attaching log callback flushes buffered early startup log
        manager.setLogCallback { sev, msg -> loggedEvents.add(sev to msg) }
        assertTrue("Expected deferred start log to be flushed", loggedEvents.any { it.second.contains("deferred") })

        // 3. Advance main looper so delayed retry runs, obtains audio focus, and attempts MediaPlayer init
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
        assertEquals(2, focusCalls.get())
        assertEquals(1, playerCreations.get())

        // 4. Even when raw resource loading fails in unit test, KEY_BGM_ENABLED must stay true in SharedPreferences
        assertTrue(manager.isEnabled.value)
        assertTrue(prefs.getBoolean(com.example.audio.BackgroundMusicManager.KEY_BGM_ENABLED, false))
        assertTrue("Expected prepare failure log", loggedEvents.any { it.second.contains("prepareAsync failed") })

        // 5. ON_PAUSE cleanly pauses/abandons without disabling preference
        manager.onAppPause()
        assertTrue(prefs.getBoolean(com.example.audio.BackgroundMusicManager.KEY_BGM_ENABLED, false))
        manager.release()
    }

    @Test
    fun `coil image cache is capped at 25 MiB globally and startup cleanup removes orphaned cache files`() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // 1. Verify bounded Coil disk cache limit (25 MiB, <= 30 MiB) and global installation
        assertEquals(25L * 1024L * 1024L, com.example.io.HomebrewImageLoader.DISK_CACHE_BYTES)
        com.example.io.HomebrewImageLoader.installAsGlobalImageLoader(context)
        val globalLoader = coil.Coil.imageLoader(context)
        val diskCache = globalLoader.diskCache
        org.junit.Assert.assertNotNull(diskCache)
        assertEquals(com.example.io.HomebrewImageLoader.DISK_CACHE_BYTES, diskCache!!.maxSize)

        // 2. Verify legacy Coil default image_cache cleanup
        val legacyCoilDir = File(context.cacheDir, com.example.io.HomebrewImageLoader.LEGACY_COIL_DEFAULT_CACHE_DIR).apply { mkdirs() }
        File(legacyCoilDir, "old_tile.0").writeBytes(ByteArray(2048) { 0x42 })
        val freedLegacy = com.example.io.HomebrewImageLoader.cleanupLegacyDefaultCoilCache(context)
        assertTrue("Expected legacy Coil cache bytes to be freed", freedLegacy >= 2048L)
        org.junit.Assert.assertFalse(legacyCoilDir.exists())

        // 3. Verify cold-start cleanup removes even fresh (<24h) orphaned files in wmm_cloud_tmp
        val cloudTmp = com.example.cloud.CloudNasClient.createSafeTempFile(context, "interrupted_game.wbfs")
        cloudTmp.writeBytes(ByteArray(1024) { 0x11 })
        assertTrue(cloudTmp.exists())
        val removedCloud = com.example.cloud.CloudNasClient.cleanupAllTempFilesOnStartup(context)
        assertTrue("Expected orphaned cloud temp entry to be removed", removedCloud >= 1)
        org.junit.Assert.assertFalse(cloudTmp.exists())

        // 4. Verify orphaned root cacheDir temp files are deleted while legitimate cache files survive
        val oscPart = File(context.cacheDir, "osc_test_123.part").apply { writeText("partial") }
        val wiiloadPart = File(context.cacheDir, "wiiload_local_999.part").apply { writeText("partial") }
        val selfTestDir = File(context.cacheDir, "wmm_selftest_leftover").apply {
            mkdirs()
            File(this, "probe.bin").writeText("probe")
        }
        val githubCatalog = File(context.cacheDir, "github_homebrew_catalog_v1.json").apply { writeText("{}") }

        val removedRoot = com.example.viewmodel.TinyWiiViewModel.cleanupOrphanedRootCacheTempFiles(context)
        assertTrue(removedRoot >= 3)
        org.junit.Assert.assertFalse(oscPart.exists())
        org.junit.Assert.assertFalse(wiiloadPart.exists())
        org.junit.Assert.assertFalse(selfTestDir.exists())
        assertTrue("Legitimate small catalog cache must be preserved", githubCatalog.exists())
        githubCatalog.delete()
    }

    @Test
    fun `internal storage library labels never mention USB or SD and formatReadableFolderPath formats SAF paths cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // Readable SAF path formatting
        assertEquals(
            "/Download/WiiGames",
            com.example.io.SafTreeHelper.formatReadableFolderPath(
                "content://com.android.externalstorage.documents/tree/primary%3ADownload%2FWiiGames",
                "WiiGames"
            )
        )
        assertEquals(
            "/",
            com.example.io.SafTreeHelper.formatReadableFolderPath(
                "content://com.android.externalstorage.documents/tree/primary%3A",
                "Internal"
            )
        )
        assertEquals(
            "1A2B-3C4D:/wbfs",
            com.example.io.SafTreeHelper.formatReadableFolderPath(
                "content://com.android.externalstorage.documents/tree/1A2B-3C4D%3Awbfs",
                "wbfs"
            )
        )
        assertEquals(
            "WiiGames",
            com.example.io.SafTreeHelper.formatReadableFolderPath("", "WiiGames")
        )

        // Verify EN and DE internal-storage Library strings never falsely say USB or SD
        val internalResIds = listOf(
            R.string.library_header_internal_subtitle,
            R.string.library_internal_empty_title,
            R.string.library_internal_helper,
            R.string.library_internal_pick_folder_btn,
            R.string.library_internal_dialog_title,
            R.string.action_add_internal_folder
        )
        listOf(java.util.Locale.ENGLISH, java.util.Locale.GERMAN).forEach { locale ->
            val cfg = android.content.res.Configuration(context.resources.configuration)
            cfg.setLocale(locale)
            val localized = context.createConfigurationContext(cfg)
            internalResIds.forEach { resId ->
                val text = localized.getString(resId)
                assertTrue("Expected non-blank internal string for $locale", text.isNotBlank())
                org.junit.Assert.assertFalse(
                    "Internal storage string '$text' ($locale) must not reference USB",
                    text.contains("USB", ignoreCase = true)
                )
                org.junit.Assert.assertFalse(
                    "Internal storage string '$text' ($locale) must not reference SD-Karte/SD card",
                    text.contains("SD-", ignoreCase = true) || text.contains("SD ", ignoreCase = true)
                )
            }
            val usbHeader = localized.getString(R.string.library_header_usb_sd_subtitle)
            assertTrue("USB/SD header ($locale) should clearly indicate USB / SD", usbHeader.contains("USB", ignoreCase = true))
        }
    }

    @Test
    fun `app update release notes parser cleans markdown and handles empty body honestly`() {
        val rawMarkdown = """
            <!-- auto-generated -->
            ## Was ist neu?
            - **Interner Speicher:** Klare Beschriftung ohne `USB / SD`-Verwechslung
            * Verbesserter [In-App-Updater](https://github.com/Demlicc/WiiManager-mobile-/releases)
            ---
            ### Hinweise
            APK herunterladen und *direkt* installieren.
        """.trimIndent()

        val formatted = com.example.io.AppUpdateChecker.formatReleaseNotes(rawMarkdown)
        assertEquals(4, formatted.size)
        // Top redundant "Was ist neu?" heading is skipped because the dialog header already displays it
        assertEquals(com.example.io.ReleaseNoteLineKind.BULLET, formatted[0].kind)
        assertEquals("Interner Speicher: Klare Beschriftung ohne USB / SD-Verwechslung", formatted[0].text)
        assertEquals(com.example.io.ReleaseNoteLineKind.BULLET, formatted[1].kind)
        assertEquals("Verbesserter In-App-Updater", formatted[1].text)
        assertEquals(com.example.io.ReleaseNoteLineKind.HEADING, formatted[2].kind)
        assertEquals("Hinweise", formatted[2].text)
        assertEquals(com.example.io.ReleaseNoteLineKind.PARAGRAPH, formatted[3].kind)
        assertEquals("APK herunterladen und direkt installieren.", formatted[3].text)

        // Empty or comment-only body returns an empty list so UI renders the honest fallback string
        assertTrue(com.example.io.AppUpdateChecker.formatReleaseNotes("").isEmpty())
        assertTrue(com.example.io.AppUpdateChecker.formatReleaseNotes("   \n<!-- empty -->\n---").isEmpty())

        // Verify JSON body extraction on release object with null/empty body vs populated body
        val jsonWithBody = """
            {
              "tag_name": "v1.0.42",
              "name": "Wii Manager Mobile v1.0.42",
              "body": "## Was ist neu?\n- Schnellerer Start",
              "html_url": "https://github.com/Demlicc/WiiManager-mobile-/releases/tag/v1.0.42",
              "published_at": "2026-12-29T12:00:00Z",
              "assets": [
                {
                  "name": "WiiManagerMobile-v1.0.42.apk",
                  "browser_download_url": "https://github.com/Demlicc/WiiManager-mobile-/releases/download/v1.0.42/WiiManagerMobile-v1.0.42.apk",
                  "size": 12345678,
                  "updated_at": "2026-12-29T12:00:00Z"
                }
              ]
            }
        """.trimIndent()
        val parsed = com.example.io.AppUpdateChecker.parseLatestReleaseJson(
            jsonText = jsonWithBody,
            fallbackHtmlUrl = "https://github.com/Demlicc/WiiManager-mobile-/releases/latest"
        )
        assertEquals("v1.0.42", parsed.displayVersion)
        val parsedNotes = com.example.io.AppUpdateChecker.formatReleaseNotes(parsed.releaseNotes)
        assertEquals(1, parsedNotes.size)
        assertEquals("Schnellerer Start", parsedNotes.first().text)

        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(context.getString(R.string.update_dialog_whats_new_title, "v1.0.42").contains("v1.0.42"))
        assertTrue(context.getString(R.string.update_dialog_no_notes_hint).isNotBlank())
    }
}



