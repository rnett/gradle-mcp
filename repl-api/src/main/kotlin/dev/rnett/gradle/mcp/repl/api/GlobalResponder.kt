package dev.rnett.gradle.mcp.repl.api

/**
 * Holds the session's [Responder], which every snippet imports as `responder`, since Kotlin's K2 REPL has no provided properties.
 */
object GlobalResponder {
    @Volatile
    private var instance: Responder? = null

    @JvmStatic
    fun setInstance(value: Responder) {
        instance = value
    }

    @JvmStatic
    val responder: Responder
        get() = instance ?: throw IllegalStateException("The REPL's responder isn't set up")
}
