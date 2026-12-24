//import org.jetbrains.kotlin.powerassert.gradle.PowerAssertGradleExtension
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
//    alias(libs.plugins.kotlin.power.assert)
    application
    `maven-publish`
    alias(libs.plugins.buildconfig)
    alias(libs.plugins.vanniktech.maven.publish)
    alias(libs.plugins.shadow)
    `java-test-fixtures`
    `jvm-test-suite`
}

repositories {
    mavenCentral()
    maven("https://repo.gradle.org/gradle/libs-releases")
}

application {
    mainClass.set("dev.rnett.gradle.mcp.Application")
    applicationDefaultJvmArgs = listOf(
        "-Xmx1024m",
        "-Xms256m"
    )
}

val updateToolsList = tasks.register<JavaExec>("updateToolsList") {
    inputs.files(sourceSets.main.get().runtimeClasspath).withPathSensitivity(PathSensitivity.NONE)
    inputs.files(sourceSets.main.get().kotlin).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(project.rootDir.resolve("docs/tools")).withPathSensitivity(PathSensitivity.RELATIVE)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("dev.rnett.gradle.mcp.UpdateTools")
    args = listOf(project.rootDir.resolve("docs/tools").absolutePath)
}

val verifyToolsList = tasks.register<JavaExec>("verifyToolsList") {
    inputs.files(sourceSets.main.get().runtimeClasspath).withPathSensitivity(PathSensitivity.NONE)
    inputs.files(sourceSets.main.get().kotlin).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(project.rootDir.resolve("docs/tools")).withPathSensitivity(PathSensitivity.RELATIVE)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("dev.rnett.gradle.mcp.UpdateTools")
    args = listOf(project.rootDir.resolve("docs/tools").absolutePath, "--verify")
}

tasks.check {
    dependsOn(verifyToolsList)
}

val zipSkills = tasks.register<Zip>("zipSkills") {
    from("src/main/skills")
    archiveFileName.set("skills.zip")
    destinationDirectory.set(layout.buildDirectory.dir("generated/resources/skills"))
}


