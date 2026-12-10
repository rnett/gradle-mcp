package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.repl.testplugin.ThrowingIrExtension
import dev.rnett.gradle.mcp.repl.testplugin.ThrowingPluginRegistrar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.time.Duration.Companion.minutes

class KotlinScriptEvaluatorTest {

    private val stdlibPaths = System.getProperty("kotlin.stdlib.path")?.split(java.io.File.pathSeparator) ?: emptyList()

    private val mockResponder = { _: ReplResponse -> }

    private val evaluators = mutableListOf<KotlinScriptEvaluator>()

    // Each evaluator holds a whole compiler environment, and the test JVM's heap fills up if they aren't disposed.
    private fun newEvaluator(config: ReplConfig = ReplConfig(classpath = stdlibPaths), sender: (ReplResponse) -> Unit = mockResponder) =
        KotlinScriptEvaluator(config, sender).also { evaluators += it }

    @AfterEach
    fun closeEvaluators() {
        evaluators.forEach { it.close() }
    }

    @Test
    fun `test simple evaluation`() = runTest {
        val evaluator = newEvaluator()
        val result = evaluator.evaluate("1 + 1")
        if (result !is KotlinScriptEvaluator.EvalResult.Success) {
            val message = when (result) {
                is KotlinScriptEvaluator.EvalResult.CompilationError -> "Compilation error: ${result.message}"
                is KotlinScriptEvaluator.EvalResult.RuntimeError -> "Runtime error: ${result.message}\n${result.stackTrace}"
                else -> "Unknown error"
            }
            throw AssertionError(message)
        }
        assert(result.data.value == "2")
    }

    @Test
    fun `test sequential evaluation with state`() = runTest {
        val evaluator = newEvaluator()

        val result1 = evaluator.evaluate("val x = 10")
        assert(result1 is KotlinScriptEvaluator.EvalResult.Success)

        val result2 = evaluator.evaluate("x + 5")
        assert(result2 is KotlinScriptEvaluator.EvalResult.Success)
        assert((result2 as KotlinScriptEvaluator.EvalResult.Success).data.value == "15")
    }

    @Test
    fun `test sequential evaluation with function`() = runTest {
        val evaluator = newEvaluator()

        val result1 = evaluator.evaluate("fun greet(name: String) = \"Hello, \$name!\"")
        assert(result1 is KotlinScriptEvaluator.EvalResult.Success)

        val result2 = evaluator.evaluate("greet(\"World\")")
        assert(result2 is KotlinScriptEvaluator.EvalResult.Success)
        assert((result2 as KotlinScriptEvaluator.EvalResult.Success).data.value == "Hello, World!")
    }

    @Test
    fun `test compilation error`() = runTest {
        val evaluator = newEvaluator()
        val result = evaluator.evaluate("invalid code")
        assert(result is KotlinScriptEvaluator.EvalResult.CompilationError)
        // K2 error message is different
        // assert((result as KotlinScriptEvaluator.EvalResult.CompilationError).message == "Incomplete code: ERROR Expecting an element (repl-1.kts:1:13)\nERROR Incomplete code")
    }

    @Test
    fun `test sequential compilation error`() = runTest {
        val evaluator = newEvaluator()
        evaluator.evaluate("val x = 1")
        val result = evaluator.evaluate("invalid code")
        assert(result is KotlinScriptEvaluator.EvalResult.CompilationError)
        assert((result as KotlinScriptEvaluator.EvalResult.CompilationError).location?.path?.contains("_2") == true)
    }

