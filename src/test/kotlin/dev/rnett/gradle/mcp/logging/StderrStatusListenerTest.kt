package dev.rnett.gradle.mcp.logging

import ch.qos.logback.core.status.ErrorStatus
import ch.qos.logback.core.status.InfoStatus
import ch.qos.logback.core.status.WarnStatus
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.assertContains
import kotlin.test.assertEquals

class StderrStatusListenerTest {

    private val output = ByteArrayOutputStream()
    private val listener = StderrStatusListener(PrintStream(output, true))

    @Test
    fun `prints warnings and errors`() {
        listener.addStatusEvent(WarnStatus("a warning", this))
        listener.addStatusEvent(ErrorStatus("an error", this, IllegalStateException("the cause")))

        val printed = output.toString()
        assertContains(printed, "a warning")
        assertContains(printed, "an error")
        assertContains(printed, "the cause")
    }

    @Test
    fun `drops info`() {
        listener.addStatusEvent(InfoStatus("some info", this))

        assertEquals("", output.toString())
    }
}
