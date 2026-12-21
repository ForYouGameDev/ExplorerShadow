package com.shadow.githubuploader

import com.shadow.githubuploader.upload.BlobRequestBody
import com.shadow.githubuploader.upload.GitHash
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.Base64

class GitHashTest {
    @Test fun emptyBlob() = assertEquals(GitHash.EMPTY_BLOB, GitHash.blobSha(ByteArrayInputStream(ByteArray(0)), 0))

    // `printf 'hello\n' | git hash-object --stdin`
    @Test fun helloBlob() =
        assertEquals("ce013625030ba8dba906f756967f9e9ca394464a", GitHash.blobSha(ByteArrayInputStream("hello\n".toByteArray()), 6))

    @Test fun blobBodyIsExactBase64Json() {
        for (n in listOf(0, 1, 2, 3, 100, 48 * 1024, 48 * 1024 + 1, 200_000)) {
            val data = ByteArray(n) { (it * 31).toByte() }
            val body = BlobRequestBody({ ByteArrayInputStream(data) }, n.toLong()) {}
            val buf = Buffer(); body.writeTo(buf)
            assertEquals(body.contentLength(), buf.size)
            val expected = "{\"encoding\":\"base64\",\"content\":\"" + Base64.getEncoder().encodeToString(data) + "\"}"
            assertEquals(expected, buf.readUtf8())
        }
    }
}
