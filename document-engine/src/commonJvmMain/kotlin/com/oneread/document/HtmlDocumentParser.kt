package com.oneread.document

import com.oneread.database.BookFormat
import com.oneread.database.ParagraphKind
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.File

internal object HtmlDocumentParser {

    private val technicalUnwantedSelectors = listOf(
        "script", "style", "noscript", "iframe", "svg", "canvas", "form"
    )

    private val navAndAdSelectors = listOf(
        "nav", "aside", "footer", "header",
        "[role=banner]", "[role=navigation]", "[role=complementary]",
        ".advertisement", ".ad", ".ads", ".promo", ".cookie-banner", ".sidebar"
    )

    fun parseHtmlFile(
        file: File,
        titleHint: String?,
        ignoreUnwantedHtml: Boolean = true,
        ignoreNavAndAds: Boolean = true
    ): ParsedDocument {
        if (!file.exists() || !file.isFile) {
            throw DocumentParseException.CorruptedDocument("HTML file not found: ${file.absolutePath}")
        }
        val hash = EncodingAndHash.sha256File(file)
        val (html, warning) = EncodingAndHash.decodeSmart(file.readBytes())
        val doc = Jsoup.parse(html)
        val title = doc.title().trim().ifBlank {
            doc.selectFirst("h1")?.text()?.trim().orEmpty()
        }.ifBlank { titleHint ?: file.nameWithoutExtension }

        val author = doc.selectFirst("meta[name=author]")?.attr("content")?.trim()?.takeIf { it.isNotEmpty() }
        val paragraphs = extractCleanParagraphs(
            doc = doc,
            stripSiteChrome = ignoreNavAndAds,
            stripUnwantedTags = ignoreUnwantedHtml
        )
        if (paragraphs.isEmpty()) {
            throw DocumentParseException.EmptyDocument("No readable article content found in HTML file.")
        }

        val sample = paragraphs.take(30).joinToString(" ") { it.text }
        return ParsedDocument(
            id = EncodingAndHash.newId(),
            contentHash = hash,
            title = title,
            author = author,
            language = SentenceSplitter.detectLanguage(sample),
            format = BookFormat.HTML,
            chapters = listOf(
                ParsedChapter(
                    index = 0,
                    title = title,
                    paragraphs = paragraphs,
                    isLoaded = true
                )
            ),
            warnings = listOfNotNull(warning)
        )
    }

    /**
     * Shared clean HTML/XHTML extractor also reused by EPUB chapters.
     */
    fun extractCleanParagraphs(
        doc: Document,
        stripSiteChrome: Boolean = true,
        stripUnwantedTags: Boolean = true
    ): List<ParsedParagraph> {
        val selectors = buildList {
            if (stripUnwantedTags) addAll(technicalUnwantedSelectors)
            if (stripSiteChrome) addAll(navAndAdSelectors)
        }
        selectors.forEach { sel -> doc.select(sel).remove() }

        val root: Element = (if (stripSiteChrome) doc.selectFirst("article, main, [role=main]") else null)
            ?: doc.body()
            ?: doc

        val blocks = root.select("h1, h2, h3, h4, h5, h6, p, li, blockquote, pre")
        val paragraphs = mutableListOf<ParsedParagraph>()
        val seenTexts = HashSet<String>()

        if (blocks.isEmpty()) {
            val fallbackText = root.text().trim()
            if (fallbackText.isNotEmpty()) {
                paragraphs += ParsedParagraph(0, ParagraphKind.BODY, fallbackText)
            }
            return paragraphs
        }

        for (el in blocks) {
            // Skip nested <p> inside <li> or <blockquote> if parent already captured or handle cleanly
            if (el.tagName() == "p" && el.parents().any { it.tagName() in setOf("li", "blockquote") }) {
                continue
            }
            val text = el.text().replace(Regex("\\s+"), " ").trim()
            if (text.isEmpty()) continue
            // Avoid exact duplicate adjacent blocks from nested divs
            if (paragraphs.lastOrNull()?.text == text) continue

            val kind = when (el.tagName().lowercase()) {
                "h1" -> ParagraphKind.HEADING_1
                "h2" -> ParagraphKind.HEADING_2
                "h3", "h4", "h5", "h6" -> ParagraphKind.HEADING_3
                "li" -> ParagraphKind.LIST_ITEM
                "blockquote" -> ParagraphKind.QUOTE
                "pre" -> ParagraphKind.CODE
                else -> ParagraphKind.BODY
            }
            val finalText = if (kind == ParagraphKind.LIST_ITEM && !text.startsWith("•")) "• $text" else text
            if (seenTexts.add("${el.siblingIndex()}:$finalText") || kind != ParagraphKind.BODY) {
                paragraphs += ParsedParagraph(
                    index = paragraphs.size,
                    kind = kind,
                    text = finalText
                )
            }
        }
        return paragraphs
    }
}
