plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.power.assert)
    alias(libs.plugins.shadow)
    alias(libs.plugins.buildconfig)
}

kotlin {
    jvmToolchain(8)

    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_1_8)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

dependencies {
    implementation(project(":repl-shared"))
    implementation(project(":repl-api"))
    // At run time the compiler is the session's, which the project's Gradle resolves, so the worker is compiled against the
    // catalog's and ships none. The rest of the runtime classpath is the libraries the server has the project's Gradle resolve with it.
    compileOnly(libs.kotlin.scripting.jvm)
    compileOnly(libs.kotlin.scripting.compiler.embeddable)
    compileOnly(libs.kotlin.compiler.embeddable)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    implementation(kotlin("reflect"))

    testImplementation(libs.kotlin.scripting.jvm)
    testImplementation(libs.kotlin.scripting.compiler.embeddable)
    testImplementation(libs.kotlin.compiler.embeddable)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
}

buildConfig {
    packageName("dev.rnett.gradle.mcp.repl")
    className("WorkerBuildConfig")
    // The Kotlin the worker is compiled against, the newest it supports.
    buildConfigField("KOTLIN_VERSION", libs.versions.kotlin.get())
}

// Only the service file naming the value-class fix's registrar, whose classes are in the worker's jar. It stays out of that jar,
// since with no `-Xplugin` the compiler loads every registrar on its own class path (design/invariants.md, "Project runtime").
val valueClassFixJar = tasks.register<Jar>("valueClassFixJar") {
    archiveBaseName.set("repl-value-class-fix")
    from(layout.projectDirectory.dir("src/valueClassFix"))
}

val testKotlinStdlib2 by configurations.creating

dependencies {
    // renovate: ignore-next-line
    testKotlinStdlib2(libs.kotlin.stdlib2)
}

tasks.test {
    useJUnitPlatform()
    val stdlibJar = configurations.runtimeClasspath.get().find { it.name.startsWith("kotlin-stdlib-") && !it.name.contains("jdk") }
    if (stdlibJar != null) {
        systemProperty("kotlin.stdlib.path", stdlibJar.absolutePath)
    }
    systemProperty("kotlin.stdlib.kotlin2.path", testKotlinStdlib2.joinToString(File.pathSeparator) { it.absolutePath })
    systemProperty("GRADLE_MCP_LOG_DIR", layout.buildDirectory.dir("test-logs").get().asFile.absolutePath)
    inputs.file(valueClassFixJar.flatMap { it.archiveFile }).withPropertyName("valueClassFixJar")
    systemProperty("value.class.fix.jar", valueClassFixJar.get().archiveFile.get().asFile.absolutePath)
}

tasks.named<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadowJar") {
    archiveClassifier.set("all")
    // Only the worker's and repl-shared's classes: the API ships as a jar of its own, which snippets compile against, and the
    // libraries come from the project's Gradle with the session's compiler.
    dependencies {
        exclude { it.moduleName != "repl-shared" }
    }
    manifest {
        attributes["Main-Class"] = "dev.rnett.gradle.mcp.repl.ReplWorker"
    }
}
