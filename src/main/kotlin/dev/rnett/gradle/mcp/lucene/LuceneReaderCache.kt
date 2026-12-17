package dev.rnett.gradle.mcp.lucene

import com.github.benmanes.caffeine.cache.Caffeine
import com.github.benmanes.caffeine.cache.Scheduler
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.store.FSDirectory
import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.toJavaDuration

class LuceneReaderCache(
    maximumSize: Long = 10,
    expireAfterAccess: Duration = 30.minutes
) : AutoCloseable {

    private val cache = Caffeine.newBuilder()
        .maximumSize(maximumSize)
        .expireAfterAccess(expireAfterAccess.toJavaDuration())
        // Closes an expired reader even with no later calls, so an idle server doesn't keep an index mapped, which on Windows
        // keeps the docs sweep from deleting it.
        .scheduler(Scheduler.systemScheduler())
        .removalListener<Path, DirectoryReader> { _, reader, _ ->
            reader?.close()
        }
        .build<Path, DirectoryReader> { path ->
            DirectoryReader.open(FSDirectory.open(path))
        }

    fun get(path: Path): DirectoryReader {
        return try {
            cache.get(path)
        } catch (e: Exception) {
            val cause = e.cause
            if (cause is org.apache.lucene.index.IndexNotFoundException) {
                throw IllegalStateException("Lucene index not found in $path", cause)
            }
            throw e
        }
    }

    fun invalidate(path: Path) {
        cache.invalidate(path)
    }

    override fun close() {
        cache.invalidateAll()
        cache.cleanUp()
    }
}
