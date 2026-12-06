package dev.rnett.gradle.mcp.repl

import java.nio.file.Path
import java.util.zip.ZipOutputStream

/**
 * Java statements that send the worker's ready message, for a stand-in worker to run once it has read its config.
 */
const val READY_JAVA = """System.out.println("${ReplResponse.RPC_PREFIX}{\"type\":\"dev.rnett.gradle.mcp.repl.ReplResponse.Ready\"}"); System.out.flush();"""

/**
 * Compiles [javaCode], a class named `ReplWorker` with a `main` method, into a jar at [jar] that stands in for the REPL
 * worker's jars, which the server launches by the worker's main class, `dev.rnett.gradle.mcp.repl.ReplWorker`.
 */
fun compileWorkerJar(workDir: Path, jar: Path, javaCode: String) {
    val sourceFile = workDir.resolve("ReplWorker.java")
    sourceFile.toFile().writeText("package dev.rnett.gradle.mcp.repl;\n$javaCode")

    val classesDir = workDir.resolve("worker-classes")
    val compiler = javax.tools.ToolProvider.getSystemJavaCompiler()
    compiler.run(null, null, null, "-d", classesDir.toString(), sourceFile.toString())

    val classEntry = "dev/rnett/gradle/mcp/repl/ReplWorker.class"

    ZipOutputStream(jar.toFile().outputStream()).use {
        it.putNextEntry(java.util.zip.ZipEntry(classEntry))
        it.write(classesDir.resolve(classEntry).toFile().readBytes())
        it.closeEntry()
    }
}
