package dev.rnett.gradle.mcp.repl.api

import java.io.File
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertTrue

class ApiMetadataVersionTest {

    /** The newest Kotlin metadata the REPL's oldest supported compiler, 2.2, can read. */
    private val newestReadable = listOf(2, 3, 0)

    private fun apiClassNames(): List<String> {
        val location = File(Responder::class.java.protectionDomain.codeSource.location.toURI())
        val classFiles = if (location.isDirectory) {
            location.walk().filter { it.extension == "class" }.map { it.relativeTo(location).invariantSeparatorsPath }.toList()
        } else {
            ZipFile(location).use { zip -> zip.entries().asSequence().map { it.name }.filter { it.endsWith(".class") }.toList() }
        }
        return classFiles.map { it.removeSuffix(".class").replace('/', '.') }
    }

    @Test
    fun `the API's classes carry metadata the oldest supported compiler reads`() {
        val classNames = apiClassNames()
        assertTrue(Responder::class.java.name in classNames && GlobalResponder::class.java.name in classNames, "API classes found: $classNames")

        for (name in classNames) {
            val metadata = Class.forName(name).getAnnotation(Metadata::class.java) ?: continue
            val version = metadata.metadataVersion.toList()
            val readable = version.zip(newestReadable).firstOrNull { (a, b) -> a != b }?.let { (a, b) -> a < b } ?: true
            assertTrue(readable, "$name carries metadata version ${version.joinToString(".")}, newer than ${newestReadable.joinToString(".")}")
        }
    }
}
