@file:OptIn(ExperimentalCompilerApi::class)

package dev.rnett.gradle.mcp.repl.testplugin

import org.jetbrains.kotlin.backend.common.extensions.IrGenerationExtension
import org.jetbrains.kotlin.backend.common.extensions.IrPluginContext
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.ir.declarations.IrModuleFragment
import org.jetbrains.kotlin.ir.util.dump

/**
 * A compiler plugin that throws an [Error] while compiling any snippet that mentions `boom`, as a broken plugin might, and a
 * [NoSuchMethodError] for one that mentions `linkage`, as a plugin built against another Kotlin might.
 * Tests package it into a plugin jar of its own.
 */
class ThrowingPluginRegistrar : CompilerPluginRegistrar() {
    override val pluginId: String = "dev.rnett.gradle.mcp.repl.testplugin.throwing"
    override val supportsK2: Boolean = true

    override fun ExtensionStorage.registerExtensions(configuration: CompilerConfiguration) {
        IrGenerationExtension.registerExtension(ThrowingIrExtension())
    }
}

class ThrowingIrExtension : IrGenerationExtension {
    override fun generate(moduleFragment: IrModuleFragment, pluginContext: IrPluginContext) {
        val dump = moduleFragment.dump()
        if ("boom" in dump) throw AssertionError("the test plugin went boom")
        if ("linkage" in dump) throw NoSuchMethodError("the test plugin called a method this Kotlin lacks")
    }
}
