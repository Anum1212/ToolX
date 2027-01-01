package com.toolx.app.core.update

import org.json.JSONException
import org.json.JSONObject

/** A published GitHub release. [apkUrl] is null while GitHub is still building the APK. */
data class Release(
    val version: String,
    val notes: String,
    val apkUrl: String?,
    val apkSize: Long,
    val sha256: String?,
)

/** The decisions behind the in-app updater (no Android UI or network, unit-tested). */
object UpdateRules {

    const val REPO = "Anum1212/ToolX"
    const val LATEST_URL = "https://api.github.com/repos/$REPO/releases/latest"
    private const val DOWNLOAD_PREFIX = "https://github.com/$REPO/releases/download/"

    const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L
    const val SNOOZE_MS = 24 * 60 * 60 * 1000L

    /** Reads GitHub's "latest release" answer; null if it isn't one. */
    fun parse(json: String): Release? = try {
        val o = JSONObject(json)
        val assets = o.optJSONArray("assets")
        val apk = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }.firstOrNull {
            it.optString("name").endsWith(".apk", ignoreCase = true) &&
                it.optString("state", "uploaded") == "uploaded" &&
                it.optString("browser_download_url").startsWith(DOWNLOAD_PREFIX)
        }
        Release(
            version = o.getString("tag_name").trim().removePrefix("v"),
            notes = if (o.isNull("body")) "" else plainNotes(o.optString("body")),
            apkUrl = apk?.getString("browser_download_url"),
            apkSize = apk?.optLong("size") ?: 0,
            sha256 = apk?.takeIf { !it.isNull("digest") }?.optString("digest")
                ?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase(),
        )
    } catch (_: JSONException) {
        null
    }

    private fun numbers(version: String): List<Int>? =
        version.trim().removePrefix("v").substringBefore('-').substringBefore('+').split('.')
            .map { it.toIntOrNull() ?: return null }

    /** Compares number by number, so 1.10.0 is newer than 1.9.0. Unreadable versions are never newer. */
    fun isNewer(candidate: String, current: String): Boolean {
        val a = numbers(candidate) ?: return false
        val b = numbers(current) ?: return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val d = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
            if (d != 0) return d > 0
        }
        return false
    }

    /** True when the last check is old enough, or lies in the future because the phone's clock changed. */
    fun shouldCheck(now: Long, lastCheck: Long): Boolean = now - lastCheck >= CHECK_EVERY_MS || lastCheck > now

    /** Whether to open the prompt unasked. */
    fun shouldPrompt(release: Release, current: String, skipped: String?, snoozedAt: Long, now: Long): Boolean =
        release.apkUrl != null && isNewer(release.version, current) && release.version != skipped &&
            (now - snoozedAt >= SNOOZE_MS || snoozedAt > now)

    /** Release notes without Markdown marks or the changelog link. */
    fun plainNotes(markdown: String): String = markdown.lines()
        .filterNot { it.contains("Full Changelog", ignoreCase = true) }
        .joinToString("\n") { line ->
            line.trimEnd()
                .replace(Regex("^#{1,6}\\s+"), "")
                .replace(Regex("^(\\s*)[-*]\\s+"), "$1• ")
                .replace("**", "").replace("`", "")
        }
        .replace(Regex("\n{3,}"), "\n\n").trim()
}
