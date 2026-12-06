import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(8)

    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_1_8)
        // Snippets compile against these classes with the project's compiler, which reads Kotlin metadata only up to one
        // minor version past its own, and the metadata version follows the language version: keep this one minor above
        // the REPL's oldest supported Kotlin (design/invariants.md, "Project runtime").
        languageVersion.set(KotlinVersion.KOTLIN_2_3)
        apiVersion.set(KotlinVersion.KOTLIN_2_3)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

dependencies {
    testImplementation(libs.kotlin.test)
}

tasks.test {
    useJUnitPlatform()
}
