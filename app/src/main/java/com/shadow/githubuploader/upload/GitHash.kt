package com.shadow.githubuploader.upload

import com.shadow.githubuploader.github.NonRetryableIOException
import java.io.InputStream
import java.security.MessageDigest

/** Git blob object id: SHA-1 of "blob <size>\u0000" + content, computed with bounded memory. */
object GitHash {
    const val EMPTY_BLOB = "e69de29bb2d1d6434b8b29ae775ad8c2e48c5391"

    fun blobSha(input: InputStream, size: Long): String {
        val md = MessageDigest.getInstance("SHA-1")
        md.update("blob $size\u0000".toByteArray(Charsets.US_ASCII))
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
            total += n
        }
        if (total != size) throw NonRetryableIOException("File changed while reading (expected $size bytes, read $total)")
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
