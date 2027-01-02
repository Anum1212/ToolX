package com.toolx.app.tools.dev

import com.toolx.app.tools.dev.Hashes.Algorithm.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HashesTest {
    /** "abc" from NIST's published examples (FIPS 180). */
    @Test fun nistExamples() {
        val h = Hashes.ofText("abc", null)
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", h[SHA1])
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", h[SHA256])
        assertEquals("cb00753f45a35e8bb5a03d699ac65007272c32ab0eded1631a8b605a43ff5bed8086072ba1e7cc2358baeca134c825a7", h[SHA384])
        assertEquals("ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f", h[SHA512])
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Hashes.ofText("", null)[SHA256])
    }

    /** Test case 2 of RFC 2202 (SHA-1) and RFC 4231 (SHA-2). */
    @Test fun hmacExamples() {
        val h = Hashes.ofText("what do ya want for nothing?", "Jefe")
        assertEquals("effcdf6ae5eb2fa2d27416d5f184df9c259a7c79", h[SHA1])
        assertEquals("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843", h[SHA256])
        assertEquals("af45d2e376484031617f78d2b58a6b1b9c7ef464f5a01b47e42ec3736322445e8e2240ca5e69e2c78b3239ecfab21649", h[SHA384])
    }

    @Test fun comparingIgnoresCaseAndSpacing() {
        val h = Hashes.ofText("abc", null)
        assertEquals(SHA1, Hashes.match(" A9993E36 4706816A BA3E2571 7850C26C 9CD0D89D\n", h))
        assertNull(Hashes.match("a9993e", h))
    }
}
