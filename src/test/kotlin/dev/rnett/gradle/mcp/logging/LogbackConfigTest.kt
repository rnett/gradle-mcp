package dev.rnett.gradle.mcp.logging

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.PatternLayout
import ch.qos.logback.classic.joran.JoranConfigurator
import ch.qos.logback.classic.spi.LoggingEvent
import ch.qos.logback.core.status.Status
import org.junit.jupiter.api.Test
import org.w3c.dom.Document
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LogbackConfigTest {

    private fun config(): Document {
        val config = requireNotNull(javaClass.classLoader.getResource("logback.xml"))
        return config.openStream().use { DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it) }
    }

    private fun fileAppenderPattern(): String = config().getElementsByTagName("pattern").item(0).textContent

    @Test
    fun `the log is trimmed at start and names no file, which prudent mode ignores`() {
        val config = config()
        assertEquals(0, config.getElementsByTagName("file").length)
        assertEquals("true", config.getElementsByTagName("cleanHistoryOnStart").item(0)?.textContent)
        assertEquals(StderrStatusListener::class.java.name, config.getElementsByTagName("statusListener").item(0)?.attributes?.getNamedItem("class")?.textContent)
    }

    @Test
    fun `logback loads the config without warnings`() {
        val context = LoggerContext()
        val logDir = Files.createTempDirectory("logback-config-test")
        try {
            context.putProperty("GRADLE_MCP_LOG_DIR", logDir.toString())
            JoranConfigurator().apply { this.context = context }.doConfigure(requireNotNull(javaClass.classLoader.getResource("logback.xml")))
            val problems = context.statusManager.copyOfStatusList.filter { it.level >= Status.WARN }
            assertEquals(emptyList(), problems.map { it.toString() })
        } finally {
            context.stop()
            logDir.toFile().deleteRecursively()
        }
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
