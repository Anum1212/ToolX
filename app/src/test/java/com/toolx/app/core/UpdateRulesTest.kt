package com.toolx.app.core

import com.toolx.app.core.update.Release
import com.toolx.app.core.update.UpdateRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateRulesTest {

    @Test fun versionsCompareNumberByNumber() {
        assertTrue(UpdateRules.isNewer("1.10.0", "1.9.0"))
        assertTrue(UpdateRules.isNewer("v2.0", "1.9.9"))
        assertTrue(UpdateRules.isNewer("1.3.1", "1.3"))
        assertFalse(UpdateRules.isNewer("1.3.0", "1.3"))
        assertFalse(UpdateRules.isNewer("1.3.0", "1.3.0"))
        assertFalse(UpdateRules.isNewer("1.2.9", "1.3.0"))
        assertFalse(UpdateRules.isNewer("nightly", "1.3.0"))
    }

    private fun json(asset: String) = """{"tag_name":"v1.4.0","body":"## New\n\n- **Profit** tool\n\n**Full Changelog**: https://x","assets":[$asset]}"""
    private fun asset(name: String, url: String, state: String = "uploaded") =
        """{"name":"$name","state":"$state","size":115107391,"digest":"sha256:EFF7","browser_download_url":"$url"}"""
    private val good = "https://github.com/Anum1212/ToolX/releases/download/1.4.0/ToolX-1.4.0.apk"

    @Test fun readsTheRelease() {
        val r = UpdateRules.parse(json(asset("notes.txt", good) + "," + asset("ToolX-1.4.0.apk", good)))!!
        assertEquals("1.4.0", r.version)
        assertEquals(good, r.apkUrl)
        assertEquals(115107391L, r.apkSize)
        assertEquals("eff7", r.sha256)
        assertEquals("New\n\n• Profit tool", r.notes)
    }

    @Test fun ignoresMissingUnfinishedOrForeignApks() {
        assertNull(UpdateRules.parse(json(""))!!.apkUrl)
        assertNull(UpdateRules.parse(json(asset("a.apk", good, state = "starter")))!!.apkUrl)
        assertNull(UpdateRules.parse(json(asset("a.apk", "https://example.com/a.apk")))!!.apkUrl)
        assertNull(UpdateRules.parse("<html>"))
        assertNull(UpdateRules.parse("""{"message":"Not Found"}"""))
        assertEquals("", UpdateRules.parse("""{"tag_name":"1.0","body":null}""")!!.notes)
    }

    @Test fun checksEverySixHours() {
        val h = 3_600_000L
        assertFalse(UpdateRules.shouldCheck(now = 105 * h, lastCheck = 100 * h))
        assertTrue(UpdateRules.shouldCheck(now = 106 * h, lastCheck = 100 * h))
        assertTrue(UpdateRules.shouldCheck(now = 50 * h, lastCheck = 100 * h)) // clock moved back
    }

    @Test fun promptsUnlessSkippedOrSnoozed() {
        val h = 3_600_000L
        val r = Release("1.4.0", "", good, 1, null)
        fun prompt(r: Release, current: String = "1.3.0", skipped: String? = null, snoozedAt: Long = 0) =
            UpdateRules.shouldPrompt(r, current, skipped, snoozedAt, now = 100 * h)
        assertTrue(prompt(r))
        assertTrue(prompt(r, skipped = "1.3.5"))
        assertFalse(prompt(r, skipped = "1.4.0"))
        assertFalse(prompt(r, current = "1.4.0"))
        assertFalse(prompt(r, snoozedAt = 80 * h))
        assertTrue(prompt(r, snoozedAt = 76 * h))
        assertFalse(prompt(r.copy(apkUrl = null)))
    }
}
