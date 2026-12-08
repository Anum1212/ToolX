package com.toolx.app.tools.links

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * Expands share short links (vm.tiktok.com, maps.app.goo.gl, reddit /s/, t.co…) by
 * following their HTTP redirects, so [LinkCleaner] can strip the full address.
 *
 * Only the redirect headers are read, never a page. It stops as soon as the address is no
 * longer a short link, because full pages often redirect on to a login screen. No cookies
 * are sent, so the request isn't tied to any account.
 */
object ShortLinkExpander {

    private const val MAX_HOPS = 8
    private const val TIMEOUT_MS = 8_000

    // Some shorteners (t.co) answer unknown clients with an HTML page instead of a redirect.
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"

    /** The full address behind [shortUrl]. Blocking: call off the main thread. */
    @Throws(IOException::class)
    fun expand(shortUrl: String): String {
        var current = httpsOf(shortUrl)
        repeat(MAX_HOPS) {
            if (!LinkCleaner.isShortLink(current)) return current
            val next = redirectTarget(current) ?: return current
            current = httpsOf(next)
        }
        return current
    }

    private fun redirectTarget(url: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept", "text/html,*/*")
            val code = conn.responseCode
            if (code !in 300..399) {
                if (code >= 400) throw IOException("${hostOf(url)} answered $code")
                return null
            }
            val location = conn.getHeaderField("Location") ?: return null
            return resolve(url, location)
        } finally {
            conn.disconnect()
        }
    }

    /** A redirect's Location, which may be relative, resolved against the page that sent it. */
    internal fun resolve(base: String, location: String): String =
        try { URI(base).resolve(location.trim().replace(" ", "%20")).toString() } catch (_: Exception) { location.trim() }

    /** Adds https:// to bare www. links and upgrades http:// (Android blocks cleartext). */
    internal fun httpsOf(url: String): String {
        val u = url.trim()
        return when {
            u.startsWith("https://", ignoreCase = true) -> u
            u.startsWith("http://", ignoreCase = true) -> "https://" + u.substring(7)
            else -> "https://$u"
        }
    }

    internal fun hostOf(url: String): String = try { URI(url).host ?: url } catch (_: Exception) { url }
}
