package com.oneread.models

import com.oneread.database.ModelInstallStatus
import com.oneread.database.ModelRegistryRecord
import com.oneread.database.OneReadRepository
import com.oneread.database.StoragePaths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

data class DownloadProgress(
    val modelId: String,
    val status: ModelInstallStatus,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val stageDetail: String? = null,
    val missingDependencies: List<String> = emptyList(),
    val errorMessage: String? = null
) {
    val fraction: Float
        get() = if (totalBytes <= 0L) 0f else (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
}

/**
 * Atomic, multi-dependency model installer with explicit state machine:
 * QUEUED -> DOWNLOADING -> VERIFYING -> EXTRACTING -> INSTALLING -> READY
 *
 * Supports HTTP Range resume, SHA-256 verification, separate dependency downloads
 * (such as Matcha's vocos-22khz-univ.onnx), targeted retry of missing dependencies only,
 * configurable download concurrency, and atomic directory promotion.
 */
class ModelDownloadManager(
    private val repository: OneReadRepository,
    private val storagePaths: StoragePaths,
    private val specResolver: (String) -> CatalogModelSpec? = VerifiedModelCatalog::findSpec
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeConnections = ConcurrentHashMap<String, HttpURLConnection>()
    private val modelFileMutexes = ConcurrentHashMap<String, Mutex>()
    private val pausedFlags = ConcurrentHashMap<String, Boolean>()
    private val cancelledFlags = ConcurrentHashMap<String, Boolean>()
    private val schedulerMutex = Mutex()
    private val queuedOrder = ArrayDeque<String>()

    var onModelFilesChanged: ((String) -> Unit)? = null
    var onDownloadError: ((String, Throwable) -> Unit)? = null

    private fun fileLockFor(modelId: String): Mutex =
        modelFileMutexes.computeIfAbsent(modelId) { Mutex() }

    fun isModelBusy(modelId: String): Boolean {
        if (activeJobs[modelId]?.isActive == true) return true
        val st = _progress.value[modelId]?.status
        return st == ModelInstallStatus.QUEUED ||
            st == ModelInstallStatus.DOWNLOADING ||
            st == ModelInstallStatus.VERIFYING ||
            st == ModelInstallStatus.EXTRACTING ||
            st == ModelInstallStatus.INSTALLING
    }

    private val _progress = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val progress: StateFlow<Map<String, DownloadProgress>> = _progress.asStateFlow()

    suspend fun syncCatalogAndVerifyInstalled() {
        storagePaths.ensureDirectories()
        val settings = repository.getSettings()
        val modelsRoot = resolveModelsRoot(settings.customModelDir)

        // Ensure default narrator profiles exist
        VerifiedModelCatalog.defaultNarratorProfiles.forEach { defaultProfile ->
            if (repository.getVoiceProfile(defaultProfile.id) == null) {
                repository.saveVoiceProfile(defaultProfile)
            }
        }

        val existingById = repository.getAllModels().associateBy { it.id }
        VerifiedModelCatalog.models.forEach { spec ->
            val current = existingById[spec.id]
            val candidate = (current ?: spec.toRegistryRecord()).copy(
                name = spec.name,
                engineType = spec.engineType,
                language = spec.language,
                gender = spec.gender,
                speakerName = spec.speakerName,
                speakerId = spec.speakerId,
                sizeBytes = spec.totalDownloadBytes,
                sha256 = spec.sha256,
                downloadUrl = spec.downloadUrl,
                licenseId = spec.licenseId,
                licenseUrl = spec.licenseUrl
            )
            val verification = ModelFileInspector.inspectInstalledModel(candidate, modelsRoot)
            val resolvedStatus = when {
                verification.isValid -> ModelInstallStatus.READY
                current?.installStatus == ModelInstallStatus.ERROR && !current.errorMessage.isNullOrBlank() ->
                    ModelInstallStatus.ERROR
                current?.installStatus in setOf(ModelInstallStatus.PAUSED, ModelInstallStatus.INCOMPLETE) ->
                    verification.status
                verification.status == ModelInstallStatus.INCOMPLETE -> ModelInstallStatus.INCOMPLETE
                verification.status == ModelInstallStatus.PAUSED -> ModelInstallStatus.PAUSED
                else -> ModelInstallStatus.NOT_INSTALLED
            }
            val missingCSV = verification.missingFiles.takeIf { it.isNotEmpty() }?.joinToString(", ")
            val resolvedDownloadedBytes = if (verification.isValid) {
                spec.totalDownloadBytes
            } else {
                val partLen = ModelFileInspector.partialArchiveFile(spec.id, modelsRoot)
                    .takeIf { it.exists() }?.length() ?: 0L
                maxOf(candidate.downloadedBytes, partLen).coerceAtMost(spec.totalDownloadBytes)
            }
            repository.upsertModel(
                candidate.copy(
                    installStatus = resolvedStatus,
                    downloadedBytes = resolvedDownloadedBytes,
                    installDir = if (verification.isValid || File(modelsRoot, spec.id).exists()) {
                        candidate.installDir ?: File(modelsRoot, spec.id).absolutePath
                    } else null,
                    verifiedAt = if (verification.isValid) (current?.verifiedAt ?: System.currentTimeMillis()) else null,
                    errorMessage = if (verification.isValid) null else if (resolvedStatus == ModelInstallStatus.ERROR) candidate.errorMessage else null,
                    missingDependencies = if (verification.isValid) null else missingCSV,
                    activeStageDetail = if (verification.isValid) "Ready" else verification.message
                )
            )
        }
    }

    fun startOrResumeDownload(modelId: String) {
        scope.launch {
            enqueueInternal(modelId, repairMissingOnly = false)
        }
    }

    fun repairMissingDependencies(modelId: String) {
        scope.launch {
            enqueueInternal(modelId, repairMissingOnly = true)
        }
    }

    private suspend fun enqueueInternal(modelId: String, repairMissingOnly: Boolean) {
        val spec = specResolver(modelId) ?: return
        val model = repository.getModelById(modelId) ?: spec.toRegistryRecord().also {
            repository.upsertModel(it)
        }

        schedulerMutex.withLock {
            if (activeJobs[modelId]?.isActive == true || queuedOrder.contains(modelId)) {
                return
            }
            pausedFlags[modelId] = false
            cancelledFlags[modelId] = false
            queuedOrder.addLast(modelId)
        }

        val currentStatus = ModelInstallStatus.QUEUED
        val existingBytes = model.downloadedBytes.coerceAtLeast(0L)
        repository.updateModelStatus(
            modelId = modelId,
            status = currentStatus,
            downloadedBytes = existingBytes,
            installDir = model.installDir,
            errorMessage = null,
            verifiedAt = null,
            missingDependencies = model.missingDependencies,
            activeStageDetail = if (repairMissingOnly) "Queued for missing dependency repair" else "Queued for download"
        )
        emitProgress(
            modelId = modelId,
            status = currentStatus,
            downloadedBytes = existingBytes,
            totalBytes = spec.totalDownloadBytes,
            stageDetail = if (repairMissingOnly) "Queued to repair missing dependencies" else "Queued (${activeJobs.size} active)"
        )

        dispatchQueue()
    }

    private suspend fun dispatchQueue() {
        val maxConcurrency = runCatching {
            repository.getSettings().modelDownloadConcurrency.coerceIn(1, 3)
        }.getOrDefault(1)

        schedulerMutex.withLock {
            // Clean finished handles first
            activeJobs.entries.removeIf { !it.value.isActive }
            while (activeJobs.size < maxConcurrency && queuedOrder.isNotEmpty()) {
                val nextId = queuedOrder.removeFirst()
                if (pausedFlags[nextId] == true || cancelledFlags[nextId] == true) continue
                val job = scope.launch {
                    try {
                        executeInstallPipeline(nextId)
                    } finally {
                        activeJobs.remove(nextId)
                        dispatchQueue()
                    }
                }
                activeJobs[nextId] = job
            }
        }
    }

    fun pauseDownload(modelId: String) {
        pausedFlags[modelId] = true
        scope.launch {
            val runningJob = schedulerMutex.withLock {
                queuedOrder.remove(modelId)
                activeJobs[modelId]
            }
            activeConnections.remove(modelId)?.let { runCatching { it.disconnect() } }
            runningJob?.cancel()
            withTimeoutOrNull(4_000L) { runningJob?.join() }
            fileLockFor(modelId).withLock {
                activeJobs.remove(modelId)
                val existing = repository.getModelById(modelId)
                if (existing != null) {
                    val settings = repository.getSettings()
                    val modelsRoot = resolveModelsRoot(settings.customModelDir)
                    val partLen = ModelFileInspector.partialArchiveFile(modelId, modelsRoot).let {
                        if (it.exists()) it.length() else existing.downloadedBytes
                    }
                    repository.updateModelStatus(
                        modelId = modelId,
                        status = ModelInstallStatus.PAUSED,
                        downloadedBytes = partLen,
                        installDir = existing.installDir,
                        errorMessage = null,
                        verifiedAt = null,
                        missingDependencies = existing.missingDependencies,
                        activeStageDetail = "Paused at ${partLen / (1024 * 1024)} MB"
                    )
                    emitProgress(
                        modelId = modelId,
                        status = ModelInstallStatus.PAUSED,
                        downloadedBytes = partLen,
                        totalBytes = existing.sizeBytes,
                        stageDetail = "Download paused"
                    )
                }
            }
            dispatchQueue()
        }
    }

    fun cancelDownload(modelId: String) {
        cancelledFlags[modelId] = true
        pausedFlags[modelId] = false
        scope.launch {
            cancelAndCleanInternal(modelId)
            dispatchQueue()
        }
    }

    private suspend fun cancelAndCleanInternal(modelId: String) {
        val runningJob = schedulerMutex.withLock {
            queuedOrder.remove(modelId)
            activeJobs[modelId]
        }
        activeConnections.remove(modelId)?.let { runCatching { it.disconnect() } }
        runningJob?.cancel()
        withTimeoutOrNull(4_000L) { runningJob?.join() }
        fileLockFor(modelId).withLock {
            activeJobs.remove(modelId)
            val settings = repository.getSettings()
            val modelsRoot = resolveModelsRoot(settings.customModelDir)
            stagingDirFor(modelId, modelsRoot).deleteRecursively()
            legacyPartFileFor(modelId, modelsRoot).delete()
            val existing = repository.getModelById(modelId)
            val preservedInstallDir = existing?.installDir?.takeIf { File(it).exists() }
            val inspection = existing?.let { ModelFileInspector.inspectInstalledModel(it, modelsRoot) }
            val nextStatus = if (inspection?.isValid == true) {
                ModelInstallStatus.READY
            } else if (preservedInstallDir != null) {
                ModelInstallStatus.INCOMPLETE
            } else {
                ModelInstallStatus.NOT_INSTALLED
            }
            repository.updateModelStatus(
                modelId = modelId,
                status = nextStatus,
                downloadedBytes = if (nextStatus == ModelInstallStatus.READY) (existing?.sizeBytes ?: 0L) else 0L,
                installDir = preservedInstallDir,
                errorMessage = null,
                verifiedAt = if (nextStatus == ModelInstallStatus.READY) System.currentTimeMillis() else null,
                missingDependencies = inspection?.missingFiles?.takeIf { !inspection.isValid }?.joinToString(", "),
                activeStageDetail = if (nextStatus == ModelInstallStatus.READY) "Ready" else "Cancelled"
            )
            _progress.value = _progress.value - modelId
            onModelFilesChanged?.invoke(modelId)
        }
    }

    suspend fun deleteInstalledModel(modelId: String) {
        cancelledFlags[modelId] = true
        pausedFlags[modelId] = false
        cancelAndCleanInternal(modelId)
        fileLockFor(modelId).withLock {
            val settings = repository.getSettings()
            val modelsRoot = resolveModelsRoot(settings.customModelDir)
            stagingDirFor(modelId, modelsRoot).deleteRecursively()
            legacyPartFileFor(modelId, modelsRoot).delete()
            val existing = repository.getModelById(modelId)
            val dirToDelete = existing?.installDir?.let(::File) ?: File(modelsRoot, modelId)
            val canonicalModelsRoot = File(modelsRoot).canonicalPath
            if (dirToDelete.exists() && dirToDelete.canonicalPath.startsWith(canonicalModelsRoot) &&
                dirToDelete.canonicalPath != canonicalModelsRoot
            ) {
                dirToDelete.deleteRecursively()
            }
            repository.updateModelStatus(
                modelId = modelId,
                status = ModelInstallStatus.NOT_INSTALLED,
                downloadedBytes = 0L,
                installDir = null,
                errorMessage = null,
                verifiedAt = null,
                missingDependencies = null,
                activeStageDetail = null
            )
            _progress.value = _progress.value - modelId
            onModelFilesChanged?.invoke(modelId)
        }
        dispatchQueue()
    }

    suspend fun verifyModel(modelId: String): ModelVerificationResult {
        val settings = repository.getSettings()
        val modelsRoot = resolveModelsRoot(settings.customModelDir)
        val model = repository.getModelById(modelId)
            ?: specResolver(modelId)?.toRegistryRecord()
            ?: return ModelVerificationResult(false, ModelInstallStatus.NOT_INSTALLED, message = "Unknown model")
        val check = ModelFileInspector.inspectInstalledModel(model, modelsRoot)
        val missingCSV = check.missingFiles.takeIf { it.isNotEmpty() && !check.isValid }?.joinToString(", ")
        repository.updateModelStatus(
            modelId = modelId,
            status = check.status,
            downloadedBytes = if (check.isValid) model.sizeBytes else 0L,
            installDir = if (check.isValid) (model.installDir ?: File(modelsRoot, modelId).absolutePath) else model.installDir,
            errorMessage = if (check.isValid) null else check.message,
            verifiedAt = if (check.isValid) System.currentTimeMillis() else null,
            missingDependencies = missingCSV,
            activeStageDetail = if (check.isValid) "Verified & ready" else check.message
        )
        return check
    }

    private suspend fun executeInstallPipeline(modelId: String) {
        val spec = specResolver(modelId) ?: return
        val model = repository.getModelById(modelId) ?: spec.toRegistryRecord()
        val settings = repository.getSettings()
        val modelsRoot = resolveModelsRoot(settings.customModelDir)
        File(modelsRoot).mkdirs()

        val targetDir = File(modelsRoot, modelId)
        val stagingDir = stagingDirFor(modelId, modelsRoot)
        val extractedStageDir = File(stagingDir, "extracted").apply { mkdirs() }
        val primaryPartFile = File(stagingDir, "archive.tar.bz2.part").also { part ->
            // Migrate any legacy .part file cleanly if present
            val legacy = legacyPartFileFor(modelId, modelsRoot)
            if (!part.exists() && legacy.exists() && legacy.length() > 0L) {
                legacy.renameTo(part)
            }
        }

        val totalExpectedBytes = spec.totalDownloadBytes

        try {
            val modelsRootDir = File(modelsRoot).apply { mkdirs() }
            val availBytes = modelsRootDir.usableSpace
            val alreadyStaged = if (primaryPartFile.exists()) primaryPartFile.length() else 0L
            val estimatedNeeded = maxOf(0L, (totalExpectedBytes * 22L) / 10L - alreadyStaged)
            if (availBytes in 1L until estimatedNeeded) {
                throw IOException(
                    "Insufficient storage space (${availBytes / (1024 * 1024)} MB free, " +
                        "~${estimatedNeeded / (1024 * 1024)} MB needed to extract ${spec.name})."
                )
            }

            // Check whether main extracted content already exists validly in targetDir (e.g., Matcha acoustic model OK, vocoder missing!)
            val preCheck = if (targetDir.exists()) {
                ModelFileInspector.inspectDirectory(modelId, spec.engineType, targetDir, emptyList(), requireExternalDependencies = false)
            } else null

            val existingDependencyCheck = if (targetDir.exists()) {
                ModelFileInspector.inspectDirectory(modelId, spec.engineType, targetDir, spec.dependencies)
            } else null

            val needPrimaryArchive = if (preCheck?.isValid == true && existingDependencyCheck?.isValid == false) {
                // Main archive already extracted cleanly; only download missing dependencies!
                copyDirectoryContents(targetDir, extractedStageDir)
                false
            } else {
                true
            }

            var accumulatedBytes = if (needPrimaryArchive) 0L else spec.sizeBytes

            // 1. Primary Archive: DOWNLOADING -> VERIFYING -> EXTRACTING
            if (needPrimaryArchive) {
                updateStage(
                    modelId = modelId,
                    status = ModelInstallStatus.DOWNLOADING,
                    downloaded = primaryPartFile.length(),
                    total = totalExpectedBytes,
                    detail = "Downloading ${spec.name}..."
                )

                downloadWithRetryAndResume(
                    modelId = modelId,
                    url = spec.downloadUrl,
                    destPartFile = primaryPartFile,
                    expectedBytes = spec.sizeBytes,
                    baseProgressOffset = 0L,
                    totalExpectedBytes = totalExpectedBytes,
                    stageLabel = "Downloading archive (${spec.sizeBytes / (1024 * 1024)} MB)"
                )

                if (pausedFlags[modelId] == true || cancelledFlags[modelId] == true) return

                // VERIFYING archive checksum
                updateStage(
                    modelId = modelId,
                    status = ModelInstallStatus.VERIFYING,
                    downloaded = spec.sizeBytes,
                    total = totalExpectedBytes,
                    detail = "Verifying archive SHA-256 checksum..."
                )
                val expectedSha = spec.sha256?.takeIf { it.isNotBlank() }
                if (expectedSha != null) {
                    val actualSha = ModelFileInspector.sha256(primaryPartFile)
                    if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                        primaryPartFile.delete()
                        throw IOException("Archive SHA-256 verification failed for ${spec.name} (expected ${expectedSha.take(12)}, got ${actualSha.take(12)}).")
                    }
                }

                // EXTRACTING into clean staging directory
                updateStage(
                    modelId = modelId,
                    status = ModelInstallStatus.EXTRACTING,
                    downloaded = spec.sizeBytes,
                    total = totalExpectedBytes,
                    detail = "Extracting ${spec.name} into staging directory..."
                )
                extractedStageDir.deleteRecursively()
                extractedStageDir.mkdirs()
                extractTarBz2Safely(modelId, primaryPartFile, extractedStageDir)
                primaryPartFile.delete()
                accumulatedBytes = spec.sizeBytes
            }

            // Determine payload root (many Sherpa-ONNX tarballs contain a single top-level directory)
            val payloadStageDir = resolvePayloadDir(extractedStageDir, spec.id)

            // 2. Dependencies (e.g., Matcha vocos-22khz-univ.onnx or ZipVoice vocos_24khz.onnx)
            for (dep in spec.dependencies.filter { it.required }) {
                if (pausedFlags[modelId] == true || cancelledFlags[modelId] == true) return
                val existingDep = findFileInTree(payloadStageDir, dep.fileName)
                val depAlreadyValid = existingDep != null &&
                    (dep.sizeBytes <= 0L || existingDep.length() == dep.sizeBytes) &&
                    ModelFileInspector.sha256(existingDep).equals(dep.sha256, ignoreCase = true)

                if (depAlreadyValid) {
                    accumulatedBytes += dep.sizeBytes
                    continue
                }

                val depPart = File(stagingDir, "${dep.fileName}.part")
                updateStage(
                    modelId = modelId,
                    status = ModelInstallStatus.DOWNLOADING,
                    downloaded = accumulatedBytes + depPart.length(),
                    total = totalExpectedBytes,
                    detail = "Downloading ${dep.fileName} (${dep.sizeBytes / (1024 * 1024)} MB)..."
                )
                downloadWithRetryAndResume(
                    modelId = modelId,
                    url = dep.downloadUrl,
                    destPartFile = depPart,
                    expectedBytes = dep.sizeBytes,
                    baseProgressOffset = accumulatedBytes,
                    totalExpectedBytes = totalExpectedBytes,
                    stageLabel = "Downloading ${dep.fileName}"
                )

                if (pausedFlags[modelId] == true || cancelledFlags[modelId] == true) return

                updateStage(
                    modelId = modelId,
                    status = ModelInstallStatus.VERIFYING,
                    downloaded = accumulatedBytes + dep.sizeBytes,
                    total = totalExpectedBytes,
                    detail = "Verifying SHA-256 for ${dep.fileName}..."
                )
                val actualDepSha = ModelFileInspector.sha256(depPart)
                if (!actualDepSha.equals(dep.sha256, ignoreCase = true)) {
                    depPart.delete()
                    throw IOException("Dependency checksum mismatch for ${dep.fileName}.")
                }

                val destDepFile = File(payloadStageDir, dep.fileName)
                if (destDepFile.exists()) destDepFile.delete()
                if (!depPart.renameTo(destDepFile)) {
                    depPart.copyTo(destDepFile, overwrite = true)
                    depPart.delete()
                }
                accumulatedBytes += dep.sizeBytes
            }

            // 3. INSTALLING: Full atomic validation of all required model + dependency files before promotion
            updateStage(
                modelId = modelId,
                status = ModelInstallStatus.INSTALLING,
                downloaded = totalExpectedBytes,
                total = totalExpectedBytes,
                detail = "Validating model layout & installing atomically..."
            )
            val stagedInspection = ModelFileInspector.inspectDirectory(
                modelId = spec.id,
                engineType = spec.engineType,
                targetDir = payloadStageDir,
                dependencies = spec.dependencies
            )
            if (!stagedInspection.isValid) {
                throw IOException(stagedInspection.message ?: "Staged model validation failed for ${spec.name}.")
            }

            fileLockFor(modelId).withLock {
                if (pausedFlags[modelId] == true || cancelledFlags[modelId] == true) return
                promoteStagingAtomically(payloadStageDir, targetDir)
                stagingDir.deleteRecursively()

                // Final post-install check on destination folder
                val finalCheck = ModelFileInspector.inspectDirectory(
                    modelId = spec.id,
                    engineType = spec.engineType,
                    targetDir = targetDir,
                    dependencies = spec.dependencies
                )
                if (!finalCheck.isValid) {
                    throw IOException(finalCheck.message ?: "Post-install verification failed.")
                }
            }
            onModelFilesChanged?.invoke(modelId)

            repository.updateModelStatus(
                modelId = modelId,
                status = ModelInstallStatus.READY,
                downloadedBytes = totalExpectedBytes,
                installDir = targetDir.absolutePath,
                errorMessage = null,
                verifiedAt = System.currentTimeMillis(),
                missingDependencies = null,
                activeStageDetail = "Ready"
            )
            emitProgress(
                modelId = modelId,
                status = ModelInstallStatus.READY,
                downloadedBytes = totalExpectedBytes,
                totalBytes = totalExpectedBytes,
                stageDetail = "Ready"
            )
        } catch (ce: CancellationException) {
            if (pausedFlags[modelId] != true && cancelledFlags[modelId] != true) {
                throw ce
            }
        } catch (e: Exception) {
            onDownloadError?.invoke(modelId, e)
            val existingPresent = targetDir.exists()
            val inspectAfterErr = if (existingPresent) {
                ModelFileInspector.inspectDirectory(spec.id, spec.engineType, targetDir, spec.dependencies)
            } else null
            val missing = inspectAfterErr?.missingFiles.orEmpty()
            val statusOnError = if (missing.isNotEmpty() && existingPresent) {
                ModelInstallStatus.INCOMPLETE
            } else {
                ModelInstallStatus.ERROR
            }
            val msg = e.message?.takeIf { it.isNotBlank() } ?: "Download or installation error"
            repository.updateModelStatus(
                modelId = modelId,
                status = statusOnError,
                downloadedBytes = 0L,
                installDir = targetDir.takeIf { it.exists() }?.absolutePath,
                errorMessage = msg,
                verifiedAt = null,
                missingDependencies = missing.takeIf { it.isNotEmpty() }?.joinToString(", "),
                activeStageDetail = msg
            )
            emitProgress(
                modelId = modelId,
                status = statusOnError,
                downloadedBytes = 0L,
                totalBytes = totalExpectedBytes,
                stageDetail = msg,
                missingDependencies = missing,
                error = msg
            )
        }
    }

    private suspend fun downloadWithRetryAndResume(
        modelId: String,
        url: String,
        destPartFile: File,
        expectedBytes: Long,
        baseProgressOffset: Long,
        totalExpectedBytes: Long,
        stageLabel: String
    ) {
        var lastError: Exception? = null
        for (attempt in 1..3) {
            if (pausedFlags[modelId] == true || cancelledFlags[modelId] == true) return
            try {
                downloadFileWithResume(
                    modelId = modelId,
                    url = url,
                    partFile = destPartFile,
                    expectedBytes = expectedBytes,
                    baseProgressOffset = baseProgressOffset,
                    totalExpectedBytes = totalExpectedBytes,
                    stageLabel = stageLabel
                )
                return
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: IOException) {
                lastError = e
                if (attempt < 3) {
                    emitProgress(
                        modelId = modelId,
                        status = ModelInstallStatus.DOWNLOADING,
                        downloadedBytes = baseProgressOffset + destPartFile.length(),
                        totalBytes = totalExpectedBytes,
                        stageDetail = "Network interrupted ($stageLabel), retrying ($attempt/3)..."
                    )
                    delay(1200L * attempt)
                }
            }
        }
        throw lastError ?: IOException("Failed to download $url")
    }

    private suspend fun downloadFileWithResume(
        modelId: String,
        url: String,
        partFile: File,
        expectedBytes: Long,
        baseProgressOffset: Long,
        totalExpectedBytes: Long,
        stageLabel: String
    ) {
        partFile.parentFile?.mkdirs()
        var existingLength = if (partFile.exists()) partFile.length() else 0L
        if (expectedBytes > 0L && existingLength == expectedBytes) {
            // Archive/dependency file already completely downloaded; skip HTTP Range request (prevents HTTP 416).
            return
        }
        if (expectedBytes > 0L && existingLength > expectedBytes) {
            partFile.delete()
            existingLength = 0L
        }

        val (initialConn, initialRangeStart) = openConnectionFollowingRedirects(url, existingLength)
        val (conn, effectiveResumeStart) = if (initialConn.responseCode == 416) {
            val contentRange = initialConn.getHeaderField("Content-Range")
            initialConn.disconnect()
            val remoteTotal = contentRange?.substringAfter('/')?.toLongOrNull()
            if (remoteTotal != null && existingLength == remoteTotal) {
                return
            }
            partFile.delete()
            existingLength = 0L
            openConnectionFollowingRedirects(url, 0L)
        } else {
            initialConn to initialRangeStart
        }

        activeConnections[modelId] = conn
        try {
            conn.use { connection ->
                val code = connection.responseCode
                val supportsRangeResume = code == HttpURLConnection.HTTP_PARTIAL && effectiveResumeStart > 0L
                if (!supportsRangeResume && code !in 200..299) {
                    throw IOException("HTTP $code downloading ${File(URI(url).path).name}")
                }

                val append = supportsRangeResume
                if (!append && existingLength > 0L) {
                    partFile.delete()
                    existingLength = 0L
                }

                val contentLen = connection.contentLengthLong
                val expectedFileTotal = when {
                    append && contentLen > 0L -> existingLength + contentLen
                    contentLen > 0L -> contentLen
                    else -> expectedBytes
                }

                if (expectedFileTotal > 0L && existingLength == expectedFileTotal) {
                    return
                }

                var downloadedThisFile = existingLength
                var lastDbUpdateAt = System.currentTimeMillis()
                BufferedInputStream(connection.inputStream, 64 * 1024).use { input ->
                    FileOutputStream(partFile, append).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (pausedFlags[modelId] == true || cancelledFlags[modelId] == true) {
                                return
                            }
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloadedThisFile += read

                            val now = System.currentTimeMillis()
                            if (now - lastDbUpdateAt >= 300L) {
                                lastDbUpdateAt = now
                                val combined = baseProgressOffset + downloadedThisFile
                                emitProgress(
                                    modelId = modelId,
                                    status = ModelInstallStatus.DOWNLOADING,
                                    downloadedBytes = combined,
                                    totalBytes = maxOf(totalExpectedBytes, combined),
                                    stageDetail = stageLabel
                                )
                                repository.updateModelStatus(
                                    modelId = modelId,
                                    status = ModelInstallStatus.DOWNLOADING,
                                    downloadedBytes = combined,
                                    installDir = null,
                                    errorMessage = null,
                                    verifiedAt = null,
                                    missingDependencies = null,
                                    activeStageDetail = stageLabel
                                )
                            }
                        }
                        output.flush()
                    }
                }
                if (pausedFlags[modelId] != true && cancelledFlags[modelId] != true &&
                    expectedFileTotal > 0L && downloadedThisFile < expectedFileTotal
                ) {
                    throw IOException("Download interrupted at $downloadedThisFile / $expectedFileTotal bytes")
                }
            }
        } finally {
            activeConnections.remove(modelId, conn)
        }
    }

    private fun openConnectionFollowingRedirects(
        startUrl: String,
        rangeStart: Long
    ): Pair<HttpURLConnection, Long> {
        var currentUrl = startUrl
        var redirects = 0
        while (redirects < 10) {
            val conn = (URI(currentUrl).toURL().openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "ONE-READ-Offline-Reader/1.0")
                if (rangeStart > 0L) {
                    setRequestProperty("Range", "bytes=$rangeStart-")
                }
            }
            val code = conn.responseCode
            if (code in setOf(
                    HttpURLConnection.HTTP_MOVED_PERM,
                    HttpURLConnection.HTTP_MOVED_TEMP,
                    HttpURLConnection.HTTP_SEE_OTHER,
                    307,
                    308
                )
            ) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IOException("Redirect without Location header for $currentUrl")
                currentUrl = URI(currentUrl).resolve(loc).toString()
                redirects++
                continue
            }
            return conn to rangeStart
        }
        throw IOException("Too many HTTP redirects downloading $startUrl")
    }

    private fun resolvePayloadDir(extractedRoot: File, modelId: String): File {
        val children = extractedRoot.listFiles().orEmpty()
        return if (children.size == 1 && children[0].isDirectory) {
            children[0]
        } else {
            val named = children.firstOrNull { it.isDirectory && it.name == modelId }
            named ?: extractedRoot
        }
    }

    private fun findFileInTree(root: File, exactName: String): File? {
        return root.walkTopDown().maxDepth(4).firstOrNull {
            it.isFile && it.name.equals(exactName, ignoreCase = true)
        }
    }

    private fun promoteStagingAtomically(stagedPayload: File, targetDir: File) {
        val backupDir = File(targetDir.parentFile, ".${targetDir.name}.prev")
        backupDir.deleteRecursively()

        var hadExisting = false
        if (targetDir.exists()) {
            hadExisting = true
            if (!targetDir.renameTo(backupDir)) {
                copyDirectoryContents(targetDir, backupDir)
                targetDir.deleteRecursively()
            }
        }

        try {
            val moved = stagedPayload.renameTo(targetDir)
            if (!moved) {
                targetDir.mkdirs()
                copyDirectoryContents(stagedPayload, targetDir)
            }
            backupDir.deleteRecursively()
        } catch (t: Throwable) {
            targetDir.deleteRecursively()
            if (hadExisting && backupDir.exists()) {
                if (!backupDir.renameTo(targetDir)) {
                    copyDirectoryContents(backupDir, targetDir)
                    backupDir.deleteRecursively()
                }
            }
            throw t
        }
    }

    private fun copyDirectoryContents(src: File, dst: File) {
        if (!src.exists()) return
        dst.mkdirs()
        src.walkTopDown().forEach { entry ->
            val rel = entry.relativeTo(src).path
            if (rel.isEmpty()) return@forEach
            val destFile = File(dst, rel)
            if (entry.isDirectory) {
                destFile.mkdirs()
            } else {
                destFile.parentFile?.mkdirs()
                entry.copyTo(destFile, overwrite = true)
            }
        }
    }

    private suspend fun extractTarBz2Safely(modelId: String, archiveFile: File, destDir: File) {
        val destCanonical = destDir.canonicalPath + File.separator
        var fileCount = 0
        var totalWritten = 0L
        BufferedInputStream(FileInputStream(archiveFile), 64 * 1024).use { fi ->
            BZip2CompressorInputStream(fi).use { bzi ->
                TarArchiveInputStream(bzi).use { tar ->
                    var entry = tar.nextEntry
                    val buf = ByteArray(64 * 1024)
                    while (entry != null) {
                        if (pausedFlags[modelId] == true || cancelledFlags[modelId] == true) {
                            throw CancellationException("Extraction aborted for $modelId")
                        }
                        currentCoroutineContext().ensureActive()
                        val outFile = File(destDir, entry.name)
                        if (!outFile.canonicalPath.startsWith(destCanonical) && outFile.canonicalPath != destDir.canonicalPath) {
                            throw SecurityException("Blocked unsafe archive entry path: ${entry.name}")
                        }
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else if (!entry.isSymbolicLink && !entry.isLink) {
                            fileCount++
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos ->
                                while (true) {
                                    if (pausedFlags[modelId] == true || cancelledFlags[modelId] == true) {
                                        throw CancellationException("Extraction aborted for $modelId")
                                    }
                                    val read = tar.read(buf)
                                    if (read <= 0) break
                                    fos.write(buf, 0, read)
                                    totalWritten += read
                                }
                            }
                        }
                        entry = tar.nextEntry
                    }
                }
            }
        }
        if (fileCount == 0 || totalWritten <= 0L) {
            throw IOException("Corrupt or empty archive extracted for $modelId (files=$fileCount, bytes=$totalWritten)")
        }
    }

    private suspend fun updateStage(
        modelId: String,
        status: ModelInstallStatus,
        downloaded: Long,
        total: Long,
        detail: String
    ) {
        repository.updateModelStatus(
            modelId = modelId,
            status = status,
            downloadedBytes = downloaded,
            installDir = null,
            errorMessage = null,
            verifiedAt = null,
            missingDependencies = null,
            activeStageDetail = detail
        )
        emitProgress(
            modelId = modelId,
            status = status,
            downloadedBytes = downloaded,
            totalBytes = total,
            stageDetail = detail
        )
    }

    private fun emitProgress(
        modelId: String,
        status: ModelInstallStatus,
        downloadedBytes: Long,
        totalBytes: Long,
        stageDetail: String? = null,
        missingDependencies: List<String> = emptyList(),
        error: String? = null
    ) {
        _progress.value = _progress.value + (modelId to DownloadProgress(
            modelId = modelId,
            status = status,
            downloadedBytes = downloadedBytes,
            totalBytes = totalBytes,
            stageDetail = stageDetail,
            missingDependencies = missingDependencies,
            errorMessage = error
        ))
    }

    private inline fun <R> HttpURLConnection.use(block: (HttpURLConnection) -> R): R {
        return try {
            block(this)
        } finally {
            disconnect()
        }
    }

    private fun resolveModelsRoot(customModelDir: String?): String =
        customModelDir?.takeIf { it.isNotBlank() } ?: storagePaths.defaultModelsDir

    private fun stagingDirFor(modelId: String, modelsRoot: String): File =
        File(modelsRoot, ".staging/$modelId")

    private fun legacyPartFileFor(modelId: String, modelsRoot: String): File =
        File(modelsRoot, "$modelId.tar.bz2.part")
}
