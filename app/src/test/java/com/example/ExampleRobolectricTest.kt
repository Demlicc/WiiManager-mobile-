package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.io.HomebrewClient
import com.example.model.HomebrewCategory
import org.junit.Assert.assertEquals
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
        assertEquals("TinyWii Manager", appName)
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
                  "archive": { "url": "https://hbb1.oscwii.org/api/contents/usbloader_gx/usbloader_gx.zip", "hash": "abcdef", "size": 2500000 }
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
    }
}
