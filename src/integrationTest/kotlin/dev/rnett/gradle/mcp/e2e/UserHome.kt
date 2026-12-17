package dev.rnett.gradle.mcp.e2e

import java.nio.file.Path

/**
 * Runs [block] with `user.home` set to [home], so the cleanup a server it starts runs on `~/.gradle-mcp` never reaches
 * the developer's own home. The test tasks keep its working directory out of it with `GRADLE_MCP_WORKING_DIR`.
 */
internal inline fun <T> withUserHome(home: Path, block: () -> T): T {
    val original = System.getProperty("user.home")
    System.setProperty("user.home", home.toString())
    try {
        return block()
    } finally {
        System.setProperty("user.home", original)
    }
}
