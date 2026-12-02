package dev.rnett.gradle.mcp.repl

import java.nio.file.Path
import java.util.zip.ZipOutputStream

/**
 * Compiles [javaCode], a single class named [className] with a `main` method, into an executable jar at [jar], to stand in for the REPL worker.
 */
fun compileWorkerJar(workDir: Path, jar: Path, className: String, javaCode: String) {
    val sourceFile = workDir.resolve("$className.java")
    sourceFile.toFile().writeText(javaCode)

    val compiler = javax.tools.ToolProvider.getSystemJavaCompiler()
    compiler.run(null, null, null, sourceFile.toString())

    val classFile = workDir.resolve("$className.class")

    ZipOutputStream(jar.toFile().outputStream()).use {
        val manifest = java.util.jar.Manifest()
        manifest.mainAttributes[java.util.jar.Attributes.Name.MANIFEST_VERSION] = "1.0"
        manifest.mainAttributes[java.util.jar.Attributes.Name.MAIN_CLASS] = className

        it.putNextEntry(java.util.zip.ZipEntry("META-INF/MANIFEST.MF"))
        manifest.write(it)
        it.closeEntry()

        it.putNextEntry(java.util.zip.ZipEntry("$className.class"))
        it.write(classFile.toFile().readBytes())
        it.closeEntry()
    }
}
