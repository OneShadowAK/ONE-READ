package com.oneread.document

import com.oneread.database.BookFormat
import com.oneread.database.ParagraphKind
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.File
import java.net.URLDecoder
import java.util.zip.ZipFile

internal object EpubDocumentParser {

    fun inspectEpub(file: File, titleHint: String?): ParsedDocument {
        if (!file.exists() || !file.isFile) {
            throw DocumentParseException.CorruptedDocument("EPUB file not found: ${file.absolutePath}")
        }
        val hash = EncodingAndHash.sha256File(file)

        ZipFile(file).use { zip ->
            val containerXml = readEntryText(zip, "META-INF/container.xml")
                ?: throw DocumentParseException.CorruptedDocument("Invalid EPUB: missing META-INF/container.xml")
            val containerDoc = Jsoup.parse(containerXml, "", Parser.xmlParser())
            val opfPath = containerDoc.selectFirst("rootfile")?.attr("full-path")?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: throw DocumentParseException.CorruptedDocument("Invalid EPUB: missing OPF rootfile path")

            val opfXml = readEntryText(zip, opfPath)
                ?: throw DocumentParseException.CorruptedDocument("Invalid EPUB: missing OPF file at $opfPath")
            val opfDoc = Jsoup.parse(opfXml, "", Parser.xmlParser())
            val opfBaseDir = opfPath.substringBeforeLast('/', "")

            val title = opfDoc.selectFirst("metadata > dc|title, metadata > title")?.text()?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: titleHint ?: file.nameWithoutExtension
            val author = opfDoc.selectFirst("metadata > dc|creator, metadata > creator")?.text()?.trim()
                ?.takeIf { it.isNotEmpty() }
            val rawLang = opfDoc.selectFirst("metadata > dc|language, metadata > language")?.text()?.trim()
                ?.lowercase().orEmpty()

            val manifestById = linkedMapOf<String, ManifestItem>()
            opfDoc.select("manifest > item").forEach { item ->
                val id = item.attr("id")
                val href = decodeHref(item.attr("href"))
                val mediaType = item.attr("media-type")
                val properties = item.attr("properties")
                if (id.isNotBlank() && href.isNotBlank()) {
                    manifestById[id] = ManifestItem(
                        id = id,
                        resolvedPath = resolveRelativePath(opfBaseDir, href),
                        mediaType = mediaType,
                        properties = properties
                    )
                }
            }

            // Cover extraction (EPUB 3 properties="cover-image" OR EPUB 2 <meta name="cover" content="id"/>)
            val coverIdFromMeta = opfDoc.selectFirst("metadata > meta[name=cover]")?.attr("content")?.trim()
            val coverItem = manifestById.values.firstOrNull { "cover-image" in it.properties.split(" ") }
                ?: coverIdFromMeta?.let { manifestById[it] }
                ?: manifestById.values.firstOrNull {
                    it.mediaType.startsWith("image/") && it.id.contains("cover", ignoreCase = true)
                }
            val coverBytes = coverItem?.let { item ->
                zip.getEntry(item.resolvedPath)?.let { entry ->
                    zip.getInputStream(entry).use { EncodingAndHash.readStreamBounded(it, maxBytes = 10 * 1024 * 1024) }
                }
            }
            val coverExt = coverItem?.resolvedPath?.substringAfterLast('.', "jpg")?.lowercase()

            // TOC titles map (resolvedPath -> label)
            val tocTitles = extractTocTitles(zip, opfDoc, manifestById, opfBaseDir)

            // Spine chapters
            val spineIds = opfDoc.select("spine > itemref").mapNotNull { ref ->
                val idref = ref.attr("idref").trim()
                idref.takeIf { it.isNotEmpty() }
            }

            val spineItems = spineIds.mapNotNull { manifestById[it] }
                .filter { it.mediaType.contains("html", ignoreCase = true) || it.resolvedPath.endsWith(".xhtml") || it.resolvedPath.endsWith(".html") }

            if (spineItems.isEmpty()) {
                throw DocumentParseException.EmptyDocument("EPUB contains no readable chapters.")
            }

            val chapters = mutableListOf<ParsedChapter>()
            var sampleText = StringBuilder()

            spineItems.forEachIndexed { idx, item ->
                val tocTitle = tocTitles[item.resolvedPath]
                // Eagerly parse first 2 spine items so initial reading & language detection work immediately,
                // and keep remaining chapters lazy-loadable via sourceRef!
                val shouldLoadNow = idx < 2 || spineItems.size <= 8
                if (shouldLoadNow) {
                    val paragraphs = loadChapterFromZip(zip, item.resolvedPath)
                    val chapterTitle = tocTitle
                        ?: paragraphs.firstOrNull {
                            it.kind == ParagraphKind.HEADING_1 || it.kind == ParagraphKind.HEADING_2
                        }?.text?.take(80)
                        ?: "Chapter ${idx + 1}"
                    if (sampleText.length < 2500) {
                        paragraphs.take(10).forEach { sampleText.append(' ').append(it.text) }
                    }
                    chapters += ParsedChapter(
                        index = idx,
                        title = chapterTitle,
                        sourceRef = item.resolvedPath,
                        paragraphs = paragraphs,
                        isLoaded = true
                    )
                } else {
                    chapters += ParsedChapter(
                        index = idx,
                        title = tocTitle ?: "Chapter ${idx + 1}",
                        sourceRef = item.resolvedPath,
                        paragraphs = emptyList(),
                        isLoaded = false
                    )
                }
            }

            val detectedLang = when {
                rawLang.startsWith("hi") -> "hi"
                sampleText.isNotEmpty() -> SentenceSplitter.detectLanguage(sampleText.toString())
                rawLang.startsWith("en") -> "en"
                else -> "en"
            }

            return ParsedDocument(
                id = EncodingAndHash.newId(),
                contentHash = hash,
                title = title,
                author = author,
                language = detectedLang,
                format = BookFormat.EPUB,
                coverBytes = coverBytes,
                coverExtension = coverExt,
                chapters = chapters,
                metadata = buildMap {
                    if (rawLang.isNotEmpty()) put("opf_language", rawLang)
                    put("spine_count", spineItems.size.toString())
                }
            )
        }
    }

