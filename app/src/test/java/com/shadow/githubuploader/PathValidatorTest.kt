package com.shadow.githubuploader

import com.shadow.githubuploader.upload.InvalidPathException
import com.shadow.githubuploader.upload.PathValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PathValidatorTest {
    private fun rejects(p: String) {
        try { PathValidator.validateRepoPath(p); fail("should reject $p") } catch (_: InvalidPathException) {}
    }

    @Test fun acceptsNormalPaths() = assertEquals("a/b/c.txt", PathValidator.validateRepoPath("a/b/c.txt"))

    @Test fun rejectsTraversalAndReserved() {
        rejects("../x"); rejects("a/../x"); rejects("/abs"); rejects("a//b"); rejects("a/.git/config")
        rejects("a\\b"); rejects("a/"); rejects("")
    }

    @Test fun destinationNormalisation() {
        assertEquals("", PathValidator.normalizeDestination("  / "))
        assertEquals("docs/api", PathValidator.normalizeDestination("/docs/api/"))
    }

    @Test fun safeName() {
        assertTrue(PathValidator.isSafeName("photo 1.jpg")); assertFalse(PathValidator.isSafeName(".."))
    }
}
