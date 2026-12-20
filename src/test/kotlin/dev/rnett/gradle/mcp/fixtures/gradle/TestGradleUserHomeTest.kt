package dev.rnett.gradle.mcp.fixtures.gradle

import dev.rnett.gradle.mcp.fixtures.SharedTestInfrastructure
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TestGradleUserHomeTest {

    @Test
    @Tag("os")
    fun `closing a home removes it and leaves the shared distributions its dists link points to`() {
        val marker = SharedTestInfrastructure.sharedDistsDir.resolve("close-test-marker-${System.nanoTime()}")
        marker.writeText("shared")
        try {
            val home = TestGradleUserHome.create()
            val link = home.path.resolve("wrapper/dists")
            val attributes = Files.readAttributes(link, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            // A plain-directory fallback has nothing to follow, so the test would pass against any delete.
            assertTrue(attributes.isSymbolicLink || attributes.isOther, "Expected $link to be a junction or symbolic link")

            home.close()

            assertFalse(home.path.exists(), "The home must be deleted")
            assertEquals("shared", marker.readText())
        } finally {
            marker.deleteIfExists()
        }
    }
}
