package dev.rnett.gradle.mcp.dependencies.gradle.docs

import com.vladsch.flexmark.html2md.converter.FlexmarkHtmlConverter
import com.vladsch.flexmark.util.data.MutableDataSet
import io.ktor.client.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import org.jsoup.Jsoup

interface MarkdownService : AutoCloseable {
    suspend fun downloadAsMarkdown(url: String): String
    fun convertHtml(html: String): String
}

class DefaultMarkdownService(private val client: HttpClient = HttpClient()) : MarkdownService {
    override suspend fun downloadAsMarkdown(url: String): String {
        val response = client.get(url) {
            header(HttpHeaders.Accept, "text/markdown, text/html;q=0.9, */*;q=0.8")
        }
        val contentType = response.contentType()
        val body = response.bodyAsText()

        if (contentType?.match(ContentType("text", "markdown")) == true) {
            return body
        }

        val doc = Jsoup.parse(body)

        // Remove navigation, header, and footer
        doc.select("nav, header, footer, .docs-navigation, .site-header, .site-footer, .secondary-navigation, .docs-sidebar, .top-nav, .sub-nav, .bottom-nav").remove()

        // Get the main content if possible
        val mainContent = doc.selectFirst("main, .main-content, #content, .chapter") ?: doc.body()

        return convertHtml(mainContent.html())
    }

    override fun convertHtml(html: String): String {
        val options = MutableDataSet()
        options.set(FlexmarkHtmlConverter.OUTPUT_ATTRIBUTES_ID, true)
        options.set(FlexmarkHtmlConverter.SETEXT_HEADINGS, false)
        // On by default, they write dashes, ellipses and curly quotes back as `---`, `...` and `"`, inside code too.
        options.set(FlexmarkHtmlConverter.TYPOGRAPHIC_QUOTES, false)
        options.set(FlexmarkHtmlConverter.TYPOGRAPHIC_SMARTS, false)

        val converter = FlexmarkHtmlConverter.builder(options).build()
        return converter.convert(html)
    }

    override fun close() {
        // Do not close shared client
    }
}
