package dev.rnett.gradle.mcp.dependencies.gradle.docs

import dev.rnett.gradle.mcp.GradleMcpEnvironment
import dev.rnett.gradle.mcp.ProgressReporter
import dev.rnett.gradle.mcp.lucene.LuceneReaderCache
import dev.rnett.gradle.mcp.lucene.LuceneUtils
import dev.rnett.gradle.mcp.lucene.addTextAndExact
import dev.rnett.gradle.mcp.tools.PaginationInput
import dev.rnett.gradle.mcp.utils.unorderedParallelForEach
import dev.rnett.gradle.mcp.withPhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.apache.lucene.analysis.Analyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.search.TopDocs
import org.apache.lucene.search.uhighlight.DefaultPassageFormatter
import org.apache.lucene.search.uhighlight.UnifiedHighlighter
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createParentDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * Bump on every change to how docs pages are converted or indexed: a version on disk whose `index/.done` records a lower one is
 * converted again from its kept archive on its next use.
 */
internal const val DOCS_FORMAT_VERSION = 3

private const val FORMAT_PREFIX = "format="

/** Null for a marker written before format versions, which held a timestamp. */
internal fun recordedFormatVersion(marker: String): Int? =
    marker.trim().takeIf { it.startsWith(FORMAT_PREFIX) }?.removePrefix(FORMAT_PREFIX)?.toIntOrNull()

/** Present once a version's docs are converted and indexed; its last-modified time is when a call last used them. */
internal fun docsDoneMarker(versionDir: Path): Path = versionDir.resolve("index").resolve(".done")

/** Held by whoever prepares or removes a version's docs; never deleted (see the invariant "Lock files are never deleted"). */
internal fun docsLockFile(versionDir: Path): Path = versionDir.resolve(".lock")

interface GradleDocsIndexService : AutoCloseable {
    context(progress: ProgressReporter)
    suspend fun ensureIndexed(version: String)

    context(progress: ProgressReporter)
    suspend fun search(query: String, version: String, pagination: PaginationInput = PaginationInput.DEFAULT_ITEMS): DocsSearchResponse
}