val updateSkillsList = tasks.register<JavaExec>("updateSkillsList") {
    inputs.files(sourceSets.main.get().output.classesDirs).withPathSensitivity(PathSensitivity.NONE)
    inputs.dir(project.rootDir.resolve("src/main/skills")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(project.rootDir.resolve("docs/skills.md")).withPathSensitivity(PathSensitivity.NONE)
    classpath = sourceSets.main.get().output.classesDirs + files(configurations.named("compileClasspath"))
    mainClass.set("dev.rnett.gradle.mcp.UpdateSkills")
    args = listOf(project.rootDir.absolutePath)
}

val verifySkillsList = tasks.register<JavaExec>("verifySkillsList") {
    inputs.files(sourceSets.main.get().output.classesDirs).withPathSensitivity(PathSensitivity.NONE)
    inputs.dir(project.rootDir.resolve("src/main/skills")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(project.rootDir.resolve("docs/skills.md")).withPathSensitivity(PathSensitivity.NONE)
    classpath = sourceSets.main.get().output.classesDirs + files(configurations.named("compileClasspath"))
    mainClass.set("dev.rnett.gradle.mcp.UpdateSkills")
    args = listOf(project.rootDir.absolutePath, "--verify")
}


sourceSets {
    main {
        resources {
            srcDir(zipSkills.map { it.destinationDirectory.get() })
        }
    }
}

dependencies {
    api(project(":repl-shared"))
    api(libs.gradle.tooling.api)

    api(libs.caffeine)
    api(libs.commons.io)

    api(libs.kotlin.reflect)
    api(libs.schema.kenerator.core)
    api(libs.schema.kenerator.serialization)
    api(libs.schema.kenerator.jsonschema)
    api(libs.kotlinx.serialization.json)

    api(libs.flexmark.html2md)

    api(libs.kotlinx.coroutines.core)
    api(libs.mcp.sdk)
    api(libs.jsoup)
    api(libs.koin.core)
    api(libs.koin.ktor)
    api(libs.koin.logger.slf4j)
    api(libs.ktor.server.netty)
    api(libs.ktor.server.di)
    api(libs.ktor.server.sse)
    api(libs.ktor.serialization.kotlinx.json)
    api(libs.ktor.server.config.yaml)
    api(libs.ktor.client.cio)
    api(libs.ktor.client.content.negotiation)
    api(libs.ktor.serialization.kotlinx.json)
    api(libs.logback.classic)

    api(libs.lucene.core)
    api(libs.lucene.codecs)
    api(libs.lucene.analysis.common)
    api(libs.lucene.queryparser)
    api(libs.lucene.highlighter)

    api(libs.ktreesitter)
    api(libs.zstd.jni)
    api(libs.commons.compress)
    api(libs.snakeyaml.engine)

    testFixturesApi(project)
    testFixturesApi(libs.kotlin.test)
    testFixturesApi(libs.kotlinx.coroutines.test)
    testFixturesApi(libs.junit.jupiter)
    testFixturesApi(libs.mockk)
    testFixturesApi(libs.koin.test)
    testFixturesApi(libs.koin.test.junit5)
    testFixturesApi(libs.ktor.client.cio)
    testFixturesApi(libs.ktor.client.content.negotiation)
    testFixturesApi(libs.ktor.client.mock)
    testFixturesApi(libs.mcp.sdk.testing)

    testImplementation(testFixtures(project))
}

kotlin {
    jvmToolchain(25)

    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
        freeCompilerArgs.addAll(
            "-Xannotation-default-target=param-property",
            "-Xcontext-parameters",
            "-opt-in=kotlin.concurrent.atomics.ExperimentalAtomicApi"
        )
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

val isCI = providers.environmentVariable("CI").orNull != null

testing {
    suites {
        val integrationTest by registering(JvmTestSuite::class) {
            dependencies {
                implementation(project())
                implementation(dependencies.testFixtures(project()))
            }


            targets {
                all {
                    testTask.configure {
                        // must keep to ensure compatability with jbang catalog entry
                        javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(21) }
                        // Each fork keeps its Gradle daemons until it exits, so this also caps the test daemons alive at once.
                        maxParallelForks = if (isCI) 3 else 4
                        if (isCI) {
                            mustRunAfter("test")
                        } else {
                            shouldRunAfter("test")
                        }
                        maxHeapSize = "1g"
                    }
                }
            }
        }

        val treeSitterTest by registering(JvmTestSuite::class) {
            dependencies {
                implementation(project())
                implementation(project.dependencies.testFixtures(project()))
            }

            targets {
                all {
                    testTask.configure {
                        maxParallelForks = if (isCI) 3 else 8
                        if (isCI) {
                            mustRunAfter("test")
                        } else {
                            shouldRunAfter("test")
                        }
                        maxHeapSize = "1g"
                    }
                }
            }
        }
    }
}

// src/test/resources/junit-platform.properties picks the fixed strategy, which JUnit won't start without this.
val testParallelism = if (isCI) "4" else "10"

tasks.test {
    systemProperty("junit.jupiter.execution.parallel.config.fixed.parallelism", testParallelism)
    maxHeapSize = "2g"
    // KotlinLinesCatalogTest reads the catalog's Kotlin lines and finds each line's test class in the integration tests.
    inputs.file("gradle/libs.versions.toml").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("versionCatalog")
    inputs.dir("src/integrationTest/kotlin").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("integrationTestSources")
    // GradleMinorIngestTest reads the wrapper's Gradle version.
    inputs.file("gradle/wrapper/gradle-wrapper.properties").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("gradleWrapperProperties")
}

// The tests of OS-specific code, the only ones CI runs on Windows and macOS. Not part of check: test already runs them.
tasks.register<Test>("osTest") {
    group = "verification"
    description = "Runs the tests tagged os, which cover the server's OS-specific code."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("os") }
    systemProperty("junit.jupiter.execution.parallel.config.fixed.parallelism", testParallelism)
    // CI shares a remote build cache across systems, and nothing else in a test task's cache key names the OS.
    inputs.property("os", providers.systemProperty("os.name"))
}

tasks.withType<Test>().configureEach {
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(21) }
    jvmArgs("--add-modules", "jdk.incubator.vector")
    useJUnitPlatform()
    systemProperty("GRADLE_MCP_LOG_DIR", layout.buildDirectory.dir("test-logs").get().asFile.absolutePath)
    // Keeps what tests unpack, and the cleanup a started server runs, out of the developer's own working directory.
    environment("GRADLE_MCP_WORKING_DIR", layout.buildDirectory.dir("test-mcp-working-dir").get().asFile.absolutePath)
    systemProperty("GRADLE_MCP_TEST_SHARED_DISTS_DIR", layout.buildDirectory.dir("test-shared-gradle-dists").get().asFile.absolutePath)
    systemProperty("docs.updateSnapshots", System.getProperty("docs.updateSnapshots"))
    // EnvProviderTest reads this back through the system's shell.
    environment("GRADLE_MCP_OS_TEST_VAR", "shell read value=1")

    // Each test JVM's scratch directory goes under here; clearing it at the start of a run removes what an
    // interrupted run left behind.
    val scratchDir = temporaryDir.resolve("scratch")
    systemProperty("GRADLE_MCP_TEST_SCRATCH_DIR", scratchDir.absolutePath)
    doFirst {
        // A test Gradle user home links wrapper/dists to the shared distributions directory, on Windows through a
        // junction, which the JDK reports as a directory and deleteRecursively follows. Delete each link as an entry
        // of its own (only isOther tells a junction apart), like FileUtils.deleteTreeWithoutFollowingLinks, but go on
        // past a file a daemon from an earlier run still holds: the next run clears it.
        fun deleteWithoutFollowingLinks(path: Path) {
            val attributes = try {
                Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            } catch (_: IOException) {
                return
            }
            if (attributes.isDirectory && !attributes.isSymbolicLink && !attributes.isOther) {
                Files.newDirectoryStream(path).use { it.toList() }.forEach(::deleteWithoutFollowingLinks)
            }
            try {
                Files.delete(path)
            } catch (_: IOException) {
            }
        }
        deleteWithoutFollowingLinks(scratchDir.toPath())
    }
}

