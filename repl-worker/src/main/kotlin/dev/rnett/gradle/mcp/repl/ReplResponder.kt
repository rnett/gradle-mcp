package dev.rnett.gradle.mcp.repl

import dev.rnett.gradle.mcp.repl.api.Responder
import java.util.*

class ReplResponder(val send: (ReplResponse) -> Unit, val resultRenderer: ResultRenderer) : Responder() {

    override fun render(value: Any?, mime: String?) {
        Logger.info(ReplResponder::class, "Responding with $value with mime $mime")
        val data = resultRenderer.renderResult(value, mime)
        send(data)
    }

    override fun markdown(md: String) {
        Logger.info(ReplResponder::class, "Responding with markdown: $md")
        send(ReplResponse.Data(md, "text/markdown"))
    }

    override fun html(fragment: String) {
        Logger.info(ReplResponder::class, "Responding with html: $fragment")
        send(ReplResponse.Data(fragment, "text/html"))
    }

    override fun image(bytes: ByteArray, mime: String) {
        Logger.info(ReplResponder::class, "Responding with image with mime $mime")
        val base64 = Base64.getEncoder().encodeToString(bytes)
        send(ReplResponse.Data(base64, mime))
    }
}