class DefaultGradleDocsIndexService(
    private val extractor: ContentExtractorService,
    private val htmlConverter: HtmlConverter,
    private val environment: GradleMcpEnvironment,
    private val readerCache: LuceneReaderCache
) : GradleDocsIndexService {

    private val analyzer: Analyzer = LuceneUtils.createBoostedAnalyzer(setOf("title_exact", "body_exact"))

    context(progress: ProgressReporter)
    @OptIn(ExperimentalCoroutinesApi::class, ExperimentalPathApi::class)
    override suspend fun ensureIndexed(version: String) {
        val versionDir = environment.cacheDir.resolve("reading_gradle_docs").resolve(version)
        val indexDir = versionDir.resolve("index")
        val doneMarker = docsDoneMarker(versionDir)

        val convertedDir = versionDir.resolve("converted")
        val ready = withContext(Dispatchers.IO) {
            val recorded = if (doneMarker.exists()) recordedFormatVersion(doneMarker.readText()) else null
            // A higher version is a newer server's work, read as it is so two releases running side by side don't undo each other.
            if (recorded != null && recorded >= DOCS_FORMAT_VERSION) return@withContext true
            // The marker goes first, so a conversion cut short is redone rather than read. The index is replaced by the writer's CREATE mode.
            doneMarker.deleteIfExists()
            convertedDir.deleteRecursively()
            Files.createDirectories(indexDir)
            Files.createDirectories(convertedDir)
            false
        }
        if (ready) return

        coroutineScope {
            val indexer = DocsIndexer(indexDir, convertedDir)
            try {
                extractor.extractEntries(version).unorderedParallelForEach(context = Dispatchers.IO) { (path, bytes) ->
                    indexer.indexFile(path, bytes)
                }

                // Pages are converted and indexed as they're extracted, under extraction's progress; only the merge is left.
                progress.withPhase("INDEXING").report(0.0, null, "Merging the search index")
                withContext(Dispatchers.IO) {
                    indexer.finish()
                }
            } finally {
                withContext(Dispatchers.IO) {
                    indexer.close()
                }
            }
        }

        withContext(Dispatchers.IO) {
            readerCache.invalidate(indexDir)
            doneMarker.writeText("$FORMAT_PREFIX$DOCS_FORMAT_VERSION")
        }
    }

    inner class DocsIndexer(indexDir: Path, val convertedDir: Path) : AutoCloseable {
        private val directory = org.apache.lucene.store.FSDirectory.open(indexDir)
        private val config = org.apache.lucene.index.IndexWriterConfig(analyzer).apply { openMode = org.apache.lucene.index.IndexWriterConfig.OpenMode.CREATE }
        private val writer = org.apache.lucene.index.IndexWriter(directory, config)

        fun indexFile(path: String, bytes: ByteArray) {
            val isHtml = path.endsWith(".html")
            val targetPath = if (isHtml) path.replace(".html", ".md") else path
            // Entry names come from a downloaded archive, so one must not write outside the converted-docs folder.
            val outFile = convertedDir.resolve(targetPath).normalize()
            require(outFile.startsWith(convertedDir.normalize())) { "Docs archive entry escapes the docs folder: $path" }

            val processedBytes = if (isHtml) htmlConverter.convert(String(bytes), detectKind(path)).toByteArray() else bytes

            val content = String(processedBytes)
            val relativePath = targetPath.replace("\\", "/")
            val tags = detectTags(relativePath)
            val title = extractTitle(targetPath, content)

            val doc = Document().apply {
                tags.forEach { tag ->
                    add(TextField("tag", tag, Field.Store.YES))
                }
                add(StringField("path", relativePath, Field.Store.YES))
                addTextAndExact("title", title)
                addTextAndExact("body", content)
            }
            writer.addDocument(doc)

            outFile.createParentDirectories()
            outFile.writeText(content)
        }

        fun finish() {
            writer.forceMerge(1)
            writer.commit()
        }

        override fun close() {
            writer.close()
            directory.close()
        }
    }

    context(progress: ProgressReporter)
    override suspend fun search(query: String, version: String, pagination: PaginationInput): DocsSearchResponse {
        ensureIndexed(version)
        val indexDir = environment.cacheDir.resolve("reading_gradle_docs").resolve(version).resolve("index")

        val reader = readerCache.get(indexDir)
        val searcher = IndexSearcher(reader)

        val luceneQuery = try {
            LuceneUtils.parseBoostedQuery(
                query,
                fields = arrayOf("title", "body", "tag"),
                exactFields = arrayOf("title_exact", "body_exact"),
                analyzer = analyzer,
                extraBoosts = mapOf(arrayOf("title_exact") to 5.0f)
            )
        } catch (e: Exception) {
            return DocsSearchResponse(
                emptyList(),
                error = LuceneUtils.formatSyntaxError(e.message)
            )
        }

        val end = pagination.offset + pagination.limit
        val topDocs = searcher.search(luceneQuery, end)
        val window = TopDocs(topDocs.totalHits, topDocs.scoreDocs.drop(pagination.offset).toTypedArray())

        val highlighter = UnifiedHighlighter.builder(searcher, analyzer)
            .withFormatter(DefaultPassageFormatter("**", "**", "... ", false))
            .build()
        val snippets = highlighter.highlight("body", luceneQuery, window)

        val results = window.scoreDocs.mapIndexed { i, scoreDoc ->
            val luceneDoc = searcher.storedFields().document(scoreDoc.doc)
            val snippet = snippets.getOrNull(i) ?: luceneDoc.get("body")?.take(200) ?: ""
            DocsSearchResult(
                title = luceneDoc.get("title") ?: "",
                path = luceneDoc.get("path") ?: "",
                snippet = snippet,
                tag = luceneDoc.get("tag") ?: ""
            )
        }
        // totalHits is a lower bound only once it's past the hits asked for, so it still says whether more exist.
        return DocsSearchResponse(results, interpretedQuery = luceneQuery.toString(), hasMore = topDocs.totalHits.value > end)
    }

    override fun close() {
        analyzer.close()
    }

    private fun detectTags(relativePath: String): List<String> {
        val tags = mutableListOf<String>()
        val baseTag = when {
            relativePath.startsWith("userguide/") -> "userguide"
            relativePath.startsWith("dsl/") -> "dsl"
            relativePath.startsWith("kotlin-dsl/") -> "dsl"
            relativePath.startsWith("javadoc/") -> "javadoc"
            relativePath.startsWith("samples/") -> "samples"
            relativePath == "release-notes.md" -> "release-notes"
            else -> "other"
        }
        tags.add(baseTag)

        if (relativePath.contains("best_practices")) {
            tags.add("best-practices")
        }

        if (relativePath.contains("upgrading_version_") || relativePath.contains("upgrading_major_version_")) {
            tags.add("upgrading")
        }

        return tags
    }

    private fun detectKind(targetPath: String): dev.rnett.gradle.mcp.DocsKind {
        return when {
            targetPath.startsWith("userguide/") -> dev.rnett.gradle.mcp.DocsKind.USERGUIDE
            targetPath.startsWith("dsl/") -> dev.rnett.gradle.mcp.DocsKind.DSL
            targetPath.startsWith("kotlin-dsl/") -> dev.rnett.gradle.mcp.DocsKind.KOTLIN_DSL
            targetPath.startsWith("javadoc/") -> dev.rnett.gradle.mcp.DocsKind.JAVADOC
            targetPath.startsWith("samples/") -> dev.rnett.gradle.mcp.DocsKind.SAMPLES
            targetPath.startsWith("release-notes.") -> dev.rnett.gradle.mcp.DocsKind.RELEASE_NOTES
            else -> dev.rnett.gradle.mcp.DocsKind.USERGUIDE
        }
    }

    private fun extractTitle(path: String, content: String): String {
        val firstLine = content.lineSequence().firstOrNull { it.startsWith("# ") }
        return firstLine?.removePrefix("# ")?.trim() ?: path.substringAfterLast('/').substringBeforeLast('.')
    }
}