tasks.named("check") {
    dependsOn(testing.suites.named("integrationTest"))
    dependsOn(testing.suites.named("treeSitterTest"))
}

/**
 * Shared, build-scoped state for the baseline probe. A shared build service is the
 * configuration-cache-safe way to coordinate state between task actions: the configuration cache
 * gives every task its own copy of captured script state, so plain captured objects cannot be
 * shared across tasks. Build services are recreated once per build and shared by all tasks that
 * use them (see Gradle's "Using Shared Build Services").
 *
 * The two real-Gradle suites record their start/finish from `doFirst`/`doLast` actions; the
 * baselineProbe task reads the aggregated report and writes it to `build/probes/`.
 */
abstract class BaselineProbeService : BuildService<BuildServiceParameters.None>, AutoCloseable {
    private val startedSuites = AtomicInteger(0)
    private val finishedSuites = AtomicInteger(0)
    private val peakDaemons = AtomicInteger(0)
    private val suiteStart = AtomicReference<Instant?>(null)
    private val report = AtomicReference<String?>(null)
    private val sampler = AtomicReference<ScheduledExecutorService?>(null)

    /** Called from each suite task's `doFirst`. Starts the wall clock and the daemon sampler once. */
    fun onSuiteStart() {
        if (startedSuites.incrementAndGet() == 1) {
            suiteStart.set(Instant.now())
            val scheduler = Executors.newSingleThreadScheduledExecutor()
            sampler.set(scheduler)
            scheduler.scheduleAtFixedRate(
                { peakDaemons.accumulateAndGet(countLiveGradleDaemons()) { a, b -> maxOf(a, b) } },
                0,
                2,
                TimeUnit.SECONDS
            )
        }
    }