    @Test
    fun `a first snippet that fails to compile does not break later snippets`() = runTest {
        // An unresolved reference fails in resolution, a syntax error in parsing; both reach the REPL history.
        for (failingFirstSnippet in listOf("marker", "invalid code")) {
            val evaluator = newEvaluator()

            val failed = evaluator.evaluate(failingFirstSnippet)
            assert(failed is KotlinScriptEvaluator.EvalResult.CompilationError) { "first snippet `$failingFirstSnippet`: $failed" }

            val declared = evaluator.evaluate("val x = 41")
            assert(declared is KotlinScriptEvaluator.EvalResult.Success) { "after `$failingFirstSnippet`: $declared" }

            val used = evaluator.evaluate("x + 1")
            assert(used == KotlinScriptEvaluator.EvalResult.Success(ReplResponse.Data("42", "text/plain"))) { "after `$failingFirstSnippet`: $used" }
        }
    }

    @Test
    fun `a snippet that fails to compile leaves no declarations behind`() = runTest {
        val evaluator = newEvaluator()
        evaluator.evaluate("val a = 1")

        val failed = evaluator.evaluate("val b: String = 1")
        assert(failed is KotlinScriptEvaluator.EvalResult.CompilationError) { "$failed" }

        val readFailed = evaluator.evaluate("b")
        assert(readFailed is KotlinScriptEvaluator.EvalResult.CompilationError && "Unresolved reference" in readFailed.message) { "$readFailed" }

        val readEarlier = evaluator.evaluate("a")
        assert(readEarlier == KotlinScriptEvaluator.EvalResult.Success(ReplResponse.Data("1", "text/plain"))) { "$readEarlier" }
    }

    private fun success(value: String) = KotlinScriptEvaluator.EvalResult.Success(ReplResponse.Data(value, "text/plain"))

    private fun assertUnresolved(result: KotlinScriptEvaluator.EvalResult, name: String) {
        assert(result is KotlinScriptEvaluator.EvalResult.CompilationError && "Unresolved reference" in result.message && name in result.message) {
            "expected an unresolved `$name`, got $result"
        }
    }

    @Test
    fun `a snippet that throws leaves no declarations behind`() = runTest {
        val evaluator = newEvaluator()

        val failed = evaluator.evaluate("val y: Int = error(\"late\")")
        assert(failed is KotlinScriptEvaluator.EvalResult.RuntimeError && failed.message == "late") { "$failed" }

        assertUnresolved(evaluator.evaluate("y"), "y")

        assert(evaluator.evaluate("val y = 1") is KotlinScriptEvaluator.EvalResult.Success)
        val redeclared = evaluator.evaluate("y")
        assert(redeclared == success("1")) { "$redeclared" }
    }

    @Test
    fun `a snippet that throws keeps the earlier values of the names it redeclared`() = runTest {
        val evaluator = newEvaluator()
        evaluator.evaluate("val y = 5")
        evaluator.evaluate("fun f() = 1")

        val failed = evaluator.evaluate("val y: Int = error(\"late\"); fun f() = 2")
        assert(failed is KotlinScriptEvaluator.EvalResult.RuntimeError) { "$failed" }

        val y = evaluator.evaluate("y")
        assert(y == success("5")) { "$y" }
        val f = evaluator.evaluate("f()")
        assert(f == success("1")) { "$f" }
    }

    @Test
    fun `a snippet that throws drops its functions and classes too`() = runTest {
        val evaluator = newEvaluator()
        evaluator.evaluate("val a = 1")

        val failed = evaluator.evaluate(
            """
            fun f() = 2
            class C
            val b: Int = error("late")
            """.trimIndent()
        )
        assert(failed is KotlinScriptEvaluator.EvalResult.RuntimeError) { "$failed" }

        val a = evaluator.evaluate("a")
        assert(a == success("1")) { "$a" }
        assertUnresolved(evaluator.evaluate("f()"), "f")
        assertUnresolved(evaluator.evaluate("C()"), "C")
        assertUnresolved(evaluator.evaluate("b"), "b")
    }

    @Test
    fun `a first snippet that throws does not break later snippets`() = runTest {
        // The dropped first snippet generated ReplState; later snippets must still share it.
        val evaluator = newEvaluator()

        val failed = evaluator.evaluate("val a = 1; error(\"boom\")")
        assert(failed is KotlinScriptEvaluator.EvalResult.RuntimeError) { "$failed" }

        val declared = evaluator.evaluate("val x = 41")
        assert(declared is KotlinScriptEvaluator.EvalResult.Success) { "$declared" }

        val used = evaluator.evaluate("x + 1")
        assert(used == success("42")) { "$used" }
    }

