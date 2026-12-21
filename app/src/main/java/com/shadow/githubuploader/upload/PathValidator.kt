package com.shadow.githubuploader.upload

class InvalidPathException(message: String) : Exception(message)

/** Validates repository paths so a crafted file name can never escape the destination or touch .git. */
object PathValidator {
    private const val MAX_SEGMENT_BYTES = 255
    private const val MAX_PATH_CHARS = 1024

    /** Validates a path that is relative to the repository root and returns its normalised form. */
    fun validateRepoPath(path: String): String {
        if (path.isEmpty()) throw InvalidPathException("Empty path")
        if (path.length > MAX_PATH_CHARS) throw InvalidPathException("Path is longer than $MAX_PATH_CHARS characters")
        if (path.startsWith("/")) throw InvalidPathException("Path must be relative: $path")
        if (path.endsWith("/")) throw InvalidPathException("Path must not end with '/': $path")
        val segments = path.split('/')
        segments.forEach { checkSegment(it, path) }
        return segments.joinToString("/")
    }

    /** Destination folder typed or picked by the user. Blank means repository root. */
    fun normalizeDestination(dir: String): String {
        val trimmed = dir.trim().trim('/')
        if (trimmed.isEmpty()) return ""
        return validateRepoPath(trimmed)
    }

    fun join(dir: String, relative: String): String =
        validateRepoPath(if (dir.isEmpty()) relative else "$dir/$relative")

    fun isSafeName(name: String): Boolean = try {
        checkSegment(name, name); true
    } catch (_: InvalidPathException) {
        false
    }

    private fun checkSegment(seg: String, full: String) {
        if (seg.isEmpty()) throw InvalidPathException("Empty path segment in: $full")
        if (seg == "." || seg == "..") throw InvalidPathException("'.' and '..' are not allowed: $full")
        if (seg.equals(".git", ignoreCase = true)) throw InvalidPathException("'.git' is reserved: $full")
        if (seg.any { it == '\\' || it.code < 0x20 || it.code == 0x7f }) {
            throw InvalidPathException("Illegal character in: $full")
        }
        if (seg.toByteArray(Charsets.UTF_8).size > MAX_SEGMENT_BYTES) {
            throw InvalidPathException("File name too long: ${seg.take(40)}…")
        }
    }
}