    /**
     * Called from each suite task's `doLast`. When both suites have finished, stops the sampler and
     * aggregates the report. Returns the report, or null if measurement never completed.
     */
    fun onSuiteFinish(): String? {
        if (finishedSuites.incrementAndGet() == 2) {
            sampler.getAndSet(null)?.shutdownNow()
            val start = suiteStart.get()
            if (start != null) {
                val wall = Duration.between(start, Instant.now())
                report.set(
                    buildString {
                        appendLine("baselineProbe (reduce-test-build-volume)")
                        appendLine("timestamp: $start")
                        appendLine("suites: integrationTest, treeSitterTest")
                        appendLine("maxParallelForks: integrationTest local 4 / CI 3, treeSitterTest local 8 / CI 3")
                        appendLine("suiteWallTime: $wall")
                        appendLine("peakLiveDaemons: ${peakDaemons.get()}")
                        appendLine("note: live-daemon sampling includes the daemon running this build; compare relative runs, not absolute counts.")
                    }
                )
            }
        }
        return report.get()
    }

    /** The aggregated report, or null if it was never produced. */
    fun report(): String? = report.get()

    override fun close() {
        // Safety net: make sure the sampler is stopped even if the suites never both completed.
        sampler.getAndSet(null)?.shutdownNow()
    }

    private fun countLiveGradleDaemons(): Int {
        // A live Gradle daemon is a JVM whose main class is org.gradle.launcher.daemon.bootstrap.GradleDaemon.
        return try {
            ProcessHandle.allProcesses()
                .toList()
                .mapNotNull { handle -> runCatching { handle.info().commandLine().orElse(null) }.getOrNull() }
                .count { commandLine -> commandLine.contains("GradleDaemon") }
        } catch (e: Exception) {
            // Measurement unavailable — report 0 so the probe still records suite wall time.
            0
        }
    }
}

/**
 * Shared service instance for the baseline probe. Registered here so the suite tasks and the
 * baselineProbe task all use the same instance; created on first use, so unrelated builds never
 * touch it.
 */
val baselineProbeService = gradle.sharedServices.registerIfAbsent(
    "baselineProbeService",
    BaselineProbeService::class.java
) { }

// Attach the probe measurement to the two real-Gradle suites. The actions only run when a suite
// task executes, so ordinary builds (e.g. `test` or `check` without the probe) are unaffected.
listOf("integrationTest", "treeSitterTest").forEach { suiteTask ->
    // Bind to a local before the closures: referencing the script-level `baselineProbeService`
    // property from inside the task action closures captures the script instance (`this$0`),
    // which the configuration cache cannot serialize. A captured local Provider is fine.
    val service = baselineProbeService
    tasks.named(suiteTask) {
        usesService(service)
        doFirst { service.get().onSuiteStart() }
        doLast { service.get().onSuiteFinish() }
    }
}

/**
 * Baseline probe for the real-Gradle suites (see the `reduce-test-build-volume` change). Runs
 * `integrationTest` and `treeSitterTest` and records the combined suite wall time plus the peak
 * number of live Gradle daemons observed during the run to `build/probes/`.
 */
val baselineProbe = tasks.register("baselineProbe") {
    group = "verification"
    description = "Runs the real-Gradle suites and records a baseline of suite wall time and peak Gradle daemon count to build/probes/."

    // Same config-cache-safe local binding as above; the doLast closure must not capture the script.
    val service = baselineProbeService
    dependsOn(tasks.named("integrationTest"), tasks.named("treeSitterTest"))
    usesService(service)

    val probeDir = layout.buildDirectory.dir("probes")
    outputs.dir(probeDir)
    outputs.upToDateWhen { false }

    doLast {
        val report = service.get().report()
        if (report == null) {
            logger.warn("baselineProbe: suite timing was not captured (were the suites excluded?)")
            return@doLast
        }
        val file = probeDir.get().file("baseline-${Instant.now().toString().replace(":", "-")}.txt").asFile
        file.parentFile.mkdirs()
        file.writeText(report)
        logger.lifecycle("baselineProbe: baseline written to {}", file)
    }
}