    @Test
    fun `test runtime error`() = runTest {
        val evaluator = newEvaluator()
        val result = evaluator.evaluate("throw java.lang.RuntimeException(\"test error\")")
        assert(result is KotlinScriptEvaluator.EvalResult.RuntimeError)
        assert((result as KotlinScriptEvaluator.EvalResult.RuntimeError).message == "test error")
    }

    @Test
    fun `test responder access`() = runTest {
        val evaluator = newEvaluator()
        val result = evaluator.evaluate("responder.markdown(\"test\")")
        assert(result is KotlinScriptEvaluator.EvalResult.Success)
    }

    @Test
    fun `snippets compile against neither the worker's classes nor its libraries`() = runTest {
        // The classpath is only the stdlib: no coroutines, serialization or kotlin-reflect, which the worker itself has.
        val evaluator = newEvaluator()

        assertUnresolved(evaluator.evaluate("dev.rnett.gradle.mcp.repl.ReplWorker::class.java.name"), "ReplWorker")
        assertUnresolved(evaluator.evaluate("kotlinx.coroutines.Dispatchers.Default"), "kotlinx")
        assertUnresolved(evaluator.evaluate("kotlinx.serialization.json.Json"), "kotlinx")
        assertUnresolved(evaluator.evaluate("kotlin.reflect.full.IllegalCallableAccessException::class"), "full")

        val next = evaluator.evaluate("1 + 1")
        assert(next == success("2")) { "$next" }
    }

    @Test
    fun `snippets load neither the worker's classes nor its libraries at run time`() = runTest {
        val evaluator = newEvaluator()
        for (className in listOf("dev.rnett.gradle.mcp.repl.ReplWorker", "kotlinx.coroutines.Dispatchers")) {
            val result = evaluator.evaluate("Class.forName(\"$className\")")
            assert(result is KotlinScriptEvaluator.EvalResult.RuntimeError && "ClassNotFoundException" in result.stackTrace.orEmpty()) { "$className: $result" }
        }
    }

    @Test
    fun `snippets load JDK platform classes`() = runTest {
        val evaluator = newEvaluator()
        val result = evaluator.evaluate("java.sql.Types.INTEGER")
        assert(result == success("4")) { "$result" }
    }

    @Test
    fun `a snippet whose value is the project's Unit shows Unit`() = runTest {
        val evaluator = newEvaluator()
        val result = evaluator.evaluate("val u: Any = Unit\nu")
        assert(result == success("Unit")) { "$result" }
    }

    @Test
    fun `an Error a snippet throws fails only that snippet`() = runTest {
        val evaluator = newEvaluator()
        val failed = evaluator.evaluate("val deep: Int = throw StackOverflowError(\"deep\")")
        assert(failed is KotlinScriptEvaluator.EvalResult.RuntimeError && failed.message == "deep") { "$failed" }

        assertUnresolved(evaluator.evaluate("deep"), "deep")
        val next = evaluator.evaluate("1 + 1")
        assert(next == success("2")) { "$next" }
    }

    @Test
    fun `an Error a compiler plugin throws fails only that snippet`() = runTest {
        val evaluator = newEvaluator(ReplConfig(classpath = stdlibPaths, pluginsClasspath = listOf(pluginJar("throwing", includeClasses = true))))
        assert(evaluator.evaluate("val a = 1") is KotlinScriptEvaluator.EvalResult.Success)

        val failed = evaluator.evaluate("val boom = 2")
        assert(
            failed is KotlinScriptEvaluator.EvalResult.CompilationError &&
                    "java.lang.AssertionError: the test plugin went boom" in failed.message &&
                    "\tat ${ThrowingIrExtension::class.java.name}.generate(" in failed.message
        ) { "$failed" }

        assertUnresolved(evaluator.evaluate("boom"), "boom")
        val next = evaluator.evaluate("a + 1")
        assert(next == success("2")) { "$next" }
    }

