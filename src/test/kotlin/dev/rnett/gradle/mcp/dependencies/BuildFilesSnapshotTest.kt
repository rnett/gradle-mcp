package dev.rnett.gradle.mcp.dependencies

import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createParentDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class BuildFilesSnapshotTest {

    @TempDir
    lateinit var root: Path

    @TempDir
    lateinit var userHome: Path

    private fun write(path: Path, content: String) {
        path.createParentDirectories().writeText(content)
    }

    private fun snapshot() = BuildFilesSnapshot.take(root, userHome)

    private fun project() {
        write(root.resolve("settings.gradle.kts"), "include(\"app\")")
        write(root.resolve("build.gradle.kts"), "")
        write(root.resolve("app/build.gradle.kts"), "")
        write(root.resolve("app/src/main/kotlin/A.kt"), "class A")
        write(root.resolve("gradle/libs.versions.toml"), "")
        write(root.resolve("buildSrc/src/main/kotlin/conventions.gradle.kts"), "")
        write(root.resolve("nested/settings.gradle.kts"), "")
        write(root.resolve("nested/src/main/kotlin/B.kt"), "class B")
        write(userHome.resolve("init.d/a.init.gradle.kts"), "")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "build.gradle.kts", "app/build.gradle.kts", "app/gradle.properties", "app/gradle.lockfile", "gradle/libs.versions.toml",
            "gradle/wrapper/gradle-wrapper.properties", "buildSrc/src/main/kotlin/Helper.kt", "nested/src/main/kotlin/B.kt", "other/build.gradle"
        ]
    )
    fun `writing or adding a build file changes the snapshot`(file: String) {
        project()
        val before = snapshot()
        write(root.resolve(file), "changed content")
        assertNotEquals(before, snapshot())
    }

    @ParameterizedTest
    @ValueSource(strings = ["gradle.properties", "init.gradle.kts", "init.d/a.init.gradle.kts", "init.d/b.init.gradle"])
    fun `writing the Gradle user home's properties or init scripts changes the snapshot`(file: String) {
        project()
        val before = snapshot()
        write(userHome.resolve(file), "changed content")
        assertNotEquals(before, snapshot())
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "app/src/main/kotlin/A.kt", "app/notes.txt", "build/tmp/x.gradle.kts", "app/build/x.gradle.kts", ".gradle/x.gradle", "buildSrc/build/x.txt",
            "nested/.gradle/x.txt", "app/src/main/resources/x.gradle.kts", "userHome/caches/x.txt"
        ]
    )
    fun `sources, outputs and other files don't change the snapshot`(file: String) {
        project()
        val before = snapshot()
        write(if (file.startsWith("userHome/")) userHome.resolve(file.removePrefix("userHome/")) else root.resolve(file), "changed content")
        assertEquals(before, snapshot())
    }

    @Test
    fun `removing a build file changes the snapshot`() {
        project()
        val before = snapshot()
        root.resolve("app/build.gradle.kts").toFile().delete()
        assertNotEquals(before, snapshot())
    }

    @Test
    fun `an empty folder changes nothing`() {
        project()
        val before = snapshot()
        root.resolve("empty").createDirectories()
        assertEquals(before, snapshot())
    }
}