// The REPL worker's runtime classpath, read for the coordinates of its libraries (REPL_WORKER_DEPENDENCIES).
val replWorker = configurations.dependencyScope("replWorker")
val replWorkerRuntimeClasspath = configurations.resolvable("replWorkerRuntimeClasspath") {
    extendsFrom(replWorker.get())
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
        attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.EXTERNAL))
        attribute(TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE, objects.named(TargetJvmEnvironment.STANDARD_JVM))
        attribute(org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType.attribute, org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType.jvm)
    }
}

dependencies {
    replWorker(project(":repl-worker"))
}

tasks.named<UpdateDaemonJvm>("updateDaemonJvm") {
    languageVersion = JavaLanguageVersion.of(25)
}

buildConfig {
    sourceSets.named("testFixtures") {
        useKotlinOutput { internalVisibility = false }
        buildConfigField("KOTLIN_VERSION", libs.versions.kotlin.get())
        buildConfigField("KOTLIN_2_2_0_VERSION", libs.versions.kotlinLine22r0.get())
        buildConfigField("KOTLIN_2_2_20_VERSION", libs.versions.kotlinLine22r20.get())
        buildConfigField("KOTLIN_2_3_0_VERSION", libs.versions.kotlinLine23r0.get())
        buildConfigField("KOTLIN_2_3_20_VERSION", libs.versions.kotlinLine23r20.get())
        buildConfigField("KOTLIN_2_4_0_VERSION", libs.versions.kotlinLine24r0.get())
        buildConfigField("KOTLIN_2_4_20_VERSION", libs.versions.kotlinLine24r20.get())
        buildConfigField("KOTLINX_SERIALIZATION_VERSION", libs.versions.kotlinxSerializationJson.get())
        buildConfigField("SLF4J_VERSION", libs.versions.slf4j.get())
        buildConfigField("GUAVA_VERSION", libs.versions.guava.get())
        buildConfigField("JUNIT_JUPITER_VERSION", libs.versions.junit.jupiter.get())
        buildConfigField("COMPOSE_VERSION", libs.versions.jetbrains.compose.get())
        buildConfigField("GRADLE_VERSION", libs.versions.gradleToolingApi.get())
        buildConfigField("AGP_9_VERSION", libs.versions.agp9.get())
        buildConfigField("ANDROIDX_COMPOSE_VERSION", libs.versions.androidxCompose.get())
        buildConfigField("ANDROID_COMPILE_SDK", "35")
        buildConfigField("ANDROID_MIN_SDK", "24")
        buildConfigField("ANDROID_TARGET_SDK", "35")
        buildConfigField("ANDROIDX_ACTIVITY_COMPOSE_VERSION", libs.versions.androidxActivityCompose.get())
        buildConfigField("TREE_SITTER_LANGUAGE_PACK_VERSION", libs.versions.treeSitterLanguagePack.get())
    }
    packageName("dev.rnett.gradle.mcp")
    buildConfigField("GRADLE_VERSION", libs.versions.gradleToolingApi.get())
    buildConfigField("TREE_SITTER_LANGUAGE_PACK_VERSION", libs.versions.treeSitterLanguagePack.get())
    buildConfigField("APP_VERSION", provider { "${project.version}" })

    // need to manage manually
    buildConfigField("REPL_WORKER_JAR", "repl-worker.jar")
    buildConfigField("REPL_API_JAR", "repl-api.jar")
    buildConfigField("REPL_VALUE_CLASS_FIX_JAR", "repl-value-class-fix.jar")
    buildConfigField("BUNDLED_JARS", "repl-worker.jar,repl-api.jar,repl-value-class-fix.jar")
    // The REPL's floor: the Kotlin a session compiles with when the project's is older or its source set has no Kotlin.
    buildConfigField("REPL_FALLBACK_KOTLIN_VERSION", libs.versions.kotlinLine22r20.get())
    // The worker's libraries as `group:module:version`, `;`-separated, which the project's Gradle resolves beside the session's compiler.
    buildConfigField("REPL_WORKER_DEPENDENCIES", replWorkerRuntimeClasspath.flatMap { it.incoming.resolutionResult.rootComponent }.map { root ->
        val components = mutableSetOf<ResolvedComponentResult>()
        fun visit(component: ResolvedComponentResult) {
            if (components.add(component)) component.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { visit(it.selected) }
        }
        visit(root)
        components.mapNotNull { (it.id as? ModuleComponentIdentifier)?.displayName }.sorted().joinToString(";")
    })
    buildConfigField("ALL_INIT_SCRIPTS", provider {
        layout.projectDirectory.dir("src/main/resources/init-scripts")
            .asFile.listFiles().map { it.name }
            .joinToString("|")
    })
// Ensure build is re-run if init scripts, skills, or bundled jars change
    project.tasks.matching { it.name == "generateBuildConfig" }.configureEach {
        inputs.dir("src/main/resources")
        inputs.dir("src/main/skills")
    }
}

