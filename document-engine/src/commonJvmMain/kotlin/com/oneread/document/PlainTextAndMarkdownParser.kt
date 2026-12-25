package com.oneread.document

import com.oneread.database.BookFormat
import com.oneread.database.ParagraphKind
import org.commonmark.node.AbstractVisitor
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.ListItem
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.Text
import org.commonmark.parser.Parser
import java.io.File

internal object PlainTextAndMarkdownParser {

    private val mdParser: Parser = Parser.builder().build()

    fun parseTxtFile(file: File, titleHint: String?): ParsedDocument {
        if (!file.exists() || !file.isFile) {
            throw DocumentParseException.CorruptedDocument("File does not exist: ${file.absolutePath}")
        }
        val hash = EncodingAndHash.sha256File(file)
        val warnings = mutableListOf<String>()

        // Stream line-by-line when UTF-8 or small enough for BOM check; check first 64KB for encoding
        val sampleBytes = file.inputStream().use { inp ->
            val buf = ByteArray(64 * 1024)
            val n = inp.read(buf)
            if (n <= 0) ByteArray(0) else buf.copyOf(n)
        }
        val (_, sampleWarning) = EncodingAndHash.decodeSmart(sampleBytes)
        if (sampleWarning != null) warnings += sampleWarning

        val charset = detectCharset(sampleBytes)
        val paragraphs = mutableListOf<ParsedParagraph>()
        val chapters = mutableListOf<ParsedChapter>()
        var currentChapterTitle = titleHint?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension
        var currentParagraphs = mutableListOf<ParsedParagraph>()
        val buf = StringBuilder()

        fun flushParagraph() {
            val text = buf.toString().replace(Regex("\\s+"), " ").trim()
            buf.clear()
            if (text.isEmpty()) return
            val isHeading = looksLikePlainHeading(text)
            if (isHeading && looksLikeChapterHeading(text)) {
                if (currentParagraphs.isNotEmpty()) {
                    chapters += ParsedChapter(
                        index = chapters.size,
                        title = currentChapterTitle,
                        paragraphs = currentParagraphs.toList(),
                        isLoaded = true
                    )
                    currentParagraphs = mutableListOf()
                }
                currentChapterTitle = text
                val p = ParsedParagraph(index = 0, kind = ParagraphKind.HEADING_1, text = text)
                currentParagraphs += p
                paragraphs += p
                return
            }
            val kind = if (isHeading) ParagraphKind.HEADING_2 else ParagraphKind.BODY
            val p = ParsedParagraph(index = currentParagraphs.size, kind = kind, text = text)
            currentParagraphs += p
            paragraphs += p
        }

        file.bufferedReader(charset).use { reader ->
            var line: String?
            var firstLine = true
            while (reader.readLine().also { line = it } != null) {
                var clean = line ?: ""
                if (firstLine) {
                    clean = clean.removePrefix("\uFEFF")
                    firstLine = false
                }
                if (clean.isBlank()) {
                    flushParagraph()
                } else {
                    if (buf.isNotEmpty()) buf.append(' ')
                    buf.append(clean.trim())
                }
            }
        }
        flushParagraph()

        if (currentParagraphs.isNotEmpty() || chapters.isEmpty()) {
            chapters += ParsedChapter(
                index = chapters.size,
                title = currentChapterTitle,
                paragraphs = currentParagraphs.toList(),
                isLoaded = true
            )
        }

        val allTextSample = chapters.asSequence()
            .flatMap { it.paragraphs.asSequence() }
            .take(40)
            .joinToString(" ") { it.text }

        if (chapters.sumOf { it.paragraphs.size } == 0) {
            throw DocumentParseException.EmptyDocument("Text document is empty.")
        }

        return ParsedDocument(
            id = EncodingAndHash.newId(),
            contentHash = hash,
            title = titleHint?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension,
            language = SentenceSplitter.detectLanguage(allTextSample),
            format = BookFormat.TXT,
            chapters = chapters,
            warnings = warnings
        )
    }

