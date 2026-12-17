package dev.rnett.gradle.mcp

import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.time.Instant
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.notExists
import kotlin.io.path.setLastModifiedTime
import kotlin.io.path.writeBytes
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private val LOGGER = LoggerFactory.getLogger("dev.rnett.gradle.mcp.ServerFiles")

/** How long an unpacked file may go unused before a server start removes it. */
private val UNUSED_SERVER_FILE_AGE: Duration = Duration.ofDays(30)

/**
 * Returns [target], holding [bytes], and marks it used by setting its last-modified time to now, which keeps
 * [removeUnusedServerFiles] from removing it. Writes it, through a temporary file moved into place, when it's missing,
 * including when a sweep removed it.
 */
@OptIn(ExperimentalUuidApi::class)
internal fun unpackFile(target: Path, bytes: ByteArray): Path {
    try {
        target.setLastModifiedTime(FileTime.from(Instant.now()))
        return target
    } catch (_: NoSuchFileException) {
        // Not unpacked yet, or removed since: written below.
    } catch (e: IOException) {
        if (target.exists()) {
            LOGGER.debug("Could not mark {} as used", target, e)
            return target
        }
    }

    target.parent.createDirectories()
    val tempPath = target.resolveSibling("${target.fileName}.tmp.${Uuid.random()}")
    try {
        tempPath.writeBytes(bytes)
        Files.move(tempPath, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        LOGGER.info("Unpacked {}", target)
    } catch (e: Exception) {
        if (!target.exists()) throw e
        LOGGER.debug("{} was unpacked by another process or thread", target)
    } finally {
        Files.deleteIfExists(tempPath)
    }
    return target
}

/**
 * The folders [removeUnusedServerFiles] sweeps: where this release unpacks its files, and where older releases left
 * theirs under `~/.gradle-mcp`, including each version's parser libraries. Lists the old parser cache's version folders.
 */
internal fun serverFileFolders(home: Path, environment: GradleMcpEnvironment): List<Path> {
    val oldDir = home.resolve(".gradle-mcp")
    val oldParserVersions = oldDir.resolve("cache").resolve("tree-sitter-language-pack")
        .takeIf { it.isDirectory() }
        ?.listDirectoryEntries()
        ?.filter { it.isDirectory(LinkOption.NOFOLLOW_LINKS) }
        ?.sorted()
        .orEmpty()
    return listOf(
        environment.jarsDir,
        environment.initScriptsDir,
        oldDir.resolve("jars"),
        oldDir.resolve("init-scripts"),
        oldDir.resolve("logs"),
    ) + oldParserVersions.flatMap { listOf(it, it.resolve("libs")) }
}

/** Removes what no call has used for [UNUSED_SERVER_FILE_AGE] from each of [serverFileFolders]; never throws. */
internal fun removeUnusedServerFiles(home: Path, environment: GradleMcpEnvironment) {
    val now = Instant.now()
    val folders = try {
        serverFileFolders(home, environment)
    } catch (e: Exception) {
        LOGGER.warn("Could not list the folders to clean up", e)
        return
    }
    folders.forEach { folder ->
        try {
            removeUnusedFiles(folder, now)
        } catch (e: Exception) {
            LOGGER.warn("Could not clean up unused files in {}", folder, e)
        }
    }
}

/**
 * Deletes the regular files directly in [folder] last modified [UNUSED_SERVER_FILE_AGE] or more before [now]. Subfolders,
 * symlinks and `.lock` files stay (see the invariant "Lock files are never deleted"), and a file that won't delete, such
 * as a jar a REPL worker holds open on Windows, is logged and skipped.
 */
internal fun removeUnusedFiles(folder: Path, now: Instant) {
    if (folder.notExists()) return
    val cutoff = now.minus(UNUSED_SERVER_FILE_AGE)
    Files.newDirectoryStream(folder).use { entries ->
        for (entry in entries) {
            if (entry.fileName.toString().endsWith(".lock")) continue
            try {
                val attributes = Files.readAttributes(entry, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                if (!attributes.isRegularFile || attributes.lastModifiedTime().toInstant().isAfter(cutoff)) continue
                if (Files.deleteIfExists(entry)) {
                    LOGGER.info("Removed unused {}", entry)
                }
            } catch (_: NoSuchFileException) {
                // Already gone.
            } catch (e: IOException) {
                LOGGER.warn("Could not remove unused {}", entry, e)
            }
        }
    }
}
