package dev.rnett.gradle.mcp.lucene

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.store.FSDirectory
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class LuceneReaderCacheTest {

    @TempDir
    lateinit var indexDir: Path

    @Test
    fun `an expired reader is closed with no further calls on the cache`() = runTest {
        FSDirectory.open(indexDir).use { directory ->
            IndexWriter(directory, IndexWriterConfig(StandardAnalyzer())).use { writer ->
                writer.addDocument(Document().apply { add(StringField("path", "page.md", Field.Store.YES)) })
            }
        }
        LuceneReaderCache(expireAfterAccess = 500.milliseconds).use { cache ->
            val closed = CompletableDeferred<Unit>()

            cache.get(indexDir).readerCacheHelper!!.addClosedListener { closed.complete(Unit) }

            // Real time: runTest's virtual clock doesn't reach Caffeine's scheduler.
            withContext(Dispatchers.Default) {
                withTimeout(10.seconds) { closed.await() }
            }
        }
    }
}
