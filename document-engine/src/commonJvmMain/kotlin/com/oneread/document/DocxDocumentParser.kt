package com.oneread.document

import com.oneread.database.BookFormat
import com.oneread.database.ParagraphKind
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory

/**
 * Streaming SAX-based DOCX parser using O(1) XML memory overhead.
 * Works identically on Android (minSdk 26+) and Linux JVM without heavy POI/XmlBeans bloat.
 */
internal object DocxDocumentParser {

    fun parseDocxFile(file: File, titleHint: String?): ParsedDocument {
        if (!file.exists() || !file.isFile) {
            throw DocumentParseException.CorruptedDocument("DOCX file not found: ${file.absolutePath}")
        }
        val hash = EncodingAndHash.sha256File(file)

        ZipFile(file).use { zip ->
            val docEntry = zip.getEntry("word/document.xml")
                ?: throw DocumentParseException.CorruptedDocument("Invalid DOCX: missing word/document.xml")

            val (coreTitle, coreAuthor) = extractCoreMetadata(zip)
            val rawParagraphs = mutableListOf<Pair<ParagraphKind, String>>()

            val saxFactory = SAXParserFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            }
            val parser = saxFactory.newSAXParser()

            zip.getInputStream(docEntry).buffered().use { stream ->
                parser.parse(stream, object : DefaultHandler() {
                    private var inParagraph = false
                    private var inText = false
                    private var isListItem = false
                    private var styleVal: String? = null
                    private val pText = StringBuilder()

                    override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                        val name = localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':') ?: return
                        when (name) {
                            "p" -> {
                                inParagraph = true
                                isListItem = false
                                styleVal = null
                                pText.clear()
                            }
                            "pStyle" -> if (inParagraph && attributes != null) {
                                styleVal = attributes.getValue("w:val") ?: attributes.getValue("val")
                            }
                            "numPr" -> if (inParagraph) {
                                isListItem = true
                            }
                            "t", "delText" -> if (inParagraph) {
                                inText = true
                            }
                            "tab" -> if (inParagraph) {
                                pText.append(' ')
                            }
                            "br", "cr" -> if (inParagraph) {
                                pText.append('\n')
                            }
                        }
                    }

                    override fun characters(ch: CharArray, start: Int, length: Int) {
                        if (inParagraph && inText) {
                            pText.append(ch, start, length)
                        }
                    }

                    override fun endElement(uri: String?, localName: String?, qName: String?) {
                        val name = localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':') ?: return
                        when (name) {
                            "t", "delText" -> inText = false
                            "p" -> {
                                inParagraph = false
                                val clean = pText.toString().replace(Regex("[ \\t]+"), " ").trim()
                                if (clean.isNotEmpty()) {
                                    val kind = classifyStyle(styleVal, isListItem)
                                    val formatted = if (kind == ParagraphKind.LIST_ITEM && !clean.startsWith("•")) "• $clean" else clean
                                    rawParagraphs += kind to formatted
                                }
                            }
                        }
                    }
                })
            }

            if (rawParagraphs.isEmpty()) {
                throw DocumentParseException.EmptyDocument("DOCX document contains no readable text.")
            }

            // Split into chapters at Heading 1 boundaries
            val chapters = mutableListOf<ParsedChapter>()
            var currentTitle = coreTitle ?: titleHint ?: file.nameWithoutExtension
            var currentList = mutableListOf<ParsedParagraph>()
            var inferredTitle: String? = null

            for ((kind, text) in rawParagraphs) {
                if (kind == ParagraphKind.HEADING_1) {
                    if (inferredTitle == null) inferredTitle = text
                    if (currentList.isNotEmpty()) {
                        chapters += ParsedChapter(
                            index = chapters.size,
                            title = currentTitle,
                            paragraphs = currentList.toList(),
                            isLoaded = true
                        )
                        currentList = mutableListOf()
                    }
                    currentTitle = text
                }
                currentList += ParsedParagraph(
                    index = currentList.size,
                    kind = kind,
                    text = text
                )
            }
            if (currentList.isNotEmpty() || chapters.isEmpty()) {
                chapters += ParsedChapter(
                    index = chapters.size,
                    title = currentTitle,
                    paragraphs = currentList.toList(),
                    isLoaded = true
                )
            }

            val sample = rawParagraphs.take(30).joinToString(" ") { it.second }
            return ParsedDocument(
                id = EncodingAndHash.newId(),
                contentHash = hash,
                title = coreTitle ?: titleHint ?: inferredTitle ?: file.nameWithoutExtension,
                author = coreAuthor,
                language = SentenceSplitter.detectLanguage(sample),
                format = BookFormat.DOCX,
                chapters = chapters
            )
        }
    }

    private fun extractCoreMetadata(zip: ZipFile): Pair<String?, String?> {
        val coreEntry = zip.getEntry("docProps/core.xml") ?: return null to null
        var title: String? = null
        var creator: String? = null
        return try {
            val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
            val parser = factory.newSAXParser()
            zip.getInputStream(coreEntry).use { stream ->
                parser.parse(stream, object : DefaultHandler() {
                    private var currentTag: String? = null
                    private val sb = StringBuilder()

                    override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                        currentTag = localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':')
                        sb.clear()
                    }

                    override fun characters(ch: CharArray, start: Int, length: Int) {
                        if (currentTag == "title" || currentTag == "creator") {
                            sb.append(ch, start, length)
                        }
                    }

                    override fun endElement(uri: String?, localName: String?, qName: String?) {
                        val value = sb.toString().trim().takeIf { it.isNotEmpty() }
                        when (currentTag) {
                            "title" -> if (title == null) title = value
                            "creator" -> if (creator == null) creator = value
                        }
                        currentTag = null
                    }
                })
            }
            title to creator
        } catch (_: Exception) {
            null to null
        }
    }

    private fun classifyStyle(style: String?, isList: Boolean): ParagraphKind {
        if (isList) return ParagraphKind.LIST_ITEM
        val s = style?.lowercase().orEmpty()
        return when {
            s == "title" || s == "heading1" || s == "heading 1" || s == "1" -> ParagraphKind.HEADING_1
            s == "subtitle" || s == "heading2" || s == "heading 2" || s == "2" -> ParagraphKind.HEADING_2
            s.startsWith("heading") -> ParagraphKind.HEADING_3
            s.contains("quote") -> ParagraphKind.QUOTE
            s.contains("code") -> ParagraphKind.CODE
            else -> ParagraphKind.BODY
        }
    }
}
