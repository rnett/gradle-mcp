package dev.rnett.gradle.mcp.logging

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.PatternLayout
import ch.qos.logback.classic.spi.LoggingEvent
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.ZoneId
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertTrue

class LogbackConfigTest {

    private fun fileAppenderPattern(): String {
        val config = requireNotNull(javaClass.classLoader.getResource("logback.xml"))
        val document = config.openStream().use { DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it) }
        return document.getElementsByTagName("pattern").item(0).textContent
    }

    @Test
    fun `log line dates use the calendar year at a year boundary`() {
        val context = LoggerContext()
        val layout = PatternLayout().apply {
            this.context = context
            pattern = fileAppenderPattern()
            start()
        }

        // 2024-12-30 falls in week 1 of week-based year 2025
        val event = LoggingEvent().apply {
            loggerName = "test"
            level = Level.INFO
            message = "message"
            threadName = "main"
            setMDCPropertyMap(emptyMap())
            setTimeStamp(LocalDateTime.of(2024, 12, 30, 12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
        }

        val line = layout.doLayout(event)
        assertTrue(line.startsWith("2024-12-30 12:00:00.000 "), "Expected the line to start with the calendar date, got: $line")
    }
}
