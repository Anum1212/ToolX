package com.toolx.app.tools.links

import java.net.URLDecoder

/**
 * Removes tracking parameters from links, offline. Works on whole shared text
 * ("Look at this https://… "), so every link in it is cleaned and the words around
 * them are kept.
 *
 * Three things are done to each link:
 *  1. Redirect wrappers (google.com/url?q=, l.facebook.com/l.php?u=, …) are unwrapped
 *     to the real address.
 *  2. Query parameters that only exist to track (utm_*, fbclid, igsh, si, …) are removed:
 *     a global list, plus per-site lists for the apps that add their own share tokens.
 *  3. Short links (vm.tiktok.com, maps.app.goo.gl, …) are flagged: the code itself can
 *     identify the share, and ToolX has no network access to expand them.
 */
object LinkCleaner {

    data class Link(
        val original: String,
        val cleaned: String,
        /** Names of the parameters taken out (plus "ref" for Amazon's /ref= path segment). */
        val removed: List<String>,
        /** The wrapper host when the link was a redirect, e.g. "l.facebook.com". */
        val unwrappedFrom: String? = null,
        /** True for share short links that can't be expanded offline. */
        val shortLink: Boolean = false,
    ) {
        val changed: Boolean get() = cleaned != original
    }

    data class Result(val text: String, val links: List<Link>)

    /** Cleans every http(s) or www. link in [text]. [removeAll] drops every parameter. */
    fun cleanText(text: String, removeAll: Boolean = false): Result {
        val links = mutableListOf<Link>()
        val out = StringBuilder()
        var last = 0
        for (m in URL_IN_TEXT.findAll(text)) {
            val raw = trimTrailing(m.value)
            val start = m.range.first
            out.append(text, last, start)
            val link = clean(raw, removeAll)
            links += link
            out.append(link.cleaned)
            last = start + raw.length
        }
        out.append(text, last, text.length)
        return Result(out.toString(), links)
    }

    /** Cleans a single link. */
    fun clean(url: String, removeAll: Boolean = false): Link {
        val original = url.trim()
        val bareWww = !original.contains("://")
        var current = if (bareWww) "https://$original" else original
        var unwrappedFrom: String? = null

        // Redirect wrappers can be nested (a Google result pointing at a Facebook redirect).
        repeat(3) {
            val parts = Parts.of(current) ?: return@repeat
            val target = unwrap(parts) ?: return@repeat
            if (unwrappedFrom == null) unwrappedFrom = parts.host
            current = target
        }

        val parts = Parts.of(current)
            ?: return Link(original, original, emptyList())
        val rules = SITES.filter { it.matches(parts.host) }
        val removed = mutableListOf<String>()

        var path = parts.path
        if (AMAZON.matches(parts.host)) {
            // Amazon puts its referrer in the path: /dp/B0…/ref=sr_1_3
            val stripped = path.replace(Regex("/ref=[^/]*"), "")
            if (stripped != path) { removed += "ref"; path = stripped }
        }

        val kept = mutableListOf<String>()
        for (pair in parts.query?.split('&').orEmpty()) {
            if (pair.isEmpty()) continue
            val name = decode(pair.substringBefore('=')).lowercase()
            val drop = removeAll || isGlobalTracker(name) || rules.any { it.drops(name) }
            if (drop) removed += name else kept += pair
        }

        val cleaned = buildString {
            append(parts.base).append(path)
            if (kept.isNotEmpty()) append('?').append(kept.joinToString("&"))
            parts.fragment?.let { append('#').append(it) }
        }.let { if (bareWww && unwrappedFrom == null) it.removePrefix("https://") else it }

        return Link(
            original = original,
            cleaned = cleaned,
            removed = removed.distinct(),
            unwrappedFrom = unwrappedFrom,
            shortLink = isShortLink(parts),
        )
    }

    // ---------- URL pieces ----------

    /** scheme://authority + path + ?query + #fragment, kept as raw text so nothing is re-encoded. */
    private class Parts(val base: String, val host: String, val path: String, val query: String?, val fragment: String?) {
        companion object {
            fun of(url: String): Parts? {
                val schemeEnd = url.indexOf("://").takeIf { it > 0 } ?: return null
                val scheme = url.substring(0, schemeEnd).lowercase()
                if (scheme != "http" && scheme != "https") return null
                val authStart = schemeEnd + 3
                val authEnd = url.indexOfAny(charArrayOf('/', '?', '#'), authStart).let { if (it < 0) url.length else it }
                val authority = url.substring(authStart, authEnd)
                val host = authority.substringAfterLast('@').substringBefore(':').lowercase().trimEnd('.')
                if (host.isEmpty()) return null
                val hash = url.indexOf('#', authEnd)
                val beforeHash = if (hash < 0) url.substring(authEnd) else url.substring(authEnd, hash)
                val fragment = if (hash < 0) null else url.substring(hash + 1)
                val q = beforeHash.indexOf('?')
                val path = if (q < 0) beforeHash else beforeHash.substring(0, q)
                val query = if (q < 0) null else beforeHash.substring(q + 1)
                return Parts(url.substring(0, authEnd), host, path, query, fragment)
            }
        }

