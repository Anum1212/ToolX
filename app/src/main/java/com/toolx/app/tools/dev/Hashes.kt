package com.toolx.app.tools.dev

import java.io.InputStream
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** SHA hashes and HMACs. Pure Java, so it's unit-tested against the published test values. */
internal object Hashes {

    enum class Algorithm(val label: String, val digest: String, val hmac: String) {
        SHA1("SHA-1", "SHA-1", "HmacSHA1"),
        SHA256("SHA-256", "SHA-256", "HmacSHA256"),
        SHA384("SHA-384", "SHA-384", "HmacSHA384"),
        SHA512("SHA-512", "SHA-512", "HmacSHA512"),
    }

    /**
     * Every hash of [input] in one read, as lowercase hex. With a [key] they're HMACs.
     * [onRead] gets the bytes read so far and may throw to stop.
     */
    fun all(input: InputStream, key: ByteArray? = null, onRead: (Long) -> Unit = {}): Map<Algorithm, String> {
        require(key == null || key.isNotEmpty()) { "Enter a key" }
        val digests = if (key == null) Algorithm.entries.map { MessageDigest.getInstance(it.digest) } else emptyList()
        val macs = if (key != null) Algorithm.entries.map { Mac.getInstance(it.hmac).apply { init(SecretKeySpec(key, it.hmac)) } } else emptyList()
        val buf = ByteArray(1 shl 16)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            digests.forEach { it.update(buf, 0, n) }
            macs.forEach { it.update(buf, 0, n) }
            total += n
            onRead(total)
        }
        val results = if (key == null) digests.map { it.digest() } else macs.map { it.doFinal() }
        return Algorithm.entries.zip(results.map(::hex)).toMap()
    }

    fun ofText(text: String, key: String?): Map<Algorithm, String> = all(text.toByteArray().inputStream(), key?.toByteArray())

    fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

    /** Which hash [expected] equals, ignoring case, spaces and colons; null if none. */
    fun match(expected: String, hashes: Map<Algorithm, String>): Algorithm? {
        val want = expected.lowercase().filter { !it.isWhitespace() && it != ':' }
        return hashes.entries.firstOrNull { it.value == want }?.key
    }
}
