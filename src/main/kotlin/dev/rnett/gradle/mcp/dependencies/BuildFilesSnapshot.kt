package dev.rnett.gradle.mcp.dependencies

import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

/**
 * The size and last-modified time of each of a build's files, by path, so a change to one, or one added or removed, makes the snapshot differ.
 *
 * The build's files are its settings and build scripts, `gradle.properties`, version catalogs and lock files anywhere in the project,
 * every file in the root `gradle` folder, in `buildSrc` and in each nested build (a folder with its own settings script) apart from their
 * outputs, and the Gradle user home's `gradle.properties` and init scripts.
 */
internal data class BuildFilesSnapshot(private val files: Map<Path, FileStamp>) {

    data class FileStamp(val size: Long, val lastModified: Long)

    companion object {
        // Outputs and tool state, never read as build input.
        private val SKIPPED_DIRECTORIES = setOf("build", "out", ".gradle", ".git", ".idea", ".kotlin", "node_modules")
        private val SETTINGS_SCRIPTS = listOf("settings.gradle.kts", "settings.gradle")

        fun take(projectRoot: Path, gradleUserHome: Path): BuildFilesSnapshot {
            val files = HashMap<Path, FileStamp>()
            fun record(file: Path, attributes: BasicFileAttributes) {
                files[file] = FileStamp(attributes.size(), attributes.lastModifiedTime().toMillis())
            }

            Files.walkFileTree(projectRoot, object : SimpleFileVisitor<Path>() {
                // The buildSrc, root `gradle` folder or nested build being walked, where every file counts.
                private var wholeFolder: Path? = null

                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (dir == projectRoot) return FileVisitResult.CONTINUE
                    if (dir.name in SKIPPED_DIRECTORIES) return FileVisitResult.SKIP_SUBTREE
                    if (wholeFolder == null) {
                        if ((dir.parent == projectRoot && (dir.name == "buildSrc" || dir.name == "gradle")) || SETTINGS_SCRIPTS.any { dir.resolve(it).isRegularFile() }) {
                            wholeFolder = dir
                        } else if (dir.name == "src") {
                            // An ordinary project's sources.
                            return FileVisitResult.SKIP_SUBTREE
                        }
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (wholeFolder != null || isBuildFile(file.name)) record(file, attrs)
                    return FileVisitResult.CONTINUE
                }

                // A file that vanished or can't be read mid-walk is left out, which a later snapshot sees as a change if it matters.
                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE

                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    if (dir == wholeFolder) wholeFolder = null
                    return FileVisitResult.CONTINUE
                }
            })

            listOf("gradle.properties", "init.gradle", "init.gradle.kts").map(gradleUserHome::resolve).filter { it.isRegularFile() }.forEach {
                record(it, Files.readAttributes(it, BasicFileAttributes::class.java))
            }
            val initScripts = gradleUserHome.resolve("init.d")
            if (initScripts.isDirectory()) {
                Files.walkFileTree(initScripts, object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        record(file, attrs)
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
                })
            }
            return BuildFilesSnapshot(files)
        }

        private fun isBuildFile(name: String): Boolean =
            name.endsWith(".gradle") || name.endsWith(".gradle.kts") || name == "gradle.properties" ||
                name.endsWith(".versions.toml") || name.endsWith(".lockfile")
    }
}
