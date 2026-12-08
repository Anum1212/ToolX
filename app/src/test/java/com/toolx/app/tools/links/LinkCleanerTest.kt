package com.toolx.app.tools.links

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkCleanerTest {

    private fun cleaned(url: String, removeAll: Boolean = false) = LinkCleaner.clean(url, removeAll).cleaned

    // ---------- Share tokens from the apps in the screenshot ----------

    @Test fun instagramShareTokenGoes() {
        assertEquals("https://www.instagram.com/reel/C8abcDEF123/", cleaned("https://www.instagram.com/reel/C8abcDEF123/?igsh=MWQ1ZGUxMzBkMA=="))
        // The carousel position is content, not tracking.
        assertEquals("https://www.instagram.com/p/ABC/?img_index=3", cleaned("https://www.instagram.com/p/ABC/?img_index=3&igsh=xyz"))
    }

    @Test fun youtubeKeepsVideoAndTimeButDropsSi() {
        assertEquals("https://youtu.be/dQw4w9WgXcQ?t=42", cleaned("https://youtu.be/dQw4w9WgXcQ?si=Ab12Cd34Ef56Gh78&t=42"))
        assertEquals(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL123",
            cleaned("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL123&pp=ygUFaGVsbG8%3D&feature=shared"),
        )
    }

    @Test fun spotifyDropsEverythingAfterTheId() {
        assertEquals("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC", cleaned("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC?si=9f1c2b3a4d5e6f70&nd=1"))
    }

    @Test fun tiktokDropsAllShareParameters() {
        val r = LinkCleaner.clean("https://www.tiktok.com/@someone/video/7312345678901234567?_r=1&_t=8kAbCdEf&is_from_webapp=1&sender_device=pc&user_id=123")
        assertEquals("https://www.tiktok.com/@someone/video/7312345678901234567", r.cleaned)
        assertEquals(listOf("_r", "_t", "is_from_webapp", "sender_device", "user_id"), r.removed)
    }

    @Test fun googleMapsDropsShareParameters() {
        assertEquals(
            "https://www.google.com/maps/place/Big+Ben/@51.5007,-0.1246,17z",
            cleaned("https://www.google.com/maps/place/Big+Ben/@51.5007,-0.1246,17z?entry=ttu&g_ep=EgoyMDI0MTAxNi4wIKXMDSoASAFQAw%3D%3D"),
        )
    }

    // ---------- General rules ----------

    @Test fun utmAndClickIdsGoEverywhere() {
        assertEquals(
            "https://example.com/article?id=7#comments",
            cleaned("https://example.com/article?utm_source=newsletter&id=7&utm_medium=email&fbclid=IwAR0abc&gclid=Cj0K#comments"),
        )
    }

    @Test fun unknownParametersStayUnlessRemoveAll() {
        assertEquals("https://shop.example/item?colour=red", cleaned("https://shop.example/item?colour=red"))
        assertEquals("https://shop.example/item", cleaned("https://shop.example/item?colour=red", removeAll = true))
    }

    @Test fun keptParametersAreNotReEncoded() {
        assertEquals("https://www.google.com/search?q=caf%C3%A9+au+lait", cleaned("https://www.google.com/search?q=caf%C3%A9+au+lait&sxsrf=AB5&ved=0ah&ei=xyz"))
    }

    @Test fun amazonRefPathAndParametersGo() {
        val r = LinkCleaner.clean("https://www.amazon.co.uk/Some-Product/dp/B0ABCDEF12/ref=sr_1_3?crid=2X&keywords=kettle&qid=1700000000&th=1")
        assertEquals("https://www.amazon.co.uk/Some-Product/dp/B0ABCDEF12?th=1", r.cleaned)
        assertTrue("ref" in r.removed)
    }

    @Test fun xDropsShareCounters() {
        assertEquals("https://x.com/user/status/1790000000000000000", cleaned("https://x.com/user/status/1790000000000000000?s=46&t=AbCdEfGh"))
    }

    @Test fun cleanLinkIsUnchanged() {
        val r = LinkCleaner.clean("https://en.wikipedia.org/wiki/Morse_code")
        assertFalse(r.changed)
        assertTrue(r.removed.isEmpty())
    }

    @Test fun hostMatchingNeedsADotBoundary() {
        // "notyoutube.com" must not get YouTube's rules.
        assertEquals("https://notyoutube.com/a?si=1", cleaned("https://notyoutube.com/a?si=1"))
    }

    // ---------- Redirects and short links ----------

    @Test fun redirectWrappersAreUnwrapped() {
        val g = LinkCleaner.clean("https://www.google.com/url?sa=t&url=https%3A%2F%2Fexample.com%2Fpage%3Futm_source%3Dx%26a%3D1&usg=AOv")
        assertEquals("https://example.com/page?a=1", g.cleaned)
        assertEquals("www.google.com", g.unwrappedFrom)
        assertEquals("https://example.com/x", cleaned("https://l.facebook.com/l.php?u=https%3A%2F%2Fexample.com%2Fx%3Ffbclid%3Dabc&h=AT0"))
    }

    @Test fun shortLinksAreFlagged() {
        assertTrue(LinkCleaner.clean("https://vm.tiktok.com/ZMabc123/").shortLink)
        assertTrue(LinkCleaner.clean("https://maps.app.goo.gl/AbCdEf?g_st=ic").shortLink)
        assertEquals("https://maps.app.goo.gl/AbCdEf", cleaned("https://maps.app.goo.gl/AbCdEf?g_st=ic"))
        assertTrue(LinkCleaner.clean("https://www.reddit.com/r/android/s/AbC123").shortLink)
        assertFalse(LinkCleaner.clean("https://youtu.be/dQw4w9WgXcQ").shortLink)
    }

    @Test fun shortLinkCheckTakesPlainStrings() {
        assertTrue(LinkCleaner.isShortLink("https://vm.tiktok.com/ZMabc123/"))
        assertTrue(LinkCleaner.isShortLink("www.tiktok.com/t/ZTabc/"))
        assertFalse(LinkCleaner.isShortLink("https://www.tiktok.com/@a/video/1"))
    }

    // ---------- Expanding (the network part is checked on the emulator) ----------

    @Test fun redirectLocationsResolve() {
        assertEquals("https://www.tiktok.com/@a/video/1?_r=1", ShortLinkExpander.resolve("https://vm.tiktok.com/ZM1/", "https://www.tiktok.com/@a/video/1?_r=1"))
        assertEquals("https://vm.tiktok.com/v/2.html", ShortLinkExpander.resolve("https://vm.tiktok.com/ZM1/", "/v/2.html"))
        assertEquals("https://t.co/next", ShortLinkExpander.resolve("https://t.co/abc", "next"))
    }

    @Test fun requestsAlwaysUseHttps() {
        assertEquals("https://bit.ly/x", ShortLinkExpander.httpsOf("http://bit.ly/x"))
        assertEquals("https://www.reddit.com/r/a/s/b", ShortLinkExpander.httpsOf("www.reddit.com/r/a/s/b"))
        assertEquals("https://t.co/x", ShortLinkExpander.httpsOf("https://t.co/x"))
    }

    // ---------- Text around links ----------

    @Test fun cleansEveryLinkInSharedText() {
        val r = LinkCleaner.cleanText("Watch this https://youtu.be/abc?si=XYZ, and this (https://example.com/p?utm_campaign=q). www.instagram.com/p/A/?igsh=1!")
        assertEquals("Watch this https://youtu.be/abc, and this (https://example.com/p). www.instagram.com/p/A/!", r.text)
        assertEquals(3, r.links.size)
    }

    @Test fun bracketsInsideALinkAreKept() {
        val r = LinkCleaner.cleanText("See https://en.wikipedia.org/wiki/Mercury_(planet).")
        assertEquals("https://en.wikipedia.org/wiki/Mercury_(planet)", r.links.single().original)
    }
}
