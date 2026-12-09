package dev.rnett.gradle.mcp.dependencies.search

import dev.rnett.gradle.mcp.GradleMcpEnvironment
import dev.rnett.gradle.mcp.PRINTLN
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.TestFixturesBuildConfig
import dev.rnett.gradle.mcp.dependencies.DefaultGradleDependencyService
import dev.rnett.gradle.mcp.dependencies.DefaultSourceIndexService
import dev.rnett.gradle.mcp.dependencies.DefaultSourceStorageService
import dev.rnett.gradle.mcp.dependencies.DefaultSourcesService
import dev.rnett.gradle.mcp.dependencies.DependencyRequestOptions
import dev.rnett.gradle.mcp.dependencies.GradleDependencyService
import dev.rnett.gradle.mcp.dependencies.model.GradleDependency
import dev.rnett.gradle.mcp.fixtures.dependencies.createTestSourcesService
import dev.rnett.gradle.mcp.fixtures.gradle.GradleProjectFixture
import dev.rnett.gradle.mcp.fixtures.gradle.testGradleProject
import dev.rnett.gradle.mcp.fixtures.gradle.withTestGradleDefaults
import dev.rnett.gradle.mcp.gradle.BuildManager
import dev.rnett.gradle.mcp.gradle.DefaultGradleProvider
import dev.rnett.gradle.mcp.gradle.GradleProjectRoot
import dev.rnett.gradle.mcp.gradle.GradleProvider
import io.ktor.client.HttpClient
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.assertThrows
import org.koin.core.Koin
import org.koin.core.KoinApplication
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.test.KoinTest
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GradleDependencyIntegrationTest : KoinTest {

    private lateinit var koinApp: KoinApplication
    override fun getKoin(): Koin = koinApp.koin

    private lateinit var provider: GradleProvider
    private lateinit var service: GradleDependencyService
    private lateinit var indexService: DefaultIndexService
    private lateinit var sourceIndexService: dev.rnett.gradle.mcp.dependencies.SourceIndexService
    private lateinit var sourcesService: DefaultSourcesService
    private lateinit var environment: GradleMcpEnvironment
    private lateinit var tempDir: Path
    private lateinit var complexProject: GradleProjectFixture

    @BeforeAll
    fun setupAll() {
        tempDir = createTempDirectory("gradle-dep-integration")
        environment = GradleMcpEnvironment(tempDir.resolve("mcp"))

        koinApp = koinApplication {
            modules(module {
                single { environment }
                single { io.ktor.client.HttpClient(io.ktor.client.engine.cio.CIO) }
                single { ParserDownloader(get()) }
                single { TreeSitterLanguageProvider(get()) }
                single { TreeSitterDeclarationExtractor(get()) }
                single { DeclarationSearch(get()) }
                single { FullTextSearch() }
                single { GlobSearch() }
                single<IndexService> { DefaultIndexService(get(), listOf(get<DeclarationSearch>(), get<FullTextSearch>(), get<GlobSearch>())) }
            })
        }

        provider = DefaultGradleProvider(
            buildManager = BuildManager()
        ).withTestGradleDefaults()
        service = DefaultGradleDependencyService(provider)
        indexService = getKoin().get<IndexService>() as DefaultIndexService
        val storageService = DefaultSourceStorageService(environment)
        sourceIndexService = DefaultSourceIndexService(indexService)
        sourcesService = createTestSourcesService(service, storageService, indexService)

        // A single complex project to cover all test cases
        complexProject = testGradleProject {
            useKotlinDsl(true)
            settings(
                """
                rootProject.name = "root"
                include("sub-a", "sub-b", "sub-lib", "sub-kmp")
            """.trimIndent()
            )

            subproject(
                "sub-a", buildScript = """
                plugins { id("java") }
                repositories { mavenCentral() }
                dependencies {
                    implementation("org.slf4j:slf4j-api:${TestFixturesBuildConfig.SLF4J_VERSION}")
                    testImplementation("org.junit.jupiter:junit-jupiter:${TestFixturesBuildConfig.JUNIT_JUPITER_VERSION}")
                }
            """.trimIndent()
            )

            subproject(
                "sub-b", buildScript = """
                plugins { id("org.jetbrains.kotlin.jvm") version "${TestFixturesBuildConfig.KOTLIN_VERSION}" }
                repositories { mavenCentral() }
            """.trimIndent()
            )

            subproject(
                "sub-lib", buildScript = """
                plugins { id("java-library") }
                group = "com.example"
                version = "1.0"
                java {
                    registerFeature("feature1") { usingSourceSet(sourceSets.main.get()) }
                    registerFeature("feature2") { usingSourceSet(sourceSets.main.get()) }
                }
                configurations {
                    create("config1")
                    create("config2")
                }
                repositories { mavenCentral() }
                dependencies {
                    "feature1Api"("org.slf4j:slf4j-api:${TestFixturesBuildConfig.SLF4J_VERSION}")
                    "feature2Api"("com.google.guava:guava:${TestFixturesBuildConfig.GUAVA_VERSION}")
                    "config1"("org.slf4j:slf4j-api:${TestFixturesBuildConfig.SLF4J_VERSION}")
                    "config2"("com.google.guava:guava:${TestFixturesBuildConfig.GUAVA_VERSION}")
                }
            """.trimIndent()
            )

            subproject(
                "sub-kmp", buildScript = """
                plugins { id("org.jetbrains.kotlin.multiplatform") version "${TestFixturesBuildConfig.KOTLIN_VERSION}" }
                repositories { mavenCentral() }
                kotlin {
                    jvm()
                    linuxX64()
                    sourceSets {
                        commonMain {
                            dependencies {
                                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:${TestFixturesBuildConfig.KOTLINX_SERIALIZATION_VERSION}")
                            }
                        }
                    }
                }
            """.trimIndent()
            )

            buildScript(
                """
                buildscript {
                    repositories { mavenCentral() }
                    dependencies {
                        classpath("org.slf4j:slf4j-api:${TestFixturesBuildConfig.SLF4J_VERSION}")
                    }
                }
                plugins { id("java") }
                repositories { mavenCentral() }
                configurations {
                    val parentConf by creating
                    val childConf by creating { extendsFrom(parentConf) }
                }
                dependencies {
                    implementation(project(":sub-a"))
                    implementation(project(":sub-b"))
                    implementation(project(":sub-lib")) {
                        capabilities { requireCapability("com.example:sub-lib-feature1") }
                    }
                    implementation(project(":sub-lib")) {
                        capabilities { requireCapability("com.example:sub-lib-feature2") }
                    }
                    runtimeOnly(project(path = ":sub-lib", configuration = "config2"))
                    
                    "parentConf"("org.slf4j:slf4j-api:${TestFixturesBuildConfig.SLF4J_VERSION}")
                    "childConf"("com.google.guava:guava:${TestFixturesBuildConfig.GUAVA_VERSION}")
                }
            """.trimIndent()
            )
        }
    }

    @AfterAll
    fun cleanupAll() {
        getKoin().getOrNull<HttpClient>()?.close()
        koinApp.close()
        provider.close()
        complexProject.close()
        tempDir.toFile().deleteRecursively()
    }

    @Test
    fun `can get dependencies for java project`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val report = with(ProgressReporter.PRINTLN) { service.getDependencies(projectRoot, projectPath = ":sub-a") }

        assertNotNull(report)
        val subA = report.projects.find { it.path == ":sub-a" }
        assertNotNull(subA)

        // Check repositories
        assertTrue(subA.repositories.any { it.url?.contains("repo.maven.apache.org") == true }, "Should have Maven Central")

        // Check source sets
        val mainSourceSet = subA.sourceSets.find { it.name == "main" }
        assertNotNull(mainSourceSet)
        assertTrue(mainSourceSet.configurations.contains("implementation"))
        assertTrue(mainSourceSet.isJvm, "Java main source set should be marked JVM by the init-script model")

        val testSourceSet = subA.sourceSets.find { it.name == "test" }
        assertNotNull(testSourceSet)
        assertTrue(testSourceSet.isJvm, "Java test source set should be marked JVM by the init-script model")
    }

    @Test
    fun `can get dependencies for kotlin project`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val report = with(ProgressReporter.PRINTLN) { service.getDependencies(projectRoot, projectPath = ":sub-b") }

        assertNotNull(report)
        val subB = report.projects.find { it.path == ":sub-b" }
        assertNotNull(subB)

        val compileClasspath = subB.configurations.find { it.name == "compileClasspath" }
        assertNotNull(compileClasspath)

        val kotlinMain = subB.sourceSets.find { it.name == "main" }
        assertNotNull(kotlinMain)
        assertTrue(kotlinMain.isJvm, "Kotlin JVM main source set should be marked JVM by the init-script model")

        fun hasKotlinStdlib(deps: List<GradleDependency>): Boolean {
            return deps.any { it.id.contains("kotlin-stdlib") || hasKotlinStdlib(it.children) }
        }

        assertTrue(hasKotlinStdlib(compileClasspath.dependencies), "Should contain kotlin-stdlib in compileClasspath")
    }

    @Test
    fun `can get transitive dependencies`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val report = with(ProgressReporter.PRINTLN) { service.getDependencies(projectRoot, projectPath = ":sub-a", options = DependencyRequestOptions(configuration = "testCompileClasspath")) }

        val subA = report.projects.find { it.path == ":sub-a" }
        assertNotNull(subA)

        val testCompileClasspath = subA.configurations.find { it.name == "testCompileClasspath" }
        assertNotNull(testCompileClasspath)

        fun findInDeps(deps: List<GradleDependency>, idPart: String): GradleDependency? {
            for (dep in deps) {
                if (dep.id.contains(idPart)) return dep
                val found = findInDeps(dep.children, idPart)
                if (found != null) return found
            }
            return null
        }

        val jupiter = findInDeps(testCompileClasspath.dependencies, "junit-jupiter")
        assertNotNull(jupiter, "Should find junit-jupiter in testCompileClasspath")
    }

    @Test
    fun `can filter dependencies by configuration`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val report = with(ProgressReporter.PRINTLN) { service.getDependencies(projectRoot, projectPath = ":sub-a", options = DependencyRequestOptions(configuration = "runtimeClasspath")) }

        val subA = report.projects.find { it.path == ":sub-a" }
        assertNotNull(subA)

        assertEquals(1, subA.configurations.size)
        assertEquals("runtimeClasspath", subA.configurations[0].name)
    }

    @Test
    fun `can filter only direct dependencies`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val report = with(ProgressReporter.PRINTLN) { service.getDependencies(projectRoot, projectPath = ":sub-a", options = DependencyRequestOptions(configuration = "testCompileClasspath", onlyDirect = true)) }

        val subA = report.projects.find { it.path == ":sub-a" }
        assertNotNull(subA)

        val testCompileClasspath = subA.configurations.find { it.name == "testCompileClasspath" }
        assertNotNull(testCompileClasspath)

        assertTrue(testCompileClasspath.dependencies.any { it.name == "junit-jupiter" }, "Should contain direct dependency junit-jupiter")
        assertTrue(testCompileClasspath.dependencies.all { it.children.isEmpty() }, "Direct only mode should have no children")
    }

    @Test
    fun `can get dependencies for all projects`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val report = with(ProgressReporter.PRINTLN) { service.getDependencies(projectRoot) }

        assertNotNull(report)
        assertEquals(5, report.projects.size, "Should have root, sub-a, sub-b, sub-lib, and sub-kmp")
    }

    @Test
    fun `a report across the build leaves out the projects a question doesn't fit`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val lenient = DependencyRequestOptions(skipUnmatchedProjects = true, onlyDirect = true)

        val everyProject = with(ProgressReporter.PRINTLN) { service.getDependencies(projectRoot, options = lenient) }
        assertEquals(listOf(":", ":sub-a", ":sub-b", ":sub-kmp", ":sub-lib"), everyProject.projects.map { it.path }.sorted())

        // The multiplatform project names its test classpath after its JVM target, so it has no testCompileClasspath.
        val configuration = with(ProgressReporter.PRINTLN) { service.getDependencies(projectRoot, options = lenient.copy(configuration = "testCompileClasspath")) }
        assertEquals(listOf(":", ":sub-a", ":sub-b", ":sub-lib"), configuration.projects.map { it.path }.sorted())

        // Only :sub-a declares junit-jupiter.
        val oneProject = with(ProgressReporter.PRINTLN) {
            service.getDependencies(projectRoot, options = lenient.copy(dependency = "org\\.junit\\.jupiter:junit-jupiter:.*"))
        }
        assertEquals(listOf(":sub-a"), oneProject.projects.map { it.path })
        assertTrue(allDependencies(oneProject).all { it.name == "junit-jupiter" }, "Expected only junit-jupiter, got: ${allDependencies(oneProject).map { it.id }}")

        val nowhere = assertThrows<IllegalArgumentException> {
            with(ProgressReporter.PRINTLN) { service.getDependencies(projectRoot, options = lenient.copy(dependency = "org\\.example:nowhere:.*")) }
        }
        val message = nowhere.message.orEmpty()
        assertTrue(message.contains("Dependency filter 'org\\.example:nowhere:.*' matched none of the direct dependencies in project ':sub-a'."), "Expected the init script's message for each project, got: $message")
        assertTrue(message.contains("project ':sub-kmp'"), "Expected the init script's message for each project, got: $message")
    }

    @Test
    fun `a report finds the JDK only when asked to`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())

        val withoutJdk = with(ProgressReporter.PRINTLN) { service.getDependencies(projectRoot, projectPath = ":sub-a", options = DependencyRequestOptions(detectJdk = false)) }
        assertNull(withoutJdk.projects.single().jdkHome)

        val withJdk = with(ProgressReporter.PRINTLN) { service.getDependencies(projectRoot, projectPath = ":sub-a") }
        assertNotNull(withJdk.projects.single().jdkHome)
    }

    @Test
    fun `can get dependencies for kmp project`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val report = with(ProgressReporter.PRINTLN) { service.getDependencies(projectRoot, projectPath = ":sub-kmp") }

        assertNotNull(report)
        val subKmp = report.projects.find { it.path == ":sub-kmp" }
        assertNotNull(subKmp)

        // Check for JVM and Linux targets (source sets and configurations)
        val jvmMain = subKmp.sourceSets.find { it.name == "jvmMain" }
        assertNotNull(jvmMain)
        assertTrue(jvmMain.configurations.contains("jvmMainImplementation"))
        assertTrue(jvmMain.isJvm, "KMP JVM source set should be marked JVM by the init-script model")

        val linuxMain = subKmp.sourceSets.find { it.name == "linuxX64Main" }
        assertNotNull(linuxMain, "Should find linuxX64Main source set")
        assertFalse(linuxMain.isJvm, "KMP native source set should not be marked JVM by the init-script model")

        // Verify artifacts and variants for a common dependency
        val commonMain = subKmp.sourceSets.find { it.name == "commonMain" }
        assertNotNull(commonMain)
        assertFalse(commonMain.isJvm, "KMP common source set should not be marked JVM by the init-script model")

        val jvmCompileClasspath = subKmp.configurations.find { it.name == "jvmCompileClasspath" }
        assertNotNull(jvmCompileClasspath)

        val serialization = jvmCompileClasspath.dependencies.find { it.id.contains("kotlinx-serialization-json") }
        assertNotNull(serialization)

        // Check that variant information is present
        assertNotNull(serialization.variant, "Variant should not be null for KMP dependency")
        assertTrue(serialization.variant!!.contains("jvmApiElements") || serialization.variant!!.contains("jvmRuntimeElements"), "Variant should be a JVM variant, got ${serialization.variant}")

        assertNotNull(serialization.version)
    }

    @Test
    fun `dependency regex exact version matches variant-bearing selected dependency`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val report = with(ProgressReporter.PRINTLN) {
            service.getDependencies(
                projectRoot,
                projectPath = ":sub-kmp",
                options = DependencyRequestOptions(
                    dependency = "^org\\.jetbrains\\.kotlinx:kotlinx-serialization-json(-jvm)?:${Regex.escape(TestFixturesBuildConfig.KOTLINX_SERIALIZATION_VERSION)}$",
                    checkUpdates = false
                )
            )
        }

        val deps = allDependencies(report)
        val serializationDeps = deps.filter { it.name.contains("kotlinx-serialization-json") }
        assertTrue(serializationDeps.isNotEmpty(), "Expected serialization dependency to match exact G:A:V regex")
        assertTrue(
            serializationDeps.all { it.version == TestFixturesBuildConfig.KOTLINX_SERIALIZATION_VERSION },
            "Exact G:A:V regex should only return the selected serialization version. Found: ${serializationDeps.map { it.id }}"
        )
        assertTrue(
            serializationDeps.any { it.variant?.contains("jvm", ignoreCase = true) == true },
            "Expected at least one variant-bearing JVM dependency. Found variants: ${serializationDeps.map { it.variant }}"
        )
        assertTrue(deps.none { it.name.contains("slf4j-api") }, "Filtered report should not include unrelated dependencies")

        val wrongVersion = assertThrows<Exception> {
            with(ProgressReporter.PRINTLN) {
                service.getDependencies(
                    projectRoot,
                    projectPath = ":sub-kmp",
                    options = DependencyRequestOptions(
                        dependency = "^org\\.jetbrains\\.kotlinx:kotlinx-serialization-json(-jvm)?:0\\.0\\.0$",
                        checkUpdates = false
                    )
                )
            }
        }
        assertTrue(wrongVersion.toString().contains("matched zero dependencies"), "Expected wrong version to fail, got: $wrongVersion")

        val wrongVariant = assertThrows<Exception> {
            with(ProgressReporter.PRINTLN) {
                service.getDependencies(
                    projectRoot,
                    projectPath = ":sub-kmp",
                    options = DependencyRequestOptions(
                        dependency = "^org\\.jetbrains\\.kotlinx:kotlinx-serialization-json(-jvm)?:${Regex.escape(TestFixturesBuildConfig.KOTLINX_SERIALIZATION_VERSION)}:definitelyWrongVariant$",
                        checkUpdates = false
                    )
                )
            }
        }
        assertTrue(wrongVariant.toString().contains("matched zero dependencies"), "Expected wrong variant to fail, got: $wrongVariant")
    }

    @Test
    fun `dependency regex init script path supports group and group-name candidates`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())

        val groupOnly = with(ProgressReporter.PRINTLN) {
            service.getDependencies(
                projectRoot,
                projectPath = ":sub-a",
                options = DependencyRequestOptions(
                    dependency = "^org\\.slf4j(:.*)?$",
                    checkUpdates = false
                )
            )
        }
        val groupOnlyDeps = allDependencies(groupOnly)
        assertTrue(groupOnlyDeps.any { it.group == "org.slf4j" && it.name == "slf4j-api" }, "Group regex should match slf4j-api")
        assertTrue(groupOnlyDeps.none { it.group == "org.junit.jupiter" }, "Group regex should not match unrelated groups")

        val groupAndName = with(ProgressReporter.PRINTLN) {
            service.getDependencies(
                projectRoot,
                projectPath = ":sub-a",
                options = DependencyRequestOptions(
                    dependency = "^org\\.slf4j:slf4j-api(:.*)?$",
                    checkUpdates = false
                )
            )
        }
        assertTrue(allDependencies(groupAndName).any { it.group == "org.slf4j" && it.name == "slf4j-api" }, "G:A regex should match slf4j-api")

        val noMatch = assertThrows<Exception> {
            with(ProgressReporter.PRINTLN) {
                service.getDependencies(
                    projectRoot,
                    projectPath = ":sub-a",
                    options = DependencyRequestOptions(
                        dependency = "^org\\.slf4j:missing(:.*)?$",
                        checkUpdates = false
                    )
                )
            }
        }
        assertTrue(noMatch.toString().contains("matched zero dependencies"), "Expected missing artifact to fail, got: $noMatch")
    }

    @Test
    fun `dependency filter matching only a transitive dependency points direct-only reports at onlyDirect`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        // junit-jupiter-api comes in only through junit-jupiter.
        val transitiveFilter = "^org\\.junit\\.jupiter:junit-jupiter-api(:.*)?$"

        val directOnly = assertThrows<Exception> {
            with(ProgressReporter.PRINTLN) {
                service.getDependencies(
                    projectRoot,
                    projectPath = ":sub-a",
                    options = DependencyRequestOptions(configuration = "testCompileClasspath", dependency = transitiveFilter, onlyDirect = true)
                )
            }
        }
        val message = directOnly.toString()
        assertTrue(message.contains("matched none of the direct dependencies in configuration 'testCompileClasspath'"), "Expected the error to name the direct dependencies, got: $message")
        assertTrue(message.contains("Set `onlyDirect` to false to search the full tree."), "Expected the error to point at onlyDirect, got: $message")

        val fullTree = with(ProgressReporter.PRINTLN) {
            service.getDependencies(
                projectRoot,
                projectPath = ":sub-a",
                options = DependencyRequestOptions(configuration = "testCompileClasspath", dependency = transitiveFilter, onlyDirect = false)
            )
        }
        assertTrue(allDependencies(fullTree).any { it.name == "junit-jupiter-api" }, "Expected the full tree to find junit-jupiter-api")
    }

    @Test
    fun `can get dependencies for particular configuration path`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val config = with(ProgressReporter.PRINTLN) { service.getConfigurationDependencies(projectRoot, ":sub-a:implementation") }

        assertNotNull(config)
        assertEquals("implementation", config.name)
    }

    @Test
    fun `can get dependencies for particular source set path`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val report = with(ProgressReporter.PRINTLN) { service.getSourceSetDependencies(projectRoot, ":sub-a:main") }

        assertNotNull(report)
        assertEquals("main", report.name)
        assertTrue(report.configurations.any { it.name == "implementation" })
    }

    @Test
    fun `can check for updates`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val report = with(ProgressReporter.PRINTLN) { service.getDependencies(projectRoot, projectPath = ":sub-a", options = DependencyRequestOptions(checkUpdates = true)) }

        val slf4j = report.projects.flatMap { it.configurations }
            .flatMap { it.dependencies }
            .find { it.name.contains("slf4j-api") }

        assertNotNull(slf4j)
        assertNotNull(slf4j.latestVersion, "latestVersion should not be null when checkUpdates is true")
        assertTrue(slf4j.latestVersion != slf4j.version, "latestVersion should be different from current version")
    }

    @Test
    fun `dependency regex narrows update candidates`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val report = with(ProgressReporter.PRINTLN) {
            service.getDependencies(
                projectRoot,
                projectPath = ":sub-a",
                options = DependencyRequestOptions(
                    dependency = "^org\\.slf4j:slf4j-api:${Regex.escape(TestFixturesBuildConfig.SLF4J_VERSION)}$",
                    checkUpdates = true
                )
            )
        }

        val deps = allDependencies(report)
        val slf4j = deps.find { it.name == "slf4j-api" }
        assertNotNull(slf4j, "Filtered report should contain slf4j-api")
        assertNotNull(slf4j.latestVersion, "Filtered update check should process the matched dependency")
        assertTrue(deps.none { it.name.contains("junit-jupiter") }, "Filtered report should not include unrelated test dependencies")
    }

    @Test
    fun `can filter stable version only`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val report = with(ProgressReporter.PRINTLN) {
            service.getDependencies(
                projectRoot,
                projectPath = ":sub-a",
                options = DependencyRequestOptions(
                    checkUpdates = true,
                    stableOnly = true
                )
            )
        }

        val slf4j = report.projects.flatMap { it.configurations }
            .flatMap { it.dependencies }
            .find { it.name.contains("slf4j-api") }

        assertNotNull(slf4j)
        assertNotNull(slf4j.latestVersion)
        // slf4j's stable releases are plain numbers and its pre-releases carry `-alpha` or `-beta`.
        assertTrue(slf4j.latestVersion!!.matches(Regex("""\d+(\.\d+)*""")), "Latest version ${slf4j.latestVersion} should be a stable release")
    }

    @Test
    fun `invalid configuration should return graceful error`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val exception = assertThrows<Exception> {
            with(ProgressReporter.PRINTLN) {
                service.getDependencies(
                    projectRoot = projectRoot,
                    options = DependencyRequestOptions(configuration = "fakeConfig")
                )
            }
        }

        val message = exception.toString()
        assertTrue(message.contains("Configuration 'fakeConfig' not found"), "Expected message to contain 'Configuration 'fakeConfig' not found', but got: $message")
    }

    @Test
    fun `unresolved dependency regex uses group and name only`() = runTest(timeout = 180.seconds) {
        val unresolvedProject = testGradleProject {
            useKotlinDsl(true)
            buildScript(
                """
                plugins { id("java") }
                repositories { mavenCentral() }
                dependencies { implementation("com.example:missing-artifact:1.0") }
            """.trimIndent()
            )
        }
        try {
            val projectRoot = GradleProjectRoot(unresolvedProject.pathString())
            val matching = with(ProgressReporter.PRINTLN) {
                service.getDependencies(
                    projectRoot,
                    options = DependencyRequestOptions(dependency = "^com\\.example:missing-artifact$", checkUpdates = false)
                )
            }
            assertTrue(allDependencies(matching).any { it.id == "UNRESOLVED:com.example:missing-artifact:1.0" })

            val exception = assertThrows<Exception> {
                with(ProgressReporter.PRINTLN) {
                    service.getDependencies(
                        projectRoot,
                        options = DependencyRequestOptions(dependency = "^com\\.example:missing-artifact:1\\.0$", checkUpdates = false)
                    )
                }
            }
            assertTrue(exception.toString().contains("matched zero dependencies"), "Expected G:A:V unresolved filter to fail, got: $exception")
        } finally {
            unresolvedProject.close()
        }
    }

    @Test
    fun `can filter by version regex`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val report = with(ProgressReporter.PRINTLN) {
            service.getDependencies(
                projectRoot = projectRoot,
                projectPath = ":sub-a",
                options = DependencyRequestOptions(
                    checkUpdates = true,
                    versionFilter = "^1\\..*"
                )
            )
        }

        val slf4j = report.projects.flatMap { it.configurations }
            .flatMap { it.dependencies }
            .find { it.name.contains("slf4j-api") }

        assertNotNull(slf4j)
        assertNotNull(slf4j.latestVersion)
        assertTrue(slf4j.latestVersion!!.startsWith("1."), "Expected latest version to start with 1. due to regex filter, but got ${slf4j.latestVersion}")
    }

    @Test
    fun `differentiates between different capabilities of the same project`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val report = with(ProgressReporter.PRINTLN) { service.getDependencies(projectRoot, projectPath = ":") }

        val rootProject = report.projects.find { it.path == ":" }
        assertNotNull(rootProject)

        val subDeps = rootProject.allDependencies("compileClasspath").filter { it.id.contains(":sub-lib") }
        assertEquals(3, subDeps.size, "Should have separate entries for the default and feature capabilities of :sub-lib")

        assertTrue(subDeps.any { it.children.any { c -> c.id.contains("slf4j-api") } }, "One :sub-lib should have slf4j-api")
        assertTrue(subDeps.any { it.children.any { c -> c.id.contains("guava") } }, "One :sub-lib should have guava")
    }

    @Test
    fun `differentiates between different configurations of the same project`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val report = with(ProgressReporter.PRINTLN) { service.getDependencies(projectRoot, projectPath = ":") }

        val rootProject = report.projects.find { it.path == ":" }
        assertNotNull(rootProject)

        val subDeps = rootProject.allDependencies("runtimeClasspath").filter { it.id.contains(":sub-lib") }

        assertTrue(subDeps.size >= 2, "Should have multiple entries for :sub-lib")
        assertTrue(subDeps.any { it.children.any { c -> c.id.contains("guava") } }, "Should find guava child (from feature2 or config2)")
        assertTrue(subDeps.any { it.children.any { c -> c.id.contains("slf4j-api") } }, "Should find slf4j child (from feature1)")
    }

    @Test
    fun `reports extendsFrom correctly`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val report = with(ProgressReporter.PRINTLN) { service.getDependencies(projectRoot, projectPath = ":") }

        val rootProject = report.projects.find { it.path == ":" }
        assertNotNull(rootProject)

        val childConf = rootProject.configurations.find { it.name == "childConf" }
        assertNotNull(childConf)
        assertEquals(listOf("parentConf"), childConf.extendsFrom)

        val allDeps = rootProject.allDependencies("childConf")
        assertTrue(allDeps.any { it.id.contains("guava") })
        assertTrue(allDeps.any { it.id.contains("slf4j-api") })
    }

    @Test
    fun `can get buildscript dependencies`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val report = with(ProgressReporter.PRINTLN) { service.getDependencies(projectRoot, projectPath = ":", options = DependencyRequestOptions(excludeBuildscript = false)) }

        val rootProject = report.projects.find { it.path == ":" }
        assertNotNull(rootProject)

        val buildscriptClasspath = rootProject.configurations.find { it.name == "buildscript:classpath" }
        assertNotNull(buildscriptClasspath, "Should find buildscript:classpath configuration")

        // buildscript configurations should be resolvable
        assertTrue(buildscriptClasspath.isResolvable, "buildscript:classpath should be resolvable")
    }

    @Test
    fun `can exclude buildscript dependencies`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())

        // 1. Check that they are included by default (excludeBuildscript = false)
        val reportWith = with(ProgressReporter.PRINTLN) {
            service.getDependencies(projectRoot, projectPath = ":", options = DependencyRequestOptions(excludeBuildscript = false))
        }
        val rootProjectWith = reportWith.projects.find { it.path == ":" }!!
        val config = rootProjectWith.configurations.find { it.name == "buildscript:classpath" }
        assertNotNull(config)

        // 2. Check that they are excluded when requested
        val reportWithout = with(ProgressReporter.PRINTLN) {
            service.getDependencies(projectRoot, projectPath = ":", options = DependencyRequestOptions(excludeBuildscript = true))
        }
        val rootProjectWithout = reportWithout.projects.find { it.path == ":" }!!
        assertNull(rootProjectWithout.configurations.find { it.name == "buildscript:classpath" }, "buildscript:classpath should be excluded")
    }

    @Test
    fun `can get virtual buildscript source set`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())

        val report = with(ProgressReporter.PRINTLN) {
            service.downloadSourceSetSources(projectRoot, sourceSetPath = ":buildscript")
        }

        assertEquals("buildscript", report.name)
        assertTrue(report.configurations.any { it.name == "buildscript:classpath" })
        assertTrue(report.isJvm, "Virtual buildscript source set should be marked JVM by the init-script model")
    }

    @Test
    fun `switching excludeBuildscript between calls returns distinct results`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())

        // First call: include buildscript deps
        val reportWith = with(ProgressReporter.PRINTLN) {
            service.getDependencies(projectRoot, projectPath = ":", options = DependencyRequestOptions(excludeBuildscript = false))
        }
        val rootWith = reportWith.projects.find { it.path == ":" }!!
        assertNotNull(rootWith.configurations.find { it.name == "buildscript:classpath" }, "First call should include buildscript:classpath")

        // Second call: exclude buildscript deps — must not bleed from first call's cache
        val reportWithout = with(ProgressReporter.PRINTLN) {
            service.getDependencies(projectRoot, projectPath = ":", options = DependencyRequestOptions(excludeBuildscript = true))
        }
        val rootWithout = reportWithout.projects.find { it.path == ":" }!!
        assertNull(rootWithout.configurations.find { it.name == "buildscript:classpath" }, "Second call should not include buildscript:classpath")
        assertNull(rootWithout.sourceSets.find { it.name == "buildscript" }, "Second call should not include virtual buildscript source set")
    }

    @Test
    fun `can get dependencies and sources for normally applied plugins`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())
        val config = with(ProgressReporter.PRINTLN) { service.downloadConfigurationSources(projectRoot, ":sub-b:buildscript:classpath") }

        assertNotNull(config)
        assertEquals("buildscript:classpath", config.name)
        assertTrue(config.dependencies.isNotEmpty(), "Should have buildscript dependencies")

        val allDeps = config.allDependencies().toList()

        val kotlinPlugin = allDeps.find { it.name.contains("kotlin-gradle-plugin") }
        assertNotNull(kotlinPlugin, "Should find kotlin-gradle-plugin")

        assertNotNull(kotlinPlugin.sourcesFile, "Should find sources for kotlin-gradle-plugin")
    }

    @Test
    fun `declaration search against real dependencies should succeed`() = runTest(timeout = 300.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())

        val sourcesDir = with(ProgressReporter.PRINTLN) {
            sourcesService.resolveAndProcessConfigurationSources(projectRoot, ":sub-a:runtimeClasspath", providerToIndex = getKoin().get<DeclarationSearch>())
        }

        val searchProvider = getKoin().get<DeclarationSearch>()
        val searchResults = sourceIndexService.search(sourcesDir, searchProvider, "fqn:org.slf4j.LoggerFactory").results

        assertTrue(searchResults.isNotEmpty(), "Expected search results for 'fqn:org.slf4j.LoggerFactory'")
    }

    @Test
    fun `scope to configuration should succeed`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())

        with(ProgressReporter.PRINTLN) {
            sourcesService.resolveAndProcessConfigurationSources(projectRoot, ":sub-a:compileClasspath", forceDownload = false, providerToIndex = getKoin().get<DeclarationSearch>())
        }
    }

    @Test
    fun `force download should succeed`() = runTest(timeout = 180.seconds) {
        val projectRoot = GradleProjectRoot(complexProject.pathString())

        val dependencyFilter = "^org\\.slf4j:slf4j-api(:.*)?$"

        // First download normally
        with(ProgressReporter.PRINTLN) {
            sourcesService.resolveAndProcessConfigurationSources(projectRoot, ":sub-a:compileClasspath", dependency = dependencyFilter, forceDownload = false, providerToIndex = getKoin().get<DeclarationSearch>())
        }

        // Then force download
        with(ProgressReporter.PRINTLN) {
            sourcesService.resolveAndProcessConfigurationSources(projectRoot, ":sub-a:compileClasspath", dependency = dependencyFilter, forceDownload = true, providerToIndex = getKoin().get<DeclarationSearch>())
        }
    }

    @Test
    fun `can handle Ivy repository without URL`() = runTest(timeout = 180.seconds) {
        val ivyProject = testGradleProject {
            useKotlinDsl(true)
            buildScript(
                """
                plugins { id("java") }
                repositories {
                    ivy {
                        // No URL, just patterns
                        artifactPattern("http://repo.example.com/[module]/[artifact]-[revision].[ext]")
                    }
                }
            """.trimIndent()
            )
        }
        try {
            val projectRoot = GradleProjectRoot(ivyProject.pathString())
            val report = with(ProgressReporter.PRINTLN) { service.getDependencies(projectRoot) }

            assertNotNull(report)
            val root = report.projects.find { it.path == ":" }
            assertNotNull(root)
            assertTrue(root.repositories.any { it.url == "unknown" }, "Should have an 'unknown' URL for Ivy repo without URL")
        } finally {
            ivyProject.close()
        }
    }

    private fun allDependencies(report: dev.rnett.gradle.mcp.dependencies.model.GradleDependencyReport): List<GradleDependency> =
        report.projects.flatMap { project -> project.configurations.flatMap { it.dependencies.flatMap(::flattenDependency) } }

    private fun flattenDependency(dep: GradleDependency): List<GradleDependency> =
        listOf(dep) + dep.children.flatMap(::flattenDependency)
}
