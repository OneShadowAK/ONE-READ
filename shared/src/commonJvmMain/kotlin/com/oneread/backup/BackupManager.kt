package com.oneread.backup

import com.oneread.database.BookCollectionLink
import com.oneread.database.BookFormat
import com.oneread.database.BookRecord
import com.oneread.database.BookVoicePreferenceRecord
import com.oneread.database.BookmarkRecord
import com.oneread.database.ChapterRecord
import com.oneread.database.CollectionRecord
import com.oneread.database.EditorChapterRecord
import com.oneread.database.EditorDocumentRecord
import com.oneread.database.ModelInstallStatus
import com.oneread.database.ModelRegistryRecord
import com.oneread.database.NoteRecord
import com.oneread.database.OneReadRepository
import com.oneread.database.PronunciationDictionaryRecord
import com.oneread.database.PronunciationEntryRecord
import com.oneread.database.ReadingProgressRecord
import com.oneread.database.ReadingSettingsRecord
import com.oneread.database.RepeatConfigurationRecord
import com.oneread.database.SleepTimerConfigurationRecord
import com.oneread.database.SpeechSettingsRecord
import com.oneread.database.StoragePaths
import com.oneread.database.TextDraftRecord
import com.oneread.database.VoiceConfigurationRecord
import com.oneread.database.VoiceFavoriteRecord
import com.oneread.database.VoiceProfileRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@Serializable
data class BackupBookEntry(
    val book: BookRecord,
    val originalFileName: String?,
    val embeddedDocumentEntry: String? = null,
    val embeddedCoverEntry: String? = null
)

@Serializable
data class BackupManifest(
    val version: Int = CURRENT_BACKUP_VERSION,
    val appVersion: String = "1.0.0",
    val exportedAt: Long,
    val sourcePlatform: String,
    val includesDocuments: Boolean,
    val includesModels: Boolean,
    val books: List<BackupBookEntry>,
    val chapters: List<ChapterRecord>,
    val progress: List<ReadingProgressRecord>,
    val bookmarks: List<BookmarkRecord>,
    val notes: List<NoteRecord>,
    val collections: List<CollectionRecord>,
    val bookCollections: List<BookCollectionLink>,
    val voiceProfiles: List<VoiceProfileRecord>,
    val settings: ReadingSettingsRecord,
    val modelRegistryMetadata: List<ModelRegistryRecord>,
    val speechSettings: SpeechSettingsRecord? = null,
    val repeatConfiguration: RepeatConfigurationRecord? = null,
    val sleepTimerConfiguration: SleepTimerConfigurationRecord? = null,
    val voiceConfigurations: List<VoiceConfigurationRecord> = emptyList(),
    val voiceFavorites: List<VoiceFavoriteRecord> = emptyList(),
    val bookVoicePreferences: List<BookVoicePreferenceRecord> = emptyList(),
    val pronunciationDictionaries: List<PronunciationDictionaryRecord> = emptyList(),
    val pronunciationEntries: List<PronunciationEntryRecord> = emptyList(),
    val editorDocuments: List<EditorDocumentRecord> = emptyList(),
    val editorChapters: List<EditorChapterRecord> = emptyList(),
    val textDrafts: List<TextDraftRecord> = emptyList()
) {
    companion object {
        const val CURRENT_BACKUP_VERSION = 3
    }
}

data class BackupPreview(
    val archivePath: String,
    val manifest: BackupManifest,
    val newBooks: List<BackupBookEntry>,
    val duplicateBooks: List<BackupBookEntry>,
    val booksNeedingOriginalFile: List<BackupBookEntry>
)

data class BackupRestoreSummary(
    val restoredBooksCount: Int,
    val updatedDuplicatesCount: Int,
    val restoredBookmarksCount: Int,
    val restoredNotesCount: Int,
    val restoredCollectionsCount: Int,
    val booksNeedingOriginalFile: List<String>
)