        fun param(name: String): String? = query?.split('&')
            ?.firstOrNull { decode(it.substringBefore('=')) == name }
            ?.substringAfter('=', "")
            ?.let(::decode)
    }

    private fun decode(s: String): String = try { URLDecoder.decode(s, "UTF-8") } catch (_: IllegalArgumentException) { s }

    private fun hostIs(host: String, domain: String) = host == domain || host.endsWith(".$domain")

    // ---------- Redirect wrappers ----------

    private fun unwrap(p: Parts): String? {
        val target = when {
            GOOGLE.matches(p.host) && p.path == "/url" -> p.param("q") ?: p.param("url")
            (hostIs(p.host, "l.facebook.com") || hostIs(p.host, "lm.facebook.com") || hostIs(p.host, "l.messenger.com")) &&
                p.path.startsWith("/l.php") -> p.param("u")
            hostIs(p.host, "l.instagram.com") || hostIs(p.host, "l.threads.net") || hostIs(p.host, "l.threads.com") -> p.param("u")
            hostIs(p.host, "youtube.com") && p.path == "/redirect" -> p.param("q")
            hostIs(p.host, "linkedin.com") && p.path.startsWith("/redir/") -> p.param("url")
            hostIs(p.host, "out.reddit.com") -> p.param("url")
            hostIs(p.host, "steamcommunity.com") && p.path.startsWith("/linkfilter") -> p.param("url") ?: p.param("u")
            else -> null
        } ?: return null
        val t = target.trim()
        return t.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
    }

    // ---------- Short links ----------

    private val SHORT_HOSTS = listOf(
        "vm.tiktok.com", "vt.tiktok.com", "maps.app.goo.gl", "goo.gl", "share.google", "spotify.link",
        "t.co", "bit.ly", "tinyurl.com", "on.soundcloud.com", "pin.it", "fb.me", "a.co", "amzn.to", "amzn.eu",
        "lnkd.in",
    )

    /** True for a share short link (vm.tiktok.com/…, maps.app.goo.gl/…). Accepts bare www. links too. */
    fun isShortLink(url: String): Boolean =
        Parts.of(if (url.contains("://")) url.trim() else "https://${url.trim()}")?.let(::isShortLink) == true

    private fun isShortLink(p: Parts): Boolean =
        SHORT_HOSTS.any { hostIs(p.host, it) } ||
            (hostIs(p.host, "tiktok.com") && p.path.startsWith("/t/")) ||
            (hostIs(p.host, "snapchat.com") && p.path.startsWith("/t/")) ||
            (hostIs(p.host, "reddit.com") && Regex("^/r/[^/]+/s/").containsMatchIn(p.path)) ||
            (hostIs(p.host, "facebook.com") && p.path.startsWith("/share/"))

    // ---------- Parameter lists ----------

    private val GLOBAL_PREFIXES = listOf("utm_", "mtm_", "pk_", "__hs", "_branch_", "\$")

    private val GLOBAL = setOf(
        // Ad click ids
        "fbclid", "gclid", "gclsrc", "dclid", "gbraid", "wbraid", "gad_source", "gad_campaignid",
        "msclkid", "yclid", "ysclid", "twclid", "ttclid", "li_fat_id", "epik", "srsltid", "rb_clickid",
        "wickedid", "irclickid", "sccid",
        // Social share tokens that turn up on many sites
        "igshid", "igsh", "fb_action_ids", "fb_action_types", "fb_ref", "fb_source", "ref_src", "ref_url",
        // E-mail and marketing tools
        "mc_cid", "mc_eid", "_hsenc", "_hsmi", "hsctatracking", "mkt_tok", "vero_id", "vero_conv",
        "oly_anon_id", "oly_enc_id", "s_cid", "_openstat", "_ga", "_gl", "guccounter", "guce_referrer",
        "guce_referrer_sig", "trk_contact", "trk_msg", "trk_module", "trk_sid",
    )

    private fun isGlobalTracker(name: String) = name in GLOBAL || GLOBAL_PREFIXES.any { name.startsWith(it) }

    /** A site's extra tracking parameters. [hosts] use [hostIs]; [pattern] matches any TLD. */
    private class Site(
        val hosts: List<String> = emptyList(),
        val pattern: Regex? = null,
        val params: Set<String> = emptySet(),
        val prefixes: List<String> = emptyList(),
        /** Drop every parameter except [keep] (for apps whose pages never need any). */
        val dropAll: Boolean = false,
        val keep: Set<String> = emptySet(),
    ) {
        fun matches(host: String) = hosts.any { hostIs(host, it) } || pattern?.containsMatchIn(host) == true
        fun drops(name: String) =
            if (dropAll) name !in keep else name in params || prefixes.any { name.startsWith(it) }
    }

    private fun anyTld(name: String) = Regex("(^|\\.)$name\\.[a-z.]+$")