    fun loadChapterParagraphs(file: File, sourceRef: String): List<ParsedParagraph> {
        if (!file.exists()) {
            throw DocumentParseException.CorruptedDocument("EPUB file missing: ${file.absolutePath}")
        }
        ZipFile(file).use { zip ->
            return loadChapterFromZip(zip, sourceRef)
        }
    }

    private fun loadChapterFromZip(zip: ZipFile, entryPath: String): List<ParsedParagraph> {
        val rawHtml = readEntryText(zip, entryPath) ?: return emptyList()
        val doc = Jsoup.parse(rawHtml)
        return HtmlDocumentParser.extractCleanParagraphs(doc, stripSiteChrome = false)
    }

    private fun extractTocTitles(
        zip: ZipFile,
        opfDoc: org.jsoup.nodes.Document,
        manifestById: Map<String, ManifestItem>,
        opfBaseDir: String
    ): Map<String, String> {
        val result = linkedMapOf<String, String>()

        // 1. EPUB 3 nav document
        val navItem = manifestById.values.firstOrNull { "nav" in it.properties.split(" ") }
        if (navItem != null) {
            val navHtml = readEntryText(zip, navItem.resolvedPath)
            if (navHtml != null) {
                val navDir = navItem.resolvedPath.substringBeforeLast('/', "")
                val navDoc = Jsoup.parse(navHtml)
                val navEl = navDoc.selectFirst("nav[epub|type=toc], nav[role=doc-toc], nav")
                navEl?.select("a[href]")?.forEach { link ->
                    val href = decodeHref(link.attr("href")).substringBefore('#')
                    val label = link.text().trim()
                    if (href.isNotEmpty() && label.isNotEmpty()) {
                        val resolved = resolveRelativePath(navDir, href)
                        result.putIfAbsent(resolved, label)
                    }
                }
            }
        }

        // 2. EPUB 2 NCX fallback
        if (result.isEmpty()) {
            val ncxId = opfDoc.selectFirst("spine")?.attr("toc")?.trim()
            val ncxItem = ncxId?.let { manifestById[it] }
                ?: manifestById.values.firstOrNull { it.mediaType == "application/x-dtbncx+xml" }
            if (ncxItem != null) {
                val ncxXml = readEntryText(zip, ncxItem.resolvedPath)
                if (ncxXml != null) {
                    val ncxDir = ncxItem.resolvedPath.substringBeforeLast('/', "")
                    val ncxDoc = Jsoup.parse(ncxXml, "", Parser.xmlParser())
                    ncxDoc.select("navPoint").forEach { point ->
                        val label = point.selectFirst("navLabel > text")?.text()?.trim().orEmpty()
                        val src = decodeHref(point.selectFirst("content")?.attr("src").orEmpty())
                            .substringBefore('#')
                        if (label.isNotEmpty() && src.isNotEmpty()) {
                            val resolved = resolveRelativePath(ncxDir, src)
                            result.putIfAbsent(resolved, label)
                        }
                    }
                }
            }
        }
        return result
    }

    private fun readEntryText(zip: ZipFile, path: String): String? {
        val entry = zip.getEntry(path) ?: zip.entries().asSequence().firstOrNull {
            it.name.equals(path, ignoreCase = true)
        } ?: return null
        return zip.getInputStream(entry).use { input ->
            val bytes = EncodingAndHash.readStreamBounded(input)
            EncodingAndHash.decodeSmart(bytes).first
        }
    }

    private fun decodeHref(href: String): String {
        return runCatching { URLDecoder.decode(href, Charsets.UTF_8.name()) }.getOrDefault(href)
    }

    private fun resolveRelativePath(baseDir: String, relative: String): String {
        val clean = relative.removePrefix("./")
        val combined = if (baseDir.isBlank()) clean else "$baseDir/$clean"
        val parts = ArrayDeque<String>()
        for (segment in combined.split('/')) {
            when (segment) {
                "", "." -> {}
                ".." -> if (parts.isNotEmpty()) parts.removeLast()
                else -> parts.addLast(segment)
            }
        }
        return parts.joinToString("/")
    }

    private data class ManifestItem(
        val id: String,
        val resolvedPath: String,
        val mediaType: String,
        val properties: String
    )
}