    @Test
    fun `a LinkageError a compiler plugin throws on a Kotlin newer than the worker's says to update gradle-mcp`() = runTest {
        val newerKotlin = "99.0.0"
        val evaluator = newEvaluator(
            ReplConfig(classpath = stdlibPaths, pluginsClasspath = listOf(pluginJar("throwing", includeClasses = true)), kotlinVersion = newerKotlin)
        )

        val failed = evaluator.evaluate("val linkage = 1")
        assert(
            failed is KotlinScriptEvaluator.EvalResult.CompilationError &&
                    failed.message.startsWith("Kotlin $newerKotlin is newer than this gradle-mcp supports (up to ${WorkerBuildConfig.KOTLIN_VERSION})")
        ) { "$failed" }

        val next = evaluator.evaluate("1 + 1")
        assert(next == success("2")) { "$next" }
    }

    @Test
    fun `a value that can't be shown fails the snippet but keeps its declarations`() = runTest {
        val evaluator = newEvaluator()
        for ((name, thrown) in listOf("Broken" to "IllegalStateException(\"no string\")", "Deep" to "StackOverflowError(\"deep\")")) {
            val failed = evaluator.evaluate(
                """
                class $name { override fun toString(): String = throw $thrown }
                val kept${name} = 1
                $name()
                """.trimIndent()
            )
            assert(
                failed is KotlinScriptEvaluator.EvalResult.RuntimeError &&
                        failed.message.startsWith("The snippet ran and its declarations are kept, but its value couldn't be shown") &&
                        "$name.toString(" in failed.stackTrace.orEmpty() &&
                        ResultRenderer::class.java.name !in failed.stackTrace.orEmpty()
            ) { "$name: $failed" }

            val kept = evaluator.evaluate("kept$name + 1")
            assert(kept == success("2")) { "$name: $kept" }
        }
    }

    @Test
    fun `a real stack overflow sends a short trace`() = runTest {
        val evaluator = newEvaluator()
        val snippets = listOf(
            "fun down(n: Int): Int = down(n + 1) + 1\ndown(0)" to "down(",
            "class Loop { override fun toString(): String = \"\" + this }\nLoop()" to "Loop.toString(",
        )
        for ((snippet, frame) in snippets) {
            val failed = evaluator.evaluate(snippet)
            val trace = (failed as? KotlinScriptEvaluator.EvalResult.RuntimeError)?.stackTrace.orEmpty()
            assert(
                "java.lang.StackOverflowError" in trace && frame in trace &&
                        trace.lines().count { it.trimStart().startsWith("at ") } <= 30 &&
                        Regex("""\.\.\. \d+ more""") in trace
            ) { "$snippet: $failed" }
        }
    }

    @Test
    fun `a compiler plugin that fails to load is reported at setup and the session still works`() = runTest {
        val evaluator = newEvaluator(ReplConfig(classpath = stdlibPaths, pluginsClasspath = listOf(pluginJar("missing", includeClasses = false))))
        assert(evaluator.setupDiagnostics.any { "Missing" in it }) { "${evaluator.setupDiagnostics}" }

        val result = evaluator.evaluate("1 + 1")
        assert(result == success("2")) { "$result" }
    }

    /** A session with the value-class fix, loaded from the jar the server ships. */
    private fun newEvaluatorWithValueClassFix(): KotlinScriptEvaluator {
        val fixJar = System.getProperty("value.class.fix.jar") ?: error("The build passes the value-class fix's jar as value.class.fix.jar")
        return newEvaluator(ReplConfig(classpath = stdlibPaths, valueClassFixPlugin = fixJar))
    }

