package com.shadow.githubuploader.upload

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.FilterOutputStream
import com.shadow.githubuploader.github.NonRetryableIOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64

/**
 * Streams `{"encoding":"base64","content":"<base64 of file>"}` straight from the file to the socket.
 * Memory use is a fixed 48 KiB buffer regardless of file size, and Content-Length is exact so the
 * request is not chunked.
 */
class BlobRequestBody(
    private val open: () -> InputStream,
    private val size: Long,
    private val onProgress: (Long) -> Unit,
) : RequestBody() {

    override fun contentType() = "application/json; charset=utf-8".toMediaType()

    override fun contentLength(): Long = PREFIX.size + base64Length(size) + SUFFIX.size

    override fun writeTo(sink: BufferedSink) {
        sink.write(PREFIX)
        val raw: OutputStream = sink.outputStream()
        // Closing the Base64 stream must flush the padding but NOT close the socket sink.
        val nonClosing = object : FilterOutputStream(raw) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() = flush()
        }
        val b64 = Base64.getEncoder().wrap(nonClosing)
        var total = 0L
        var reported = 0L
        open().use { input ->
            val buf = ByteArray(CHUNK)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                b64.write(buf, 0, n)
                total += n
                if (total - reported >= REPORT_STEP) {
                    reported = total
                    onProgress(total)
                }
            }
        }
        b64.close()
        if (total != size) throw NonRetryableIOException("File changed while uploading (expected $size bytes, read $total)")
        onProgress(total)
        sink.write(SUFFIX)
    }

    companion object {
        private val PREFIX = "{\"encoding\":\"base64\",\"content\":\"".toByteArray(Charsets.US_ASCII)
        private val SUFFIX = "\"}".toByteArray(Charsets.US_ASCII)
        private const val CHUNK = 48 * 1024 // multiple of 3 => no mid-stream padding
        private const val REPORT_STEP = 256 * 1024L

        fun base64Length(n: Long): Long = 4 * ((n + 2) / 3)
    }
}
