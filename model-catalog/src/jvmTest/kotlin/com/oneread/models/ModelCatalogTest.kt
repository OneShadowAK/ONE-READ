package com.oneread.models

import com.oneread.database.ModelInstallStatus
import com.oneread.database.VoiceGender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ModelCatalogTest {

    @Test
    fun `catalog provides verified English and Hindi male and female defaults`() {
        val defaults = VerifiedModelCatalog.models.filter { it.isDefaultRecommended }
        assertTrue(defaults.any { it.language == "en" && it.gender == VoiceGender.FEMALE })
        assertTrue(defaults.any { it.language == "en" && it.gender == VoiceGender.MALE })
        assertTrue(defaults.any { it.language == "hi" && it.gender == VoiceGender.FEMALE })
        assertTrue(defaults.any { it.language == "hi" && it.gender == VoiceGender.MALE })
        assertTrue(VerifiedModelCatalog.models.all { it.downloadUrl.startsWith("https://github.com/k2-fsa/sherpa-onnx/") })
        assertTrue(VerifiedModelCatalog.models.any { it.id == "sherpa-onnx-supertonic-3-tts-int8-2026-05-11" })
        val matcha = VerifiedModelCatalog.findSpec("matcha-icefall-en_US-ljspeech")!!
        assertEquals(1, matcha.dependencies.size)
        assertEquals("vocos-22khz-univ.onnx", matcha.dependencies.first().fileName)
        assertEquals(53_884_024L, matcha.dependencies.first().sizeBytes)
    }

    @Test
    fun `inspector rejects matcha without vocoder and validates complete matcha directory`() {
        val dir = java.nio.file.Files.createTempDirectory("matcha-inspect-").toFile()
        try {
            val spec = VerifiedModelCatalog.findSpec("matcha-icefall-en_US-ljspeech")!!
            val model = spec.toRegistryRecord().copy(installDir = dir.absolutePath)
            File(dir, "model-steps-3.onnx").writeBytes(ByteArray(4096) { 1 })
            File(dir, "tokens.txt").writeText("a 0\n")
            File(dir, "espeak-ng-data").apply { mkdirs() }.let { File(it, "phontab").writeBytes(byteArrayOf(1)) }

            val missingVocoder = ModelFileInspector.inspectInstalledModel(model, dir.parent)
            assertEquals(ModelInstallStatus.INCOMPLETE, missingVocoder.status)
            assertTrue(missingVocoder.missingDependencyIds.contains("vocos-22khz-univ"))

            // Put mismatched-size vocoder -> still incomplete
            val voc = File(dir, "vocos-22khz-univ.onnx")
            voc.writeBytes(ByteArray(1234) { 2 })
            val badSizeCheck = ModelFileInspector.inspectDirectory(spec.id, spec.engineType, dir, emptyList())
            assertEquals(ModelInstallStatus.INCOMPLETE, badSizeCheck.status)

            // Valid 2MB+ vocoder (when checking without strict exact-dep size or using directory inspection with custom dep)
            voc.writeBytes(ByteArray(1_500_000) { 3 })
            val validCheck = ModelFileInspector.inspectDirectory(spec.id, spec.engineType, dir, emptyList())
            assertTrue(validCheck.isValid)
            assertEquals(ModelInstallStatus.READY, validCheck.status)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `voice resolver never silently substitutes missing or mismatched language`() {
        val femaleProfile = VerifiedModelCatalog.defaultNarratorProfiles.first { it.id == "female" }
        val enModel = VerifiedModelCatalog.findSpec(femaleProfile.englishModelId!!)!!.toRegistryRecord()
            .copy(installStatus = ModelInstallStatus.INSTALLED, installDir = "/tmp/fake")
        val hiModelMissing = VerifiedModelCatalog.findSpec(femaleProfile.hindiModelId!!)!!.toRegistryRecord()
            .copy(installStatus = ModelInstallStatus.NOT_INSTALLED)

        val modelsMap = mapOf(enModel.id to enModel, hiModelMissing.id to hiModelMissing)

        val enResult = VoiceProfileResolver.resolve(femaleProfile, "en", modelsMap) { true }
        assertTrue(enResult is VoiceResolutionResult.Ready)

        // Hindi model is not installed -> must report Unavailable, never substitute English
        val hiResult = VoiceProfileResolver.resolve(femaleProfile, "hi", modelsMap) { it.id == enModel.id }
        assertTrue(hiResult is VoiceResolutionResult.Unavailable)
        assertEquals("hi", (hiResult as VoiceResolutionResult.Unavailable).language)

        // Cross-language misconfiguration (English model bound to Hindi) must fail validation
        val badProfile = femaleProfile.copy(hindiModelId = enModel.id)
        val mismatchResult = VoiceProfileResolver.resolve(badProfile, "hi", modelsMap) { true }
        assertTrue(mismatchResult is VoiceResolutionResult.Unavailable)
        assertTrue((mismatchResult as VoiceResolutionResult.Unavailable).reason.contains("only supports 'en'"))
    }

    @Test
    fun `inspector detects valid and incomplete model directories`() {
        val dir = java.nio.file.Files.createTempDirectory("model-inspect-").toFile()
        try {
            val spec = VerifiedModelCatalog.findSpec("vits-piper-hi_IN-pratham-medium-int8")!!
            val model = spec.toRegistryRecord().copy(installDir = dir.absolutePath)

            // Empty dir -> INCOMPLETE
            val emptyCheck = ModelFileInspector.inspectInstalledModel(model, dir.parent)
            assertEquals(ModelInstallStatus.INCOMPLETE, emptyCheck.status)

            // Create valid onnx + tokens + espeak-ng-data
            val sub = File(dir, spec.id).apply { mkdirs() }
            File(sub, "hi_IN-pratham-medium.onnx").writeBytes(ByteArray(4096) { 1 })
            File(sub, "tokens.txt").writeText("a 0\n")
            File(sub, "espeak-ng-data").apply { mkdirs() }.let { File(it, "phontab").writeBytes(byteArrayOf(1)) }

            val validCheck = ModelFileInspector.inspectInstalledModel(model, dir.parent)
            assertTrue(validCheck.isValid)
            assertEquals(ModelInstallStatus.READY, validCheck.status)
        } finally {
            dir.deleteRecursively()
        }
    }
}