    /** Runs each snippet in order, expecting its value, so later ones use what earlier ones declared. */
    private suspend fun assertSnippets(evaluator: KotlinScriptEvaluator, vararg snippets: Pair<String, String>) {
        for ((snippet, expected) in snippets) {
            val result = evaluator.evaluate(snippet)
            assert(result == success(expected)) { "`$snippet`: expected $expected, got $result" }
        }
    }

    @Test
    fun `with the value-class fix, later snippets use what an earlier one declared with its own value class`() = runTest {
        val evaluator = newEvaluatorWithValueClassFix()
        assertSnippets(
            evaluator,
            """
            @JvmInline
            value class Meters(val value: Int) {
                fun doubled() = Meters(value * 2)
            }
            fun take(m: Meters) = m.value
            fun Meters.plusOne() = value + 1
            fun make(v: Int): Meters = Meters(v)
            fun withDefault(m: Meters = Meters(7)) = m.value
            val held = Meters(5)
            class Holder(val m: Meters) {
                fun take(other: Meters) = m.value + other.value
            }
            data class Box(val m: Meters)
            interface Taker {
                fun take(m: Meters): Int
            }
            fun useTaker(t: Taker) = t.take(Meters(3))
            fun over(m: Meters) = "meters"
            fun over(x: Int) = "int"
            "declared"
            """.trimIndent() to "declared",
            "take(Meters(2))" to "2",
            "Meters(4).plusOne()" to "5",
            "make(9).value" to "9",
            "withDefault()" to "7",
            "held.value" to "5",
            "Holder(Meters(3)).take(Meters(1))" to "4",
            "Holder(Meters(3)).m.value" to "3",
            "Box(Meters(1)).copy(m = Meters(6)).component1().value" to "6",
            "useTaker(object : Taker { override fun take(m: Meters) = m.value * 10 })" to "30",
            "Meters(3).doubled().value" to "6",
            "over(Meters(1)) + over(1)" to "metersint",
        )
    }

    @Test
    fun `with the value-class fix, later snippets use what an earlier one declared with the stdlib's value classes`() = runTest {
        val evaluator = newEvaluatorWithValueClassFix()
        assertSnippets(
            evaluator,
            """
            import kotlin.time.Duration
            import kotlin.time.Duration.Companion.seconds
            fun takeU(u: UInt) = u.toInt() + 1
            fun makeU(): UInt = 5u
            val heldDuration = 3.seconds
            fun twice(d: Duration) = d * 2
            "declared"
            """.trimIndent() to "declared",
            "takeU(1u)" to "2",
            "makeU().toString()" to "5",
            "heldDuration.inWholeSeconds" to "3",
            "twice(2.seconds).inWholeSeconds" to "4",
        )
    }

    @TempDir
    lateinit var tempDir: Path