    fun parseClipboard(rawText: String, titleHint: String?): ParsedDocument {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) {
            throw DocumentParseException.EmptyDocument("Clipboard text is empty.")
        }
        val hash = EncodingAndHash.sha256Text(cleaned)
        val rawBlocks = cleaned.split(Regex("\\r?\\n\\s*\\r?\\n"))
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotEmpty() }

        val paragraphs = rawBlocks.mapIndexed { idx, block ->
            val kind = if (idx == 0 && block.length <= 90 && !block.endsWith(".") && !block.endsWith("।")) {
                ParagraphKind.HEADING_1
            } else {
                ParagraphKind.BODY
            }
            ParsedParagraph(index = idx, kind = kind, text = block)
        }
        val inferredTitle = titleHint?.takeIf { it.isNotBlank() }
            ?: paragraphs.firstOrNull()?.text?.take(60)?.trimEnd('.', ',', ':', ';')
            ?: "Clipboard Note"

        return ParsedDocument(
            id = EncodingAndHash.newId(),
            contentHash = hash,
            title = inferredTitle,
            language = SentenceSplitter.detectLanguage(cleaned.take(2000)),
            format = BookFormat.CLIPBOARD,
            chapters = listOf(
                ParsedChapter(
                    index = 0,
                    title = inferredTitle,
                    paragraphs = paragraphs,
                    isLoaded = true
                )
            )
        )
    }

    fun parseMarkdownFile(file: File, titleHint: String?): ParsedDocument {
        if (!file.exists() || !file.isFile) {
            throw DocumentParseException.CorruptedDocument("File does not exist: ${file.absolutePath}")
        }
        val hash = EncodingAndHash.sha256File(file)
        val rawBytes = file.readBytes()
        val (markdown, warning) = EncodingAndHash.decodeSmart(rawBytes)
        val doc = parseMarkdownContent(markdown, hash, titleHint ?: file.nameWithoutExtension)
        return if (warning != null) doc.copy(warnings = doc.warnings + warning) else doc
    }

    internal fun parseMarkdownContent(markdown: String, hash: String, defaultTitle: String): ParsedDocument {
        val root = mdParser.parse(markdown)
        val chapters = mutableListOf<ParsedChapter>()
        var currentTitle = defaultTitle
        var currentParagraphs = mutableListOf<ParsedParagraph>()
        var docTitle: String? = null

        var child = root.firstChild
        while (child != null) {
            when (child) {
                is Heading -> {
                    val headingText = collectPlainText(child).trim()
                    if (headingText.isNotEmpty()) {
                        if (child.level == 1 && docTitle == null) {
                            docTitle = headingText
                        }
                        if (child.level <= 2 && currentParagraphs.isNotEmpty()) {
                            chapters += ParsedChapter(
                                index = chapters.size,
                                title = currentTitle,
                                paragraphs = currentParagraphs.toList(),
                                isLoaded = true
                            )
                            currentTitle = headingText
                            currentParagraphs = mutableListOf()
                        } else if (child.level <= 2 && chapters.isEmpty() && currentParagraphs.isEmpty()) {
                            currentTitle = headingText
                        }
                        val kind = when (child.level) {
                            1 -> ParagraphKind.HEADING_1
                            2 -> ParagraphKind.HEADING_2
                            else -> ParagraphKind.HEADING_3
                        }
                        currentParagraphs += ParsedParagraph(
                            index = currentParagraphs.size,
                            kind = kind,
                            text = headingText
                        )
                    }
                }
                is Paragraph -> {
                    val text = collectPlainText(child).trim()
                    if (text.isNotEmpty()) {
                        currentParagraphs += ParsedParagraph(
                            index = currentParagraphs.size,
                            kind = ParagraphKind.BODY,
                            text = text
                        )
                    }
                }
                is BlockQuote -> {
                    val text = collectPlainText(child).trim()
                    if (text.isNotEmpty()) {
                        currentParagraphs += ParsedParagraph(
                            index = currentParagraphs.size,
                            kind = ParagraphKind.QUOTE,
                            text = text
                        )
                    }
                }
                is BulletList, is OrderedList -> {
                    var item = child.firstChild
                    var num = 1
                    while (item != null) {
                        if (item is ListItem) {
                            val itemText = collectPlainText(item).trim()
                            if (itemText.isNotEmpty()) {
                                val prefix = if (child is OrderedList) "${num++}. " else "• "
                                currentParagraphs += ParsedParagraph(
                                    index = currentParagraphs.size,
                                    kind = ParagraphKind.LIST_ITEM,
                                    text = "$prefix$itemText"
                                )
                            }
                        }
                        item = item.next
                    }
                }
                is FencedCodeBlock -> {
                    val code = child.literal?.trim().orEmpty()
                    if (code.isNotEmpty()) {
                        currentParagraphs += ParsedParagraph(
                            index = currentParagraphs.size,
                            kind = ParagraphKind.CODE,
                            text = code
                        )
                    }
                }
                is IndentedCodeBlock -> {
                    val code = child.literal?.trim().orEmpty()
                    if (code.isNotEmpty()) {
                        currentParagraphs += ParsedParagraph(
                            index = currentParagraphs.size,
                            kind = ParagraphKind.CODE,
                            text = code
                        )
                    }
                }
            }
            child = child.next
        }

        if (currentParagraphs.isNotEmpty() || chapters.isEmpty()) {
            chapters += ParsedChapter(
                index = chapters.size,
                title = currentTitle,
                paragraphs = currentParagraphs.toList(),
                isLoaded = true
            )
        }

        if (chapters.sumOf { it.paragraphs.size } == 0) {
            throw DocumentParseException.EmptyDocument("Markdown document contains no readable content.")
        }

        val sample = chapters.asSequence().flatMap { it.paragraphs.asSequence() }.take(30).joinToString(" ") { it.text }
        return ParsedDocument(
            id = EncodingAndHash.newId(),
            contentHash = hash,
            title = docTitle ?: defaultTitle,
            language = SentenceSplitter.detectLanguage(sample),
            format = BookFormat.MD,
            chapters = chapters
        )
    }

    private fun collectPlainText(node: org.commonmark.node.Node): String {
        val sb = StringBuilder()
        node.accept(object : AbstractVisitor() {
            override fun visit(text: Text) {
                sb.append(text.literal)
            }
            override fun visit(code: Code) {
                sb.append(code.literal)
            }
            override fun visit(softLineBreak: SoftLineBreak) {
                sb.append(' ')
            }
            override fun visit(hardBreak: HardLineBreak) {
                sb.append('\n')
            }
        })
        return sb.toString().replace(Regex("[ \\t]+"), " ")
    }

    private fun detectCharset(sampleBytes: ByteArray): java.nio.charset.Charset {
        if (sampleBytes.size >= 2 && sampleBytes[0] == 0xFE.toByte() && sampleBytes[1] == 0xFF.toByte()) {
            return Charsets.UTF_16BE
        }
        if (sampleBytes.size >= 2 && sampleBytes[0] == 0xFF.toByte() && sampleBytes[1] == 0xFE.toByte()) {
            return Charsets.UTF_16LE
        }
        return Charsets.UTF_8
    }

    private fun looksLikePlainHeading(line: String): Boolean {
        if (line.length > 85) return false
        if (line.endsWith(".") || line.endsWith("।") || line.endsWith(",")) return false
        return looksLikeChapterHeading(line) || line.all { it.isUpperCase() || !it.isLetter() }
    }

    private fun looksLikeChapterHeading(line: String): Boolean {
        val trimmed = line.trim()
        return trimmed.matches(Regex("^(Chapter|CHAPTER|Part|PART|Section|Book|अध्याय|भाग)\\s+[0-9IVXivx०-९]+.*"))
    }
}