tasks.processResources {
    from(project(":repl-worker").tasks.named("shadowJar")) {
        rename { "repl-worker.jar" }
    }
    from(project(":repl-api").tasks.named("jar")) {
        rename { "repl-api.jar" }
    }
    from(project(":repl-worker").tasks.named("valueClassFixJar")) {
        rename { "repl-value-class-fix.jar" }
    }
}

tasks.shadowJar {
    archiveClassifier = ""
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    mergeServiceFiles()
    manifest {
        attributes("Add-Modules" to "jdk.incubator.vector")
    }
}

tasks.jar {
    archiveClassifier = "single"
    manifest {
        attributes("Add-Modules" to "jdk.incubator.vector")
    }
}

mavenPublishing {
    publishToMavenCentral(automaticRelease = true)
    coordinates(group.toString(), project.name, project.version.toString())

    signAllPublications()

    pom {
        name.set("Gradle MCP")
        description.set("A MCP server for Gradle.")
        inceptionYear.set("2025")
        url.set("https://gradle-mcp.rnett.dev/")
        this.licenses {
            license {
                name.set("The Apache License, Version 2.0")
                url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                distribution.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
            }
        }
        developers {
            developer {
                id.set("rnett")
                name.set("Ryan Nett")
                url.set("https://github.com/rnett/")
            }
        }
        scm {
            url.set("https://github.com/rnett/gradle-mcp/")
            connection.set("scm:git:git://github.com/rnett/gradle-mcp.git")
            developerConnection.set("scm:git:ssh://git@github.com/rnett/gradle-mcp.git")
        }
    }
}
java {
    withSourcesJar()
    withJavadocJar()
}

publishing {
    publications {
        register<MavenPublication>("shadow") {
            from(components["shadow"])
            artifact(tasks.kotlinSourcesJar)
            artifact(tasks.named("javadocJar"))
        }
    }
}

//allprojects {
//    @OptIn(ExperimentalKotlinGradlePluginApi::class)
//    plugins.withType<org.jetbrains.kotlin.powerassert.gradle.PowerAssertGradlePlugin> {
//        configure<PowerAssertGradleExtension> {
//            functions = listOf(
//                "kotlin.assert",
//                // kotlin.test
//                "kotlin.test.assertTrue",
//                "kotlin.test.assertEquals",
//                "kotlin.test.assertNotEquals",
//                "kotlin.test.assertNull",
//                "kotlin.test.assertNotNull",
//                "kotlin.test.assertFails",
//                "kotlin.test.assertFailsWith",
//                "kotlin.test.assertContains",
//                "kotlin.test.assertContentEquals",
//                "kotlin.test.assertIs",
//                "kotlin.test.assertIsNot",
//                "kotlin.test.assertSame",
//                "kotlin.test.assertNotSame",
//            )
//        }
//    }
//}