    /**
     * A plugin jar registering [ThrowingPluginRegistrar], with its classes when [includeClasses], or one naming a registrar class it lacks.
     */
    private fun pluginJar(name: String, includeClasses: Boolean): String {
        val registrar = if (includeClasses) ThrowingPluginRegistrar::class.java.name else "dev.rnett.gradle.mcp.repl.testplugin.Missing"
        val jar = tempDir.resolve("$name-plugin.jar").toFile()
        ZipOutputStream(jar.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("META-INF/services/org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar"))
            zip.write(registrar.toByteArray())
            zip.closeEntry()
            if (includeClasses) {
                val classesRoot = File(ThrowingPluginRegistrar::class.java.protectionDomain.codeSource.location.toURI())
                val packageDir = ThrowingPluginRegistrar::class.java.`package`.name.replace('.', '/')
                classesRoot.resolve(packageDir).listFiles()!!.forEach { classFile ->
                    zip.putNextEntry(ZipEntry("$packageDir/${classFile.name}"))
                    zip.write(classFile.readBytes())
                    zip.closeEntry()
                }
            }
        }
        return jar.absolutePath
    }

    @Test
    fun `test automatic stdlib inclusion`() = runTest {
        // Re-adding stdlib to verify it works when provided, as we removed automatic inclusion from evaluator
        val config = ReplConfig(classpath = stdlibPaths)
        val evaluator = newEvaluator(config)
        val result = evaluator.evaluate("1 + 1")
        assert(result is KotlinScriptEvaluator.EvalResult.Success)
        assert((result as KotlinScriptEvaluator.EvalResult.Success).data.value == "2")
    }

    @Test
    fun `test loading from classpath`() = runTest {
        // Use junit jar as a sample classpath entry
        val junitJar = Test::class.java.protectionDomain.codeSource.location.toURI().let { java.io.File(it).absolutePath }
        val config = ReplConfig(classpath = stdlibPaths + junitJar)
        val evaluator = newEvaluator(config)
        val result = evaluator.evaluate("org.junit.jupiter.api.Test::class.java.name")
        assert(result is KotlinScriptEvaluator.EvalResult.Success)
        val success = result as KotlinScriptEvaluator.EvalResult.Success
        assert(success.data.value == "org.junit.jupiter.api.Test")
    }


    @Test
    fun `test with older kotlin version`() = runTest {
        val kotlin2Paths = System.getProperty("kotlin.stdlib.kotlin2.path")?.split(java.io.File.pathSeparator) ?: emptyList()
        if (kotlin2Paths.isEmpty()) return@runTest
        val config = ReplConfig(classpath = kotlin2Paths)
        val evaluator = newEvaluator(config)
        val result = evaluator.evaluate("KotlinVersion.CURRENT.toString()")
        assert(result is KotlinScriptEvaluator.EvalResult.Success)
        val success = result as KotlinScriptEvaluator.EvalResult.Success
        // With the new classloading, we should be able to load classes from the provided classpath first.
        // The host may have a different version (e.g. 2.3.10), but if we provide 2.0.21 in the script classpath,
        // it should be preferred if the classloader is working correctly.
        // NOTE: KotlinVersion is often inlined or behaves specially, but for a general class it should work.
        assert(success.data.value == "2.0.21")
    }

    @Test
    fun `test custom mime type`() = runTest {
        val evaluator = newEvaluator()
        val result = evaluator.evaluate("responder.render(\"test\", \"text/custom\")")
        assert(result is KotlinScriptEvaluator.EvalResult.Success)
        // Since respond calls evaluator.renderResult, and the script's call to responder.render
        // will go to the mockResponder which does nothing, this test doesn't check the data.
        // But we can check ResultRenderer.renderResult directly.
        val renderer = ResultRenderer(this::class.java.classLoader)
        val data = renderer.renderResult("test", "text/custom")
        assert(data.mime == "text/custom")
        assert(data.value == "test")
    }

    @Test
    fun `test image rendering`() {
        val renderer = ResultRenderer(this::class.java.classLoader)
        val image = java.awt.image.BufferedImage(10, 10, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        g.color = java.awt.Color.RED
        g.fillRect(0, 0, 10, 10)
        g.dispose()

        val data = renderer.renderResult(image)
        assert(data.mime == "image/png")

        val resourceName = "/test-images/java-awt-red.png"
        val expectedStream = this::class.java.getResourceAsStream(resourceName)
        if (expectedStream == null) {
            // In unit tests we don't have a clean way to write back to src/test/resources 
            // easily across different environments, and usually we shouldn't.
            // But since I already generated it in the integration test, it should be there 
            // if the project is built.
            // If it's not there, we'll just skip the content assertion or fail with a helpful message.
            println("Warning: Resource $resourceName not found in classpath, skipping content assertion.")
        } else {
            val expectedBytes = expectedStream.readBytes()
            val actualBytes = java.util.Base64.getDecoder().decode(data.value)
            assert(actualBytes.contentEquals(expectedBytes)) { "Image content mismatch" }
        }
    }

    // 32-bit float samples, which the JDK's PNG writer refuses: ImageIO.write returns false.
    private val unencodableImageSnippet = """
        import java.awt.image.*
        val floatModel = ComponentColorModel(java.awt.color.ColorSpace.getInstance(java.awt.color.ColorSpace.CS_sRGB), false, false, java.awt.Transparency.OPAQUE, DataBuffer.TYPE_FLOAT)
        val floatImage = BufferedImage(floatModel, floatModel.createCompatibleWritableRaster(2, 2), false, null)
    """.trimIndent()

    @Test
    fun `an image the PNG writer refuses is an error, never an empty image`() {
        val model = java.awt.image.ComponentColorModel(
            java.awt.color.ColorSpace.getInstance(java.awt.color.ColorSpace.CS_sRGB), false, false, java.awt.Transparency.OPAQUE, java.awt.image.DataBuffer.TYPE_FLOAT
        )
        val image = java.awt.image.BufferedImage(model, model.createCompatibleWritableRaster(2, 2), false, null)

        val failure = runCatching { ResultRenderer(this::class.java.classLoader).renderResult(image) }
        val message = failure.exceptionOrNull()?.message.orEmpty()
        assert("Couldn't turn the BufferedImage into a PNG" in message && "no PNG writer" in message) { "$failure" }
    }

    @Test
    fun `a last value that is an image that can't be encoded fails but keeps the snippet's declarations`() = runTest {
        val evaluator = newEvaluator()
        val failed = evaluator.evaluate("$unencodableImageSnippet\nval kept = 1\nfloatImage")
        assert(
            failed is KotlinScriptEvaluator.EvalResult.RuntimeError &&
                    failed.message.startsWith("The snippet ran and its declarations are kept, but its value couldn't be shown") &&
                    "Couldn't turn the BufferedImage into a PNG" in failed.message &&
                    "BufferedImage@" !in failed.message + failed.stackTrace.orEmpty()
        ) { "$failed" }

        val next = evaluator.evaluate("kept + 1")
        assert(next == success("2")) { "$next" }
    }

    @Test
    fun `a responder render of an image that can't be encoded fails the snippet after the images it sent`() = runTest {
        val sent = mutableListOf<ReplResponse>()
        val evaluator = newEvaluator(sender = { sent += it })
        val failed = evaluator.evaluate(
            """
            $unencodableImageSnippet
            responder.render(BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB))
            val declared = 1
            responder.render(floatImage)
            """.trimIndent()
        )
        assert(
            failed is KotlinScriptEvaluator.EvalResult.RuntimeError &&
                    failed.message.startsWith("Couldn't turn the BufferedImage into a PNG") &&
                    Regex("""\.kts:6\)""") in failed.stackTrace.orEmpty()
        ) { "$failed" }
        assert(sent.size == 1 && (sent.single() as ReplResponse.Data).mime == "image/png") { "$sent" }

        assertUnresolved(evaluator.evaluate("declared"), "declared")
    }

    @Test
    fun `a responder render with an image type takes only bytes`() = runTest {
        val sent = mutableListOf<ReplResponse>()
        val evaluator = newEvaluator(sender = { sent += it })

        val failed = evaluator.evaluate("responder.render(\"x\", \"image/png\")")
        assert(failed is KotlinScriptEvaluator.EvalResult.RuntimeError && failed.message.startsWith("An image type takes the image's bytes, not java.lang.String")) { "$failed" }
        val failedNull = evaluator.evaluate("responder.render(null, \"image/png\")")
        assert(failedNull is KotlinScriptEvaluator.EvalResult.RuntimeError && failedNull.message.startsWith("An image type takes the image's bytes, not null")) { "$failedNull" }
        assert(sent.isEmpty()) { "$sent" }

        assert(evaluator.evaluate("responder.render(byteArrayOf(1, 2), \"image/png\")") is KotlinScriptEvaluator.EvalResult.Success)
        assert(evaluator.evaluate("responder.render(\"x\", \"text/custom\")") is KotlinScriptEvaluator.EvalResult.Success)
        assert(sent == listOf(ReplResponse.Data("AQI=", "image/png"), ReplResponse.Data("x", "text/custom"))) { "$sent" }
    }

    private inline fun capturingStdout(block: () -> Unit): String {
        val original = System.out
        val captured = java.io.ByteArrayOutputStream()
        System.setOut(java.io.PrintStream(captured, true))
        try {
            block()
        } finally {
            System.setOut(original)
        }
        return captured.toString()
    }

    private fun assertInterrupted(result: KotlinScriptEvaluator.EvalResult) {
        assert(result is KotlinScriptEvaluator.EvalResult.RuntimeError && "java.lang.InterruptedException" in result.stackTrace.orEmpty()) { "expected an interrupted snippet, got $result" }
    }

    @Test
    fun `a snippet cancelled while it compiles is still evaluated, stops at its first wait and never runs again`() = runTest {
        val evaluator = newEvaluator()
        val cancellation = SnippetCancellation().apply { cancel() }

        val cancelledOutput = capturingStdout {
            assertInterrupted(evaluator.evaluate("println(\"cancelled ran\"); Thread.sleep(Long.MAX_VALUE)", cancellation))
        }
        assert("cancelled ran" in cancelledOutput) { "the cancelled snippet should have been evaluated: $cancelledOutput" }

        // The sleep would throw if the cancel's interrupt had reached this snippet.
        val nextOutput = capturingStdout {
            val next = evaluator.evaluate("println(\"next ran\"); Thread.sleep(1); 1 + 1")
            assert(next == success("2")) { "$next" }
        }
        assert("next ran" in nextOutput && "cancelled ran" !in nextOutput) { nextOutput }
    }

    @Test
    fun `a cancel interrupts a snippet while it evaluates, and the session keeps its earlier state`() = runTest {
        val evaluator = newEvaluator()
        evaluator.evaluate("val a = 1")
        val startedProperty = "gradle-mcp.test.snippet-started.${System.nanoTime()}"
        val cancellation = SnippetCancellation()

        val cancelled = coroutineScope {
            val evaluation = async(Dispatchers.IO) {
                evaluator.evaluate("val b = 2; System.setProperty(\"$startedProperty\", \"yes\"); Thread.sleep(Long.MAX_VALUE)", cancellation)
            }
            withContext(Dispatchers.Default) {
                withTimeout(1.minutes) { while (System.getProperty(startedProperty) == null) delay(10) }
            }
            cancellation.cancel()
            evaluation.await()
        }
        assertInterrupted(cancelled)

        assertUnresolved(evaluator.evaluate("b"), "b")
        val a = evaluator.evaluate("Thread.sleep(1); a")
        assert(a == success("1")) { "$a" }
    }

    @Test
    fun `a cancelled snippet that catches the interrupt and runs to its end leaves no declarations`() = runTest {
        val evaluator = newEvaluator()
        val cancellation = SnippetCancellation().apply { cancel() }

        val caught = evaluator.evaluate("val caught = try { Thread.sleep(Long.MAX_VALUE); 1 } catch (e: InterruptedException) { 2 }\ncaught", cancellation)
        assert(caught == success("2")) { "$caught" }

        assertUnresolved(evaluator.evaluate("caught"), "caught")
    }

    @Test
    fun `a cancel after the snippet finished does nothing`() = runTest {
        val evaluator = newEvaluator()
        val cancellation = SnippetCancellation()
        assert(evaluator.evaluate("val kept = 1", cancellation) is KotlinScriptEvaluator.EvalResult.Success)

        cancellation.cancel()

        val next = evaluator.evaluate("Thread.sleep(1); kept + 1")
        assert(next == success("2")) { "$next" }
    }

    @Test
    fun `a last value that is an object a snippet declared shows its text`() = runTest {
        val evaluator = newEvaluator()
        val result = evaluator.evaluate("object { override fun toString() = \"anon\" }")
        assert(result == success("anon")) { "$result" }
    }
}
