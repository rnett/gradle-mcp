@file:OptIn(UnsafeDuringIrConstructionAPI::class)

package dev.rnett.gradle.mcp.repl

import org.jetbrains.kotlin.backend.common.extensions.IrGenerationExtension
import org.jetbrains.kotlin.backend.common.extensions.IrPluginContext
import org.jetbrains.kotlin.ir.IrElement
import org.jetbrains.kotlin.ir.declarations.IrModuleFragment
import org.jetbrains.kotlin.ir.expressions.IrConstructorCall
import org.jetbrains.kotlin.ir.symbols.UnsafeDuringIrConstructionAPI
import org.jetbrains.kotlin.ir.visitors.IrVisitor

/**
 * Undoes KT-80062, which Kotlin 2.3.0 fixed (design/research/kotlin-version-compat.md, "Compiler plugins in the REPL by release"):
 * Kotlin 2.2's REPL lowering appends an argument with no parameter to each call of a constructor an earlier snippet declared. Kotlin's
 * backend ignores it, but Compose reads the constructor's parameter for each argument and throws. [ValueClassFixRegistrar] registers
 * it only on 2.2, the one release it was tested on, since walking the IR takes more compiler API than the value-class fix may use.
 */
class ExtraConstructorArgumentFixIrExtension : IrGenerationExtension {
    override fun generate(moduleFragment: IrModuleFragment, pluginContext: IrPluginContext) {
        moduleFragment.acceptChildren(ExtraArgumentRemover, null)
    }

    private object ExtraArgumentRemover : IrVisitor<Unit, Nothing?>() {
        override fun visitElement(element: IrElement, data: Nothing?) {
            if (element is IrConstructorCall) {
                val parameterCount = element.symbol.owner.parameters.size
                val arguments = element.arguments
                if (arguments.size > parameterCount) arguments.subList(parameterCount, arguments.size).clear()
            }
            element.acceptChildren(this, null)
        }
    }
}