class BackupManager(
    private val repository: OneReadRepository,
    private val storagePaths: StoragePaths
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun exportBackup(
        destinationPath: String,
        includeDocuments: Boolean,
        includeModels: Boolean,
        sourcePlatform: String
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            storagePaths.ensureDirectories()
            val outFile = File(destinationPath)
            outFile.parentFile?.mkdirs()
            val tmpFile = File(outFile.parentFile, "${outFile.name}.tmp")

            val books = repository.getAllBooks()
            val allChapters = books.flatMap { repository.getChaptersForBook(it.id) }
            val progress = repository.getAllProgress()
            val bookmarks = repository.getAllBookmarks()
            val notes = repository.getAllNotes()
            val collections = repository.getAllCollections()
            val bookCollections = repository.getAllBookCollections()
            val voiceProfiles = repository.getVoiceProfiles()
            val settings = repository.getSettings()
            val models = repository.getAllModels()
            val bookVoicePrefs = books.mapNotNull { repository.getBookVoicePreference(it.id) }

            val bookEntries = mutableListOf<BackupBookEntry>()
            val filesToEmbed = mutableListOf<Pair<String, File>>()

            for (book in books) {
                // Never store raw host absolute paths as the only identifier
                val docFile = book.localCopyPath?.let(::File)?.takeIf { it.exists() && it.isFile }
                    ?: book.sourceUri?.let(::File)?.takeIf { it.exists() && it.isFile }
                val coverFile = book.coverPath?.let(::File)?.takeIf { it.exists() && it.isFile }

                val origName = docFile?.name ?: "${book.title.take(40)}.${book.format.name.lowercase()}"
                var docEntryName: String? = null
                var coverEntryName: String? = null

                if (includeDocuments && docFile != null) {
                    val safeExt = docFile.extension.ifBlank { book.format.name.lowercase() }
                    docEntryName = "documents/${book.id}.$safeExt"
                    filesToEmbed += docEntryName to docFile
                }
                if (coverFile != null) {
                    val safeExt = coverFile.extension.ifBlank { "jpg" }
                    coverEntryName = "covers/${book.id}.$safeExt"
                    filesToEmbed += coverEntryName to coverFile
                }

                // Sanitize platform-specific paths inside portable manifest
                val sanitizedBook = book.copy(
                    sourceUri = null,
                    localCopyPath = null,
                    coverPath = null
                )
                bookEntries += BackupBookEntry(
                    book = sanitizedBook,
                    originalFileName = origName,
                    embeddedDocumentEntry = docEntryName,
                    embeddedCoverEntry = coverEntryName
                )
            }

            val sanitizedModels = models.map { m ->
                m.copy(installDir = null)
            }

            val manifest = BackupManifest(
                version = BackupManifest.CURRENT_BACKUP_VERSION,
                exportedAt = System.currentTimeMillis(),
                sourcePlatform = sourcePlatform,
                includesDocuments = includeDocuments,
                includesModels = includeModels,
                books = bookEntries,
                chapters = allChapters,
                progress = progress,
                bookmarks = bookmarks,
                notes = notes,
                collections = collections,
                bookCollections = bookCollections,
                voiceProfiles = voiceProfiles,
                settings = settings.copy(customModelDir = null, customFontPath = null),
                modelRegistryMetadata = sanitizedModels,
                speechSettings = repository.getSpeechSettings().copy(preferredOutputDevice = null),
                repeatConfiguration = repository.getRepeatConfiguration(),
                sleepTimerConfiguration = repository.getSleepTimerConfiguration(),
                voiceConfigurations = repository.getAllVoiceConfigurations(),
                voiceFavorites = repository.getAllVoiceFavorites(),
                bookVoicePreferences = bookVoicePrefs,
                pronunciationDictionaries = repository.getAllPronunciationDictionaries(),
                pronunciationEntries = repository.getAllPronunciationEntries(),
                editorDocuments = repository.getAllEditorDocuments(),
                editorChapters = repository.getAllEditorChapters(),
                textDrafts = repository.getAllTextDrafts()
            )

            ZipOutputStream(FileOutputStream(tmpFile).buffered()).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write(json.encodeToString(manifest).toByteArray(Charsets.UTF_8))
                zos.closeEntry()

                for ((entryName, file) in filesToEmbed) {
                    zos.putNextEntry(ZipEntry(entryName))
                    file.inputStream().buffered().use { it.copyTo(zos, 32 * 1024) }
                    zos.closeEntry()
                }

                if (includeModels) {
                    for (m in models) {
                        val dir = m.installDir?.let(::File)?.takeIf { it.exists() && it.isDirectory } ?: continue
                        dir.walkTopDown().filter { it.isFile }.forEach { modelFile ->
                            val rel = modelFile.relativeTo(dir).invariantSeparatorsPath
                            zos.putNextEntry(ZipEntry("models/${m.id}/$rel"))
                            modelFile.inputStream().buffered().use { it.copyTo(zos, 32 * 1024) }
                            zos.closeEntry()
                        }
                    }
                }
            }

            if (outFile.exists()) outFile.delete()
            tmpFile.renameTo(outFile)
            outFile
        }
    }

    suspend fun inspectBackup(archivePath: String): Result<BackupPreview> = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(archivePath)
            require(file.exists() && file.isFile) { "Backup file not found: $archivePath" }

            val manifest = ZipFile(file).use { zip ->
                val manifestEntry = zip.getEntry("manifest.json")
                    ?: throw IllegalArgumentException("Invalid .orbackup archive: missing manifest.json")
                val raw = zip.getInputStream(manifestEntry).bufferedReader(Charsets.UTF_8).readText()
                json.decodeFromString<BackupManifest>(raw)
            }

            require(manifest.version <= BackupManifest.CURRENT_BACKUP_VERSION) {
                "Backup version ${manifest.version} is newer than this app supports (${BackupManifest.CURRENT_BACKUP_VERSION})."
            }

            val existingByHash = repository.getAllBooks().associateBy { it.contentHash }
            val newBooks = mutableListOf<BackupBookEntry>()
            val dupBooks = mutableListOf<BackupBookEntry>()
            val needingSource = mutableListOf<BackupBookEntry>()

            for (entry in manifest.books) {
                val existing = existingByHash[entry.book.contentHash]
                if (existing != null) {
                    dupBooks += entry
                } else {
                    newBooks += entry
                    val hasLocalDoc = entry.embeddedDocumentEntry != null
                    if (!hasLocalDoc && entry.book.format != BookFormat.CLIPBOARD) {
                        needingSource += entry
                    }
                }
            }

            BackupPreview(
                archivePath = archivePath,
                manifest = manifest,
                newBooks = newBooks,
                duplicateBooks = dupBooks,
                booksNeedingOriginalFile = needingSource
            )
        }
    }

    suspend fun restoreBackup(
        archivePath: String,
        restoreSettings: Boolean = true,
        restoreVoiceProfiles: Boolean = true,
        overwriteDuplicateProgress: Boolean = true
    ): Result<BackupRestoreSummary> = withContext(Dispatchers.IO) {
        runCatching {
            storagePaths.ensureDirectories()
            val preview = inspectBackup(archivePath).getOrThrow()
            val manifest = preview.manifest
            val existingByHash = repository.getAllBooks().associateBy { it.contentHash }

            val bookIdRemap = mutableMapOf<String, String>()
            val missingTitles = mutableListOf<String>()
            var restoredCount = 0
            var dupCount = 0

            ZipFile(File(archivePath)).use { zip ->
                for (entry in manifest.books) {
                    val b = entry.book
                    val existing = existingByHash[b.contentHash]
                    if (existing != null) {
                        bookIdRemap[b.id] = existing.id
                        dupCount++
                        if (entry.embeddedDocumentEntry != null &&
                            (existing.localCopyPath == null || !File(existing.localCopyPath!!).exists())
                        ) {
                            val ext = entry.embeddedDocumentEntry.substringAfterLast('.', b.format.name.lowercase())
                            val destDoc = File(storagePaths.booksDir, "${existing.id}.$ext")
                            extractZipEntrySafe(zip, entry.embeddedDocumentEntry, destDoc)
                            repository.updateBookSourcePaths(
                                bookId = existing.id,
                                sourceUri = existing.sourceUri,
                                localCopyPath = destDoc.absolutePath,
                                isMissingSource = false
                            )
                        }
                        continue
                    }

                    val targetBookId = b.id
                    bookIdRemap[b.id] = targetBookId

                    var restoredDocPath: String? = null
                    var missingSource = false
                    if (entry.embeddedDocumentEntry != null) {
                        val ext = entry.embeddedDocumentEntry.substringAfterLast('.', b.format.name.lowercase())
                        val destDoc = File(storagePaths.booksDir, "$targetBookId.$ext")
                        if (extractZipEntrySafe(zip, entry.embeddedDocumentEntry, destDoc)) {
                            restoredDocPath = destDoc.absolutePath
                        } else {
                            missingSource = true
                        }
                    } else if (b.format != BookFormat.CLIPBOARD) {
                        missingSource = true
                    }

                    var restoredCoverPath: String? = null
                    if (entry.embeddedCoverEntry != null) {
                        val ext = entry.embeddedCoverEntry.substringAfterLast('.', "jpg")
                        val destCover = File(storagePaths.coversDir, "$targetBookId.$ext")
                        if (extractZipEntrySafe(zip, entry.embeddedCoverEntry, destCover)) {
                            restoredCoverPath = destCover.absolutePath
                        }
                    }

                    val restoredBook = b.copy(
                        localCopyPath = restoredDocPath,
                        coverPath = restoredCoverPath,
                        isMissingSource = missingSource
                    )
                    val bookChapters = manifest.chapters
                        .filter { it.bookId == b.id }
                        .map { it.copy(isLoaded = false) }
                    repository.saveBookWithChapters(restoredBook, bookChapters, emptyMap())
                    restoredCount++

                    if (missingSource) {
                        missingTitles += "${b.title} (${entry.originalFileName ?: b.format.name})"
                    }
                }

                // Restore models if bundled inside backup
                if (manifest.includesModels) {
                    val settings = repository.getSettings()
                    val modelsDir = settings.customModelDir?.takeIf { it.isNotBlank() } ?: storagePaths.defaultModelsDir
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val ze = entries.nextElement()
                        if (ze.name.startsWith("models/") && !ze.isDirectory) {
                            val rel = ze.name.removePrefix("models/")
                            val out = File(modelsDir, rel)
                            val canonicalRoot = File(modelsDir).canonicalPath
                            if (out.canonicalPath.startsWith(canonicalRoot + File.separator)) {
                                out.parentFile?.mkdirs()
                                zip.getInputStream(ze).use { inp ->
                                    out.outputStream().use { outS -> inp.copyTo(outS) }
                                }
                            }
                        }
                    }
                }
            }

            // Restore collections
            manifest.collections.forEach { repository.saveCollection(it) }
            manifest.bookCollections.forEach { link ->
                val mappedBookId = bookIdRemap[link.bookId] ?: return@forEach
                repository.addBookToCollection(mappedBookId, link.collectionId, link.addedAt)
            }

            // Restore reading progress
            manifest.progress.forEach { p ->
                val mappedBookId = bookIdRemap[p.bookId] ?: return@forEach
                val existingProg = repository.getProgressForBook(mappedBookId)
                if (existingProg == null || overwriteDuplicateProgress || p.updatedAt > existingProg.updatedAt) {
                    repository.saveProgress(p.copy(bookId = mappedBookId))
                }
            }

            // Restore bookmarks & notes
            manifest.bookmarks.forEach { bm ->
                val mappedBookId = bookIdRemap[bm.bookId] ?: return@forEach
                repository.saveBookmark(bm.copy(bookId = mappedBookId))
            }
            manifest.notes.forEach { note ->
                val mappedBookId = bookIdRemap[note.bookId] ?: return@forEach
                repository.saveNote(note.copy(bookId = mappedBookId))
            }

            if (restoreVoiceProfiles) {
                manifest.voiceProfiles.forEach { repository.saveVoiceProfile(it) }
                manifest.voiceConfigurations.forEach { repository.saveVoiceConfiguration(it) }
                manifest.voiceFavorites.forEach { repository.saveVoiceFavorite(it) }
                manifest.bookVoicePreferences.forEach { pref ->
                    val mappedBookId = bookIdRemap[pref.bookId] ?: pref.bookId
                    repository.saveBookVoicePreference(pref.copy(bookId = mappedBookId))
                }
            }
            if (restoreSettings) {
                val curSettings = repository.getSettings()
                repository.saveSettings(
                    manifest.settings.copy(
                        customModelDir = curSettings.customModelDir,
                        customFontPath = curSettings.customFontPath,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                manifest.speechSettings?.let { ss ->
                    repository.saveSpeechSettings(
                        ss.copy(
                            preferredOutputDevice = repository.getSpeechSettings().preferredOutputDevice,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
                manifest.repeatConfiguration?.let { repository.saveRepeatConfiguration(it) }
                manifest.sleepTimerConfiguration?.let { repository.saveSleepTimerConfiguration(it) }
            }

            // Restore pronunciation dictionaries & entries
            manifest.pronunciationDictionaries.forEach { repository.savePronunciationDictionary(it) }
            manifest.pronunciationEntries.forEach { entry ->
                val remappedBookId = entry.bookId?.let { bookIdRemap[it] ?: it }
                repository.savePronunciationEntry(entry.copy(bookId = remappedBookId))
            }

            // Restore editor documents, chapters & drafts
            val chaptersByDoc = manifest.editorChapters.groupBy { it.documentId }
            manifest.editorDocuments.forEach { ed ->
                val remappedBookId = ed.libraryBookId?.let { bookIdRemap[it] ?: it }
                repository.saveEditorDocumentWithChapters(
                    ed.copy(libraryBookId = remappedBookId),
                    chaptersByDoc[ed.id].orEmpty()
                )
            }
            manifest.textDrafts.forEach { repository.saveTextDraft(it) }

            BackupRestoreSummary(
                restoredBooksCount = restoredCount,
                updatedDuplicatesCount = dupCount,
                restoredBookmarksCount = manifest.bookmarks.size,
                restoredNotesCount = manifest.notes.size,
                restoredCollectionsCount = manifest.collections.size,
                booksNeedingOriginalFile = missingTitles
            )
        }
    }

    private fun extractZipEntrySafe(zip: ZipFile, entryName: String, destFile: File): Boolean {
        val entry = zip.getEntry(entryName) ?: return false
        destFile.parentFile?.mkdirs()
        zip.getInputStream(entry).use { inp ->
            destFile.outputStream().buffered().use { out ->
                inp.copyTo(out, 32 * 1024)
            }
        }
        return destFile.exists() && destFile.length() > 0L
    }
}
