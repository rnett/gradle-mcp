@file:OptIn(ExperimentalCompilerApi::class, UnsafeDuringIrConstructionAPI::class)

package dev.rnett.gradle.mcp.repl

import org.jetbrains.kotlin.backend.common.extensions.IrGenerationExtension
import org.jetbrains.kotlin.backend.common.extensions.IrPluginContext
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.config.KotlinCompilerVersion
import org.jetbrains.kotlin.ir.declarations.IrClass
import org.jetbrains.kotlin.ir.declarations.IrDeclarationOriginImpl
import org.jetbrains.kotlin.ir.declarations.IrModuleFragment
import org.jetbrains.kotlin.ir.symbols.UnsafeDuringIrConstructionAPI

/**
 * Loads [ValueClassFixIrExtension], and on Kotlin 2.2 [ExtraConstructorArgumentFixIrExtension]. The server's
 * `repl-value-class-fix.jar` names it, and the worker passes that jar to `-Xplugin` ahead of the project's plugins
 * (design/invariants.md, "Project runtime").
 */
class ValueClassFixRegistrar : CompilerPluginRegistrar() {
    override val pluginId: String = "dev.rnett.gradle.mcp.repl.value-class-fix"
    override val supportsK2: Boolean = true

    override fun ExtensionStorage.registerExtensions(configuration: CompilerConfiguration) {
        KotlinReplApi.registerIrGenerationExtension(this, ValueClassFixIrExtension())
        if (KotlinCompilerVersion.getVersion()?.startsWith("2.2.") == true) {
            KotlinReplApi.registerIrGenerationExtension(this, ExtraConstructorArgumentFixIrExtension())
        }
    }
}

/**
 * Undoes Kotlin's value-class bug in snippets (design/research/kotlin-version-compat.md, "Value classes across snippets"): from
 * 2.3.20 a snippet's class has the origin `SCRIPT_CLASS`, which makes everything in it local, so its functions taking or returning
 * a value class keep plain JVM names while later snippets call them by their mangled ones. Relabelling the class makes its
 * declarations members again, as on 2.3.0. It runs on Kotlin releases nobody tested it on, so it touches no compiler API beyond
 * the IR files, a class's origin and [IrDeclarationOriginImpl]'s constructor: the companion's origins changed their JVM type in 2.3.21.
 */
class ValueClassFixIrExtension : IrGenerationExtension {
    override fun generate(moduleFragment: IrModuleFragment, pluginContext: IrPluginContext) {
        for (file in moduleFragment.files) {
            // Only top-level classes: what's declared inside a snippet's functions and lambdas must stay local.
            for (declaration in file.declarations) {
                if (declaration is IrClass && declaration.origin.name == SCRIPT_CLASS) {
                    declaration.origin = snippetClassOrigin
                }
            }
        }
    }

    private companion object {
        const val SCRIPT_CLASS = "SCRIPT_CLASS"
        val snippetClassOrigin = IrDeclarationOriginImpl("REPL_SNIPPET_CLASS", false)
    }
}