    private val GOOGLE = Site(
        pattern = anyTld("google"),
        params = setOf(
            "g_ep", "g_st", "entry", "ved", "ei", "sa", "usg", "sxsrf", "uact", "oq", "gs_lp", "gs_lcrp",
            "gs_ssp", "sourceid", "sclient", "rlz", "aqs", "biw", "bih", "dpr", "iflsig", "client", "shorturl",
        ),
    )
    private val AMAZON = Site(
        pattern = anyTld("amazon"),
        params = setOf(
            "ref", "ref_", "content-id", "qid", "sr", "sprefix", "crid", "keywords", "dib", "dib_tag",
            "social_share", "starsleft", "linkcode", "linkid", "tag", "camp", "creative", "creativeasin",
            "ascsubtag", "_encoding", "ie", "skiptwisterog", "spia", "sp_csd", "sbo", "dchild",
        ),
        prefixes = listOf("pf_rd_", "pd_rd_"),
    )

    private val SITES = listOf(
        GOOGLE, AMAZON,
        Site(listOf("goo.gl"), params = setOf("g_st", "g_ep")),
        Site(listOf("youtube.com", "youtu.be", "youtube-nocookie.com"),
            params = setOf("si", "feature", "pp", "embeds_referring_euri", "embeds_referring_origin", "source_ve_path")),
        Site(listOf("spotify.com", "spotify.link"), dropAll = true),
        Site(listOf("instagram.com"), dropAll = true, keep = setOf("img_index")),
        Site(listOf("threads.net", "threads.com"), dropAll = true),
        Site(listOf("tiktok.com"), dropAll = true),
        Site(listOf("twitter.com", "x.com"), params = setOf("s", "t", "src", "cxt")),
        Site(listOf("facebook.com", "fb.watch", "fb.com"),
            params = setOf("mibextid", "rdid", "sfnsn", "extid", "ref", "share_url", "paipv", "eav", "comment_tracking",
                "notif_id", "notif_t", "hc_ref", "fref", "_rdc", "_rdr", "acontext", "aref"),
            prefixes = listOf("__cft__", "__tn__", "__xts__")),
        Site(listOf("linkedin.com"),
            params = setOf("trk", "trkinfo", "trackingid", "lipi", "refid", "midtoken", "midsig", "eid", "trkemail",
                "otptoken", "rcm", "originalsubdomain", "original_referer", "lici")),
        Site(listOf("reddit.com", "redd.it"),
            params = setOf("share_id", "rdt", "correlation_id", "ref", "ref_source", "ref_campaign", "post_fullname", "post_index", "sh")),
        Site(pattern = anyTld("pinterest"), params = setOf("invite_code", "sender", "sfo", "mweb_unauth_id")),
        Site(listOf("pin.it"), dropAll = true),
        Site(listOf("snapchat.com"), params = setOf("share_id", "sender_web_id", "sid")),
        Site(listOf("soundcloud.com"), params = setOf("si", "ref", "p", "c")),
        Site(listOf("apple.com"), params = setOf("uo", "ls", "at", "ct", "itscg", "itsct", "mttnagencyid", "mttncc", "mttnpid", "mttnsiteid")),
        Site(pattern = anyTld("ebay"),
            params = setOf("_trkparms", "_trksid", "hash", "amdata", "mkcid", "mkevt", "mkrid", "campid", "toolid", "customid", "_from", "siteid")),
        Site(pattern = anyTld("aliexpress"),
            params = setOf("spm", "scm", "pvid", "algo_pvid", "algo_exp_id", "aff_platform", "aff_trace_key", "aff_fcid",
                "aff_fsk", "sk", "terminal_id", "afsmartredirect", "gatewayadapt", "_randl_currency", "_randl_shipto", "pdp_npi", "pdp_ext_f")),
        Site(listOf("medium.com"), params = setOf("source")),
        Site(listOf("bing.com"), params = setOf("form", "sp", "ghc", "lq", "qs", "pq", "sc", "cvid", "ghsh", "ghacc", "ghpl", "sk")),
        Site(listOf("netflix.com"), params = setOf("trackid", "tctx")),
        Site(listOf("twitch.tv"), params = setOf("tt_content", "tt_medium")),
        Site(listOf("imdb.com"), params = setOf("ref_"), prefixes = listOf("pf_rd_")),
        Site(listOf("nytimes.com"), params = setOf("smid", "smtyp")),
    )

    // ---------- Finding links in text ----------

    private val URL_IN_TEXT = Regex("""(?i)\b(?:https?://|www\.)[^\s<>"'`]+""")

    /** Drops sentence punctuation after a link, and a closing bracket the link didn't open. */
    private fun trimTrailing(s: String): String {
        var end = s.length
        while (end > 0) {
            val c = s[end - 1]
            val open = when (c) { ')' -> '('; ']' -> '['; '}' -> '{'; else -> null }
            end = when {
                c in ".,;:!?…" -> end - 1
                open != null && s.substring(0, end).count { it == c } > s.substring(0, end).count { it == open } -> end - 1
                else -> break
            }
        }
        return s.substring(0, end)
    }
}
