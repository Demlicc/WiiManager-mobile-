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
}
