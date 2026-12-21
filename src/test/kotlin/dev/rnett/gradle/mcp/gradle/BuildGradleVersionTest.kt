package dev.rnett.gradle.mcp.gradle

import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BuildGradleVersionTest {

    private fun gradleVersionOfBuildIn(projectRoot: Path): String? {
        projectRoot.resolve("gradlew").writeText("")
        val provider = DefaultGradleProvider(
            connectionService = mockk(relaxUnitFun = true),
            executionService = mockk(),
            buildManager = BuildManager()
        )
        try {
            return provider.runBuild(GradleProjectRoot(projectRoot.toString()), GradleInvocationArguments.DEFAULT).gradleVersion
        } finally {
            provider.close()
        }
    }

    @Test
    fun `a build records the Gradle version its project's wrapper names`(@TempDir projectRoot: Path) {
        projectRoot.resolve("gradle/wrapper").createDirectories().resolve("gradle-wrapper.properties")
            .writeText("distributionUrl=https\\://services.gradle.org/distributions/gradle-8.3-bin.zip\n")

        assertEquals("8.3", gradleVersionOfBuildIn(projectRoot))
    }

    @Test
    fun `a build without a wrapper records no Gradle version`(@TempDir projectRoot: Path) {
        assertNull(gradleVersionOfBuildIn(projectRoot))
    }
}
