package dev.rnett.gradle.mcp.repl.api

/**
 * Sends rich output from a snippet back to the agent, alongside the snippet's own result.
 */
abstract class Responder {
    /**
     * Sends [value] rendered as a snippet's result would be, or, given a [mime] type, its `toString()` with that type.
     * An `image/` type takes only a `ByteArray`. Throws when an image can't be turned into a PNG.
     */
    abstract fun render(value: Any?, mime: String? = null)

    abstract fun markdown(md: String)

    abstract fun html(fragment: String)

    abstract fun image(bytes: ByteArray, mime: String = "image/png")
}
