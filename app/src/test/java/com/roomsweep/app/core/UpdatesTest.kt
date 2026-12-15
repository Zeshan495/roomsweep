package com.roomsweep.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    // Shape of GitHub's /releases/latest response (trimmed). Note the uploader's html_url inside
    // "assets" — it must not be mistaken for the release page.
    private fun release(tag: String, apk: Boolean = true, prerelease: Boolean = false) = """
        {
          "url": "https://api.github.com/repos/Zeshan495/roomsweep/releases/1",
          "html_url": "https://github.com/Zeshan495/roomsweep/releases/tag/$tag",
          "tag_name": "$tag",
          "name": "$tag",
          "draft": false,
          "prerelease": $prerelease,
          "assets": [
            {
              "name": "source.txt",
              "uploader": { "login": "github-actions[bot]", "html_url": "https://github.com/apps/github-actions" },
              "size": 12,
              "browser_download_url": "https://github.com/Zeshan495/roomsweep/releases/download/$tag/source.txt"
            }${if (apk) """,
            {
              "name": "RoomSweep-$tag.apk",
              "uploader": { "login": "github-actions[bot]", "html_url": "https://github.com/apps/github-actions" },
              "content_type": "application/vnd.android.package-archive",
              "size": 9123456,
              "browser_download_url": "https://github.com/Zeshan495/roomsweep/releases/download/$tag/RoomSweep-$tag.apk"
            }""" else ""}
          ],
          "body": "## What's Changed\n* Faster lens finder by @Zeshan495 in https://github.com/Zeshan495/roomsweep/pull/3\n* \"Find it\" mode\n\n**Full Changelog**: https://github.com/Zeshan495/roomsweep/compare/v1.3.0...$tag"
        }
    """.trimIndent()

    @Test fun newerReleaseWithApkIsAnUpdate() {
        val u = Updates.parse(release("v1.4.0"), "1.3.0")!!
        assertEquals("1.4.0", u.version)
        assertEquals("https://github.com/Zeshan495/roomsweep/releases/download/v1.4.0/RoomSweep-v1.4.0.apk", u.apkUrl)
        assertEquals("RoomSweep-v1.4.0.apk", u.apkName)
        assertEquals("https://github.com/Zeshan495/roomsweep/releases/tag/v1.4.0", u.pageUrl)
        assertEquals(9123456L, u.sizeBytes)
        assertTrue(u.notes.startsWith("What's Changed"))
        assertTrue(u.notes.contains("• \"Find it\" mode"))
        assertTrue(!u.notes.contains("Full Changelog"))
    }

    @Test fun sameOrOlderIsNotAnUpdate() {
        assertNull(Updates.parse(release("v1.3.0"), "1.3.0"))
        assertNull(Updates.parse(release("v1.2.9"), "1.3.0"))
    }

    @Test fun releaseWithoutApkYetIsIgnored() {
        // The release exists while the build is still uploading the APK.
        assertNull(Updates.parse(release("v1.4.0", apk = false), "1.3.0"))
    }

    @Test fun prereleaseIsIgnored() {
        assertNull(Updates.parse(release("v2.0.0", prerelease = true), "1.3.0"))
    }

    @Test fun versionComparisonIsNumeric() {
        assertTrue(Updates.compare("1.10.0", "1.9.9") > 0)
        assertTrue(Updates.compare("v2.0", "1.99.99") > 0)
        assertEquals(0, Updates.compare("1.3", "1.3.0"))
        assertTrue(Updates.compare("1.3.0-beta", "1.3.1") < 0)
    }

    @Test fun garbageIsSafe() {
        assertNull(Updates.parse("", "1.0.0"))
        assertNull(Updates.parse("{\"message\":\"API rate limit exceeded\"}", "1.0.0"))
        assertNull(Updates.parse("<html>", "1.0.0"))
    }
}

class UpdateStatusTest {
    private fun json(tag: String, apk: Boolean) = """{"html_url":"https://github.com/x/releases/tag/$tag","tag_name":"$tag","draft":false,"prerelease":false,
        "assets":[${if (apk) """{"name":"a.apk","size":10,"browser_download_url":"https://github.com/Zeshan495/roomsweep/releases/download/$tag/RoomSweep-$tag.apk"}""" else ""}],"body":"notes"}"""

    @Test fun statuses() {
        val avail = Updates.status(json("v1.6.0", true), "1.5.0")
        assertEquals(UpdateState.AVAILABLE, avail.state)
        assertEquals("1.6.0", avail.info?.version)
        assertEquals(UpdateState.UP_TO_DATE, Updates.status(json("v1.5.0", true), "1.5.0").state)
        assertEquals("1.5.0", Updates.status(json("v1.5.0", true), "1.5.0").latestVersion)
        assertEquals(UpdateState.UP_TO_DATE, Updates.status(json("v1.4.0", true), "1.5.0").state)
        val prep = Updates.status(json("v1.6.0", false), "1.5.0")
        assertEquals(UpdateState.PREPARING, prep.state)
        assertEquals("1.6.0", prep.latestVersion)
        assertEquals(UpdateState.UNKNOWN, Updates.status("{\"message\":\"Not Found\"}", "1.5.0").state)
    }
}
