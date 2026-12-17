package dev.rnett.gradle.mcp.logging

import ch.qos.logback.core.status.Status
import ch.qos.logback.core.status.StatusListener
import java.io.PrintStream

/**
 * Prints logback's warnings and errors about itself to [out], standard error by default, and drops the rest.
 * Registering any listener also keeps logback from printing its status to stdout, which carries the stdio transport.
 */
class StderrStatusListener(private val out: PrintStream = System.err) : StatusListener {
    override fun addStatusEvent(status: Status) {
        if (status.level < Status.WARN) return
        out.println(status)
        status.throwable?.printStackTrace(out)
    }
}
