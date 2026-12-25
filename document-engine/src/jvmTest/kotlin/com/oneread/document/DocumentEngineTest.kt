package com.oneread.document

import com.oneread.database.BookFormat
import com.oneread.database.ParagraphKind
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentEngineTest {

    private val engine = UnifiedDocumentEngine()

    @Test
    fun `sentence splitter handles English abbreviations and Hindi danda`() {
        val en = "Dr. Smith went to the U.S. yesterday. He read 3.14 pages! Did he finish?"
        val enSentences = SentenceSplitter.split(en, "en")
        assertEquals(3, enSentences.size)
        assertEquals("Dr. Smith went to the U.S. yesterday.", enSentences[0].text)
        assertEquals("He read 3.14 pages!", enSentences[1].text)
        assertEquals("Did he finish?", enSentences[2].text)

        val hi = "नमस्ते दुनिया। यह एक परीक्षण है! क्या आप सुन रहे हैं?"
        val hiSentences = SentenceSplitter.split(hi, "hi")
        assertEquals(3, hiSentences.size)
        assertEquals("hi", hiSentences[0].detectedLanguage)
        assertEquals("नमस्ते दुनिया।", hiSentences[0].text)
    }

    @Test
    fun `parses UTF-8 TXT and Windows-1252 fallback cleanly`() = runBlocking {
        val tempDir = createTempDirCompat("txt-test")
        try {
            val txtFile = File(tempDir, "story.txt")
            txtFile.writeText(
                "Chapter 1: Morning\n\nThe sun rose over the valley.\n\nChapter 2: Noon\n\nEverything was bright.",
                Charsets.UTF_8
            )
            val parsed = engine.parseFile(txtFile.absolutePath, BookFormat.TXT)
            assertEquals(2, parsed.chapters.size)
            assertEquals("Chapter 1: Morning", parsed.chapters[0].title)
            assertEquals("Chapter 2: Noon", parsed.chapters[1].title)

            // Malformed UTF-8 bytes (0x93 smart quote in cp1252)
            val latinFile = File(tempDir, "cp1252.txt")
            latinFile.writeBytes(byteArrayOf(0x93.toByte()) + "Hello world".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(0x94.toByte()))
            val fallbackDoc = engine.parseFile(latinFile.absolutePath, BookFormat.TXT)
            assertTrue(fallbackDoc.warnings.isNotEmpty())
            assertTrue(fallbackDoc.chapters.first().paragraphs.first().text.contains("Hello world"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `parses Markdown headings lists quotes and code`() = runBlocking {
        val tempDir = createTempDirCompat("md-test")
        try {
            val mdFile = File(tempDir, "guide.md")
            mdFile.writeText(
                """
                # Welcome to ONE READ

                A calm reading experience.

                ## Features
                - Offline reading
                - Neural voice playback

                > Read Your Way. Listen Naturally.
                """.trimIndent()
            )
            val doc = engine.parseFile(mdFile.absolutePath, BookFormat.MD)
            assertEquals("Welcome to ONE READ", doc.title)
            assertEquals(2, doc.chapters.size)
            assertTrue(doc.chapters[1].paragraphs.any { it.kind == ParagraphKind.LIST_ITEM })
            assertTrue(doc.chapters[1].paragraphs.any { it.kind == ParagraphKind.QUOTE })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `parses HTML and removes scripts nav and ads`() = runBlocking {
        val tempDir = createTempDirCompat("html-test")
        try {
            val htmlFile = File(tempDir, "article.html")
            htmlFile.writeText(
                """
                <html>
                  <head>
                    <title>Clean Article</title>
                    <meta name="author" content="A. Writer"/>
                    <style>.x { color: red; }</style>
                    <script>alert('bad');</script>
                  </head>
                  <body>
                    <nav>Home | About</nav>
                    <div class="ads">Buy now!</div>
                    <main>
                      <h1>Deep Focus</h1>
                      <p>Reading without distractions improves comprehension.</p>
                    </main>
                  </body>
                </html>
                """.trimIndent()
            )
            val doc = engine.parseFile(htmlFile.absolutePath, BookFormat.HTML)
            assertEquals("Clean Article", doc.title)
            assertEquals("A. Writer", doc.author)
            val joined = doc.chapters.first().paragraphs.joinToString("\n") { it.text }
            assertTrue(joined.contains("Reading without distractions"))
            assertTrue(!joined.contains("alert"))
            assertTrue(!joined.contains("Buy now"))
            assertTrue(!joined.contains("Home | About"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `parses EPUB metadata cover TOC and chapters`() = runBlocking {
        val tempDir = createTempDirCompat("epub-test")
        try {
            val epubFile = File(tempDir, "sample.epub")
            ZipOutputStream(epubFile.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("META-INF/container.xml"))
                zos.write(
                    """
                    <?xml version="1.0"?>
                    <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                      <rootfiles>
                        <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                      </rootfiles>
                    </container>
                    """.trimIndent().toByteArray()
                )
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("OEBPS/content.opf"))
                zos.write(
                    """
                    <?xml version="1.0" encoding="utf-8"?>
                    <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                      <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                        <dc:title>Sample EPUB Book</dc:title>
                        <dc:creator>Test Author</dc:creator>
                        <dc:language>en</dc:language>
                      </metadata>
                      <manifest>
                        <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                        <item id="cover" href="cover.png" media-type="image/png" properties="cover-image"/>
                        <item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                        <item id="ch2" href="ch2.xhtml" media-type="application/xhtml+xml"/>
                      </manifest>
                      <spine>
                        <itemref idref="ch1"/>
                        <itemref idref="ch2"/>
                      </spine>
                    </package>
                    """.trimIndent().toByteArray()
                )
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("OEBPS/nav.xhtml"))
                zos.write(
                    """
                    <html xmlns="http://www.w3.org/1999/xhtml">
                      <body>
                        <nav role="doc-toc">
                          <ol>
                            <li><a href="ch1.xhtml">The Beginning</a></li>
                            <li><a href="ch2.xhtml">The Journey</a></li>
                          </ol>
                        </nav>
                      </body>
                    </html>
                    """.trimIndent().toByteArray()
                )
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("OEBPS/cover.png"))
                zos.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("OEBPS/ch1.xhtml"))
                zos.write("<html><body><h1>The Beginning</h1><p>First chapter paragraph.</p></body></html>".toByteArray())
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("OEBPS/ch2.xhtml"))
                zos.write("<html><body><h1>The Journey</h1><p>Second chapter paragraph.</p></body></html>".toByteArray())
                zos.closeEntry()
            }

            val doc = engine.parseFile(epubFile.absolutePath, BookFormat.EPUB)
            assertEquals("Sample EPUB Book", doc.title)
            assertEquals("Test Author", doc.author)
            assertNotNull(doc.coverBytes)
            assertEquals(2, doc.chapters.size)
            assertEquals("The Beginning", doc.chapters[0].title)
            assertEquals("The Journey", doc.chapters[1].title)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `parses DOCX headings lists and metadata`() = runBlocking {
        val tempDir = createTempDirCompat("docx-test")
        try {
            val docxFile = File(tempDir, "sample.docx")
            ZipOutputStream(docxFile.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("docProps/core.xml"))
                zos.write(
                    """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties"
                                       xmlns:dc="http://purl.org/dc/elements/1.1/">
                      <dc:title>DOCX Spec</dc:title>
                      <dc:creator>Doc Author</dc:creator>
                    </cp:coreProperties>
                    """.trimIndent().toByteArray()
                )
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("word/document.xml"))
                zos.write(
                    """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                      <w:body>
                        <w:p>
                          <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
                          <w:r><w:t>Introduction</w:t></w:r>
                        </w:p>
                        <w:p>
                          <w:r><w:t>This is a clean DOCX paragraph.</w:t></w:r>
                        </w:p>
                      </w:body>
                    </w:document>
                    """.trimIndent().toByteArray()
                )
                zos.closeEntry()
            }

            val doc = engine.parseFile(docxFile.absolutePath, BookFormat.DOCX)
            assertEquals("DOCX Spec", doc.title)
            assertEquals("Doc Author", doc.author)
            assertEquals("Introduction", doc.chapters.first().title)
            assertTrue(doc.chapters.first().paragraphs.any { it.text.contains("clean DOCX paragraph") })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `parses text PDF and rejects scanned PDF without text layer`() = runBlocking {
        val tempDir = createTempDirCompat("pdf-test")
        try {
            val textPdf = File(tempDir, "book.pdf")
            PDDocument().use { pdf ->
                val page = PDPage()
                pdf.addPage(page)
                PDPageContentStream(pdf, page).use { cs ->
                    cs.beginText()
                    cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
                    cs.newLineAtOffset(50f, 700f)
                    cs.showText("ONE READ PDF extraction test paragraph.")
                    cs.endText()
                }
                pdf.save(textPdf)
            }

            val parsed = engine.parseFile(textPdf.absolutePath, BookFormat.PDF)
            assertEquals(1, parsed.chapters.size)
            assertTrue(parsed.chapters[0].paragraphs.any { it.text.contains("ONE READ PDF extraction") })
            assertEquals(1, parsed.chapters[0].paragraphs.first().pageNumber)

            // Blank/image-only PDF without text layer
            val scannedPdf = File(tempDir, "scanned.pdf")
            PDDocument().use { pdf ->
                pdf.addPage(PDPage())
                pdf.save(scannedPdf)
            }

            try {
                engine.parseFile(scannedPdf.absolutePath, BookFormat.PDF)
                fail("Expected ScannedPdfNoTextLayer exception")
            } catch (e: DocumentParseException.ScannedPdfNoTextLayer) {
                assertTrue(e.message!!.contains("OCR", ignoreCase = true))
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun createTempDirCompat(prefix: String): File {
        return java.nio.file.Files.createTempDirectory(prefix).toFile()
    }
}
