package com.oneread.models

import com.oneread.database.ModelEngineType
import com.oneread.database.ModelInstallStatus
import com.oneread.database.ModelRegistryRecord
import com.oneread.database.VoiceGender
import com.oneread.database.VoiceProfileRecord

enum class DependencyKind {
    ARCHIVE, VOCODER, LEXICON, CONFIG, VOICE_DATA
}

data class ModelDependencySpec(
    val id: String,
    val fileName: String,
    val kind: DependencyKind,
    val downloadUrl: String,
    val sizeBytes: Long,
    val sha256: String,
    val isArchive: Boolean = false,
    val required: Boolean = true
)

data class SpeakerOption(
    val speakerId: Int,
    val name: String,
    val language: String,
    val gender: VoiceGender
)

data class CatalogModelSpec(
    val id: String,
    val name: String,
    val family: String,
    val version: String,
    val engineType: ModelEngineType,
    val language: String,
    val localeTag: String,
    val supportedLanguages: List<String> = listOf(language),
    val gender: VoiceGender,
    val speakerName: String,
    val speakerId: Int = 0,
    val speakerCount: Int = 1,
    val sampleRateHz: Int = 22050,
    val quantization: String = "int8",
    val sizeBytes: Long,
    val sha256: String? = null,
    val downloadUrl: String,
    val dependencies: List<ModelDependencySpec> = emptyList(),
    val estimatedMemoryMb: Int = 90,
    val licenseId: String,
    val licenseUrl: String,
    val repoUrl: String = "https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models",
    val description: String,
    val isDefaultRecommended: Boolean = false,
    val supportsPitchControl: Boolean = true,
    val androidCompatible: Boolean = true,
    val linuxCompatible: Boolean = true,
    val windowsCompatible: Boolean = true,
    val isExperimental: Boolean = false,
    val speakers: List<SpeakerOption> = emptyList()
) {
    val totalDownloadBytes: Long
        get() = sizeBytes + dependencies.sumOf { it.sizeBytes }

    fun supportsLanguage(lang: String): Boolean {
        val norm = if (lang.startsWith("hi", ignoreCase = true)) "hi" else if (lang.startsWith("zh", ignoreCase = true)) "zh" else "en"
        return norm in supportedLanguages || language == "multi"
    }

    fun toRegistryRecord(): ModelRegistryRecord = ModelRegistryRecord(
        id = id,
        name = name,
        engineType = engineType,
        language = language,
        gender = gender,
        speakerName = speakerName,
        speakerId = speakerId,
        sizeBytes = totalDownloadBytes,
        sha256 = sha256,
        downloadUrl = downloadUrl,
        licenseId = licenseId,
        licenseUrl = licenseUrl,
        installStatus = ModelInstallStatus.NOT_INSTALLED
    )
}

/**
 * Curated, official Sherpa-ONNX v1.13.8 multi-family model catalog:
 * VITS-Piper (single + multi-speaker LibriTTS_R / VCTK), Kokoro, Kitten, Matcha (+ Vocos vocoder),
 * Supertonic 3 multilingual, plus Experimental zero-shot engines (ZipVoice / Pocket TTS).
 * All archive URLs, byte sizes, dependencies, and SHA-256 checksums come from official k2-fsa/sherpa-onnx releases.
 */
object VerifiedModelCatalog {

    private const val BASE_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models"
    private const val VOCODER_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/vocoder-models"
    private const val PIPER_LICENSE_URL = "https://github.com/rhasspy/piper/blob/master/LICENSE.md"
    private const val SHERPA_TTS_REPO = "https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models"

    val vocos22kUnivDependency = ModelDependencySpec(
        id = "vocos-22khz-univ",
        fileName = "vocos-22khz-univ.onnx",
        kind = DependencyKind.VOCODER,
        downloadUrl = "$VOCODER_URL/vocos-22khz-univ.onnx",
        sizeBytes = 53_884_024L,
        sha256 = "0574a135aa1db2de6e181050db2ec528496cacd4a4701fc5d7faf9f9804c0081",
        isArchive = false,
        required = true
    )

    val vocos24kDependency = ModelDependencySpec(
        id = "vocos-24khz",
        fileName = "vocos_24khz.onnx",
        kind = DependencyKind.VOCODER,
        downloadUrl = "$VOCODER_URL/vocos_24khz.onnx",
        sizeBytes = 54_157_409L,
        sha256 = "bcb3b970e384161c4d634f0bb9e999ff1c471b34c9bc0b1049a5014065ed3cc0",
        isArchive = false,
        required = true
    )

    val kokoroEnglishSpeakers: Map<Int, Pair<String, VoiceGender>> = mapOf(
        0 to ("af (US Female)" to VoiceGender.FEMALE),
        1 to ("af_bella (US Female)" to VoiceGender.FEMALE),
        2 to ("af_nicole (US Female)" to VoiceGender.FEMALE),
        3 to ("af_sarah (US Female)" to VoiceGender.FEMALE),
        4 to ("af_sky (US Female)" to VoiceGender.FEMALE),
        5 to ("am_adam (US Male)" to VoiceGender.MALE),
        6 to ("am_michael (US Male)" to VoiceGender.MALE),
        7 to ("bf_emma (UK Female)" to VoiceGender.FEMALE),
        8 to ("bf_isabella (UK Female)" to VoiceGender.FEMALE),
        9 to ("bm_george (UK Male)" to VoiceGender.MALE),
        10 to ("bm_lewis (UK Male)" to VoiceGender.MALE)
    )

    val kokoroMultiLangSpeakers: List<SpeakerOption> = listOf(
        SpeakerOption(0, "af_maple (US Female)", "en", VoiceGender.FEMALE),
        SpeakerOption(1, "af_sol (US Female)", "en", VoiceGender.FEMALE),
        SpeakerOption(2, "bf_vale (UK Female)", "en", VoiceGender.FEMALE),
        SpeakerOption(3, "zf_001 (ZH Female)", "en", VoiceGender.FEMALE),
        SpeakerOption(4, "zf_002 (ZH Female)", "en", VoiceGender.FEMALE),
        SpeakerOption(5, "zf_003 (ZH Female)", "en", VoiceGender.FEMALE),
        SpeakerOption(6, "zf_004 (ZH Female)", "en", VoiceGender.FEMALE),
        SpeakerOption(17, "zf_024 (ZH Female)", "en", VoiceGender.FEMALE),
        SpeakerOption(32, "zf_049 (ZH Female)", "en", VoiceGender.FEMALE),
        SpeakerOption(58, "zm_009 (ZH Male)", "en", VoiceGender.MALE),
        SpeakerOption(59, "zm_010 (ZH Male)", "en", VoiceGender.MALE),
        SpeakerOption(60, "zm_011 (ZH Male)", "en", VoiceGender.MALE),
        SpeakerOption(75, "zm_041 (ZH Male)", "en", VoiceGender.MALE),
        SpeakerOption(90, "zm_066 (ZH Male)", "en", VoiceGender.MALE),
        SpeakerOption(102, "zm_100 (ZH Male)", "en", VoiceGender.MALE)
    )

    val kittenSpeakers: List<SpeakerOption> = listOf(
        SpeakerOption(0, "expr-voice-2-m (Male)", "en", VoiceGender.MALE),
        SpeakerOption(1, "expr-voice-2-f (Female)", "en", VoiceGender.FEMALE),
        SpeakerOption(2, "expr-voice-3-m (Male)", "en", VoiceGender.MALE),
        SpeakerOption(3, "expr-voice-3-f (Female)", "en", VoiceGender.FEMALE),
        SpeakerOption(4, "expr-voice-4-m (Male)", "en", VoiceGender.MALE),
        SpeakerOption(5, "expr-voice-4-f (Female)", "en", VoiceGender.FEMALE),
        SpeakerOption(6, "expr-voice-5-m (Male)", "en", VoiceGender.MALE),
        SpeakerOption(7, "expr-voice-5-f (Female)", "en", VoiceGender.FEMALE)
    )

    val supertonicSpeakers: List<SpeakerOption> = (0 until 10).map { sid ->
        SpeakerOption(
            speakerId = sid,
            name = "Supertonic Style #$sid",
            language = "multi",
            gender = VoiceGender.MULTI
        )
    }

    val vctkFeaturedSpeakers: List<SpeakerOption> = listOf(0, 1, 2, 5, 10, 15, 25, 42, 68, 99).map { sid ->
        SpeakerOption(sid, "VCTK Speaker #$sid", "en", VoiceGender.MULTI)
    }

    val librittsFeaturedSpeakers: List<SpeakerOption> = listOf(0, 10, 25, 50, 100, 200, 350, 500, 700, 900).map { sid ->
        SpeakerOption(sid, "LibriTTS Speaker #$sid", "en", VoiceGender.MULTI)
    }

    val models: List<CatalogModelSpec> = listOf(
        // --- Core US & UK English Piper Models (Lessac preserved first) ---
        CatalogModelSpec(
            id = "vits-piper-en_US-lessac-medium-int8",
            name = "Lessac (English US · Int8)",
            family = "Piper VITS",
            version = "medium-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-US",
            gender = VoiceGender.FEMALE,
            speakerName = "Lessac (Female)",
            speakerId = 0,
            speakerCount = 1,
            sampleRateHz = 22050,
            quantization = "int8",
            sizeBytes = 20_969_179L,
            sha256 = "f1c6d0295cf16087b05f80fdca5b44daca5cd78e2c425d419a42ba34929805f9",
            downloadUrl = "$BASE_URL/vits-piper-en_US-lessac-medium-int8.tar.bz2",
            estimatedMemoryMb = 72,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            repoUrl = SHERPA_TTS_REPO,
            description = "Warm US English female narrator. Fast int8 Piper VITS tuned for low RAM and crisp prose.",
            isDefaultRecommended = true
        ),
        CatalogModelSpec(
            id = "vits-piper-en_US-lessac-high-int8",
            name = "Lessac High (English US · Int8)",
            family = "Piper VITS",
            version = "high-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-US",
            gender = VoiceGender.FEMALE,
            speakerName = "Lessac High (Female)",
            speakerId = 0,
            speakerCount = 1,
            sampleRateHz = 22050,
            quantization = "int8",
            sizeBytes = 35_022_847L,
            sha256 = "f06e85ae07ca11adae6d3b8cedff4b600fa1181a354f1f86779866b86b2fdb33",
            downloadUrl = "$BASE_URL/vits-piper-en_US-lessac-high-int8.tar.bz2",
            estimatedMemoryMb = 105,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "Higher-fidelity int8 variant of Lessac US Female with richer prosody."
        ),
        CatalogModelSpec(
            id = "vits-piper-en_US-kristin-medium-int8",
            name = "Kristin (English US · Int8)",
            family = "Piper VITS",
            version = "medium-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-US",
            gender = VoiceGender.FEMALE,
            speakerName = "Kristin (Female)",
            sizeBytes = 20_882_061L,
            sha256 = "16289d7ee8e6b2311a0a0af6531a55f498f82499644a1bb6fddb991fe6fa950c",
            downloadUrl = "$BASE_URL/vits-piper-en_US-kristin-medium-int8.tar.bz2",
            estimatedMemoryMb = 72,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "Clear US English female narrator suitable for fiction and technical prose."
        ),
        CatalogModelSpec(
            id = "vits-piper-en_US-amy-medium-int8",
            name = "Amy (English US · Int8)",
            family = "Piper VITS",
            version = "medium-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-US",
            gender = VoiceGender.FEMALE,
            speakerName = "Amy (Female)",
            sizeBytes = 21_028_122L,
            sha256 = "bd23c0aa629eb3719448582f45ede49e8fa6a679061fed5eab16a6a6fd8e7e82",
            downloadUrl = "$BASE_URL/vits-piper-en_US-amy-medium-int8.tar.bz2",
            estimatedMemoryMb = 72,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "Balanced US English female voice for long reading sessions."
        ),
        CatalogModelSpec(
            id = "vits-piper-en_US-hfc_female-medium-int8",
            name = "HFC Female (English US · Int8)",
            family = "Piper VITS",
            version = "medium-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-US",
            gender = VoiceGender.FEMALE,
            speakerName = "HFC Female",
            sizeBytes = 21_021_379L,
            sha256 = "7c467d19054ddf84056a4887a8be75f5f3b2a5d426637b526953a5e488fec5ce",
            downloadUrl = "$BASE_URL/vits-piper-en_US-hfc_female-medium-int8.tar.bz2",
            estimatedMemoryMb = 72,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "Clean studio US English female audiobook voice (Piper HFC Female)."
        ),
        CatalogModelSpec(
            id = "vits-piper-en_GB-cori-medium-int8",
            name = "Cori (English UK · Int8)",
            family = "Piper VITS",
            version = "medium-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-GB",
            gender = VoiceGender.FEMALE,
            speakerName = "Cori (UK Female)",
            sizeBytes = 20_768_736L,
            sha256 = "169ca8aff3adb271f009a4924c99928a811dbf2b52eaca2dbb460e8c34478c93",
            downloadUrl = "$BASE_URL/vits-piper-en_GB-cori-medium-int8.tar.bz2",
            estimatedMemoryMb = 72,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "Natural British English female narrator (VITS-Piper int8)."
        ),
        CatalogModelSpec(
            id = "vits-piper-en_GB-cori-high-int8",
            name = "Cori High (English UK · Int8)",
            family = "Piper VITS",
            version = "high-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-GB",
            gender = VoiceGender.FEMALE,
            speakerName = "Cori High (UK Female)",
            sizeBytes = 35_038_210L,
            sha256 = "115adb9000159c3a90076fff8ba75ae4d26ccbbc749a444a24dc277b0dad872b",
            downloadUrl = "$BASE_URL/vits-piper-en_GB-cori-high-int8.tar.bz2",
            estimatedMemoryMb = 105,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "High-detail British English female narrator."
        ),
        CatalogModelSpec(
            id = "vits-piper-en_GB-alba-medium-int8",
            name = "Alba (English UK · Int8)",
            family = "Piper VITS",
            version = "medium-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-GB",
            gender = VoiceGender.FEMALE,
            speakerName = "Alba (UK Female)",
            sizeBytes = 21_104_326L,
            sha256 = "f7581d123ae977f64f3032bb247d4deeac8440e881d918d36fdd36d8f1030fb7",
            downloadUrl = "$BASE_URL/vits-piper-en_GB-alba-medium-int8.tar.bz2",
            estimatedMemoryMb = 72,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "Warm Scottish/British English female narrator."
        ),
        CatalogModelSpec(
            id = "vits-piper-en_GB-jenny_dioco-medium-int8",
            name = "Jenny Dioco (English UK · Int8)",
            family = "Piper VITS",
            version = "medium-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-GB",
            gender = VoiceGender.FEMALE,
            speakerName = "Jenny (UK Female)",
            sizeBytes = 20_950_036L,
            sha256 = "db7ed4edd3c1e28b1afdecd9a77f5cb44db326f687632ffd364be513ec6a11e6",
            downloadUrl = "$BASE_URL/vits-piper-en_GB-jenny_dioco-medium-int8.tar.bz2",
            estimatedMemoryMb = 72,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "Expressive Irish/British English female storyteller."
        ),
        CatalogModelSpec(
            id = "vits-piper-en_US-joe-medium-int8",
            name = "Joe (English US · Int8)",
            family = "Piper VITS",
            version = "medium-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-US",
            gender = VoiceGender.MALE,
            speakerName = "Joe (Male)",
            sizeBytes = 21_230_019L,
            sha256 = "644527f29eca0ada5595d7b6e4daf6388f5ac0c4870b4d42996a6687fcefeb37",
            downloadUrl = "$BASE_URL/vits-piper-en_US-joe-medium-int8.tar.bz2",
            estimatedMemoryMb = 72,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "Steady US English male narrator with clear mid-range tone.",
            isDefaultRecommended = true
        ),
        CatalogModelSpec(
            id = "vits-piper-en_US-ryan-medium-int8",
            name = "Ryan (English US · Int8)",
            family = "Piper VITS",
            version = "medium-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-US",
            gender = VoiceGender.MALE,
            speakerName = "Ryan (Male)",
            sizeBytes = 21_083_446L,
            sha256 = "376eb489d42e98cb49f0e13a633e8d88580bd247ed8aacc298a733210404f771",
            downloadUrl = "$BASE_URL/vits-piper-en_US-ryan-medium-int8.tar.bz2",
            estimatedMemoryMb = 72,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "Expressive US English male audiobook voice."
        ),
        CatalogModelSpec(
            id = "vits-piper-en_US-ryan-high-int8",
            name = "Ryan High (English US · Int8)",
            family = "Piper VITS",
            version = "high-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-US",
            gender = VoiceGender.MALE,
            speakerName = "Ryan High (Male)",
            sizeBytes = 34_473_341L,
            sha256 = "df13fc140db80fd586e98834cad703a8988c1004748daa068dd07a59e502013e",
            downloadUrl = "$BASE_URL/vits-piper-en_US-ryan-high-int8.tar.bz2",
            estimatedMemoryMb = 105,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "Higher-fidelity int8 Ryan US Male voice."
        ),
        CatalogModelSpec(
            id = "vits-piper-en_US-john-medium-int8",
            name = "John (English US · Int8)",
            family = "Piper VITS",
            version = "medium-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-US",
            gender = VoiceGender.MALE,
            speakerName = "John (Male)",
            sizeBytes = 20_800_096L,
            sha256 = "2ea2f6cf88bba033be71c941d00cd4d2af35d23655b5d68b7fe8239d519f17b4",
            downloadUrl = "$BASE_URL/vits-piper-en_US-john-medium-int8.tar.bz2",
            estimatedMemoryMb = 72,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "Grounded US English male narration voice."
        ),
        CatalogModelSpec(
            id = "vits-piper-en_US-norman-medium-int8",
            name = "Norman (English US · Int8)",
            family = "Piper VITS",
            version = "medium-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-US",
            gender = VoiceGender.MALE,
            speakerName = "Norman (Male)",
            sizeBytes = 20_987_233L,
            sha256 = "cb481a514bc213ccf3899391c0f27fdcc4e4b814ec30496f28089a027b5aa01b",
            downloadUrl = "$BASE_URL/vits-piper-en_US-norman-medium-int8.tar.bz2",
            estimatedMemoryMb = 72,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "Crisp US English male reader voice."
        ),
        CatalogModelSpec(
            id = "vits-piper-en_US-hfc_male-medium-int8",
            name = "HFC Male (English US · Int8)",
            family = "Piper VITS",
            version = "medium-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-US",
            gender = VoiceGender.MALE,
            speakerName = "HFC Male",
            sizeBytes = 20_984_819L,
            sha256 = "a12daed3ba978ffb403dec4afa245d6f114668b370157a022fcc47fa6ca073d8",
            downloadUrl = "$BASE_URL/vits-piper-en_US-hfc_male-medium-int8.tar.bz2",
            estimatedMemoryMb = 72,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "Studio US English male voice."
        ),
        CatalogModelSpec(
            id = "vits-piper-en_GB-alan-medium-int8",
            name = "Alan (English UK · Int8)",
            family = "Piper VITS",
            version = "medium-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-GB",
            gender = VoiceGender.MALE,
            speakerName = "Alan (UK Male)",
            sizeBytes = 21_103_831L,
            sha256 = "f0b2526c9600657141ccbbe412f6159dceedab5bab4ba4e8857d9443acb50de4",
            downloadUrl = "$BASE_URL/vits-piper-en_GB-alan-medium-int8.tar.bz2",
            estimatedMemoryMb = 72,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "British English male narrator (VITS-Piper int8)."
        ),

        // --- Multi-Speaker Piper / VCTK Models ---
        CatalogModelSpec(
            id = "vits-piper-en_US-libritts_r-medium-int8",
            name = "LibriTTS-R Multi-Speaker (English US · Int8)",
            family = "Piper VITS",
            version = "medium-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-US",
            gender = VoiceGender.MULTI,
            speakerName = "904 LibriTTS Speakers",
            speakerId = 0,
            speakerCount = 904,
            sampleRateHz = 22050,
            quantization = "int8",
            sizeBytes = 23_398_348L,
            sha256 = "7e4552e239988f4896872822b56e99e0e9e00958164e3f6bdf5ee14391fbe829",
            downloadUrl = "$BASE_URL/vits-piper-en_US-libritts_r-medium-int8.tar.bz2",
            estimatedMemoryMb = 88,
            licenseId = "CC-BY-4.0 / MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "904-speaker US English audiobook corpus voice model in ~23 MB int8.",
            speakers = librittsFeaturedSpeakers
        ),
        CatalogModelSpec(
            id = "vits-piper-en_GB-vctk-medium-int8",
            name = "Piper VCTK Multi-Speaker (English UK · Int8)",
            family = "Piper VITS",
            version = "medium-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-GB",
            gender = VoiceGender.MULTI,
            speakerName = "109 VCTK Speakers",
            speakerId = 0,
            speakerCount = 109,
            sampleRateHz = 22050,
            quantization = "int8",
            sizeBytes = 23_366_127L,
            sha256 = "a506a3798c69bd9116f07d6ee6d4a502dd9e35742349fd56bafa192acba93f95",
            downloadUrl = "$BASE_URL/vits-piper-en_GB-vctk-medium-int8.tar.bz2",
            estimatedMemoryMb = 88,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "109 British/regional English speakers from VCTK trained with Piper.",
            speakers = vctkFeaturedSpeakers
        ),
        CatalogModelSpec(
            id = "vits-vctk",
            name = "VITS VCTK (109 English Speakers · Full)",
            family = "VITS VCTK",
            version = "fp32",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-GB",
            gender = VoiceGender.MULTI,
            speakerName = "109 Coqui VCTK Speakers",
            speakerId = 0,
            speakerCount = 109,
            sampleRateHz = 22050,
            quantization = "fp32",
            sizeBytes = 151_758_892L,
            sha256 = "4f0a02db66914b3760b144cebc004e65dd4d1aeef43379f2b058849e74002490",
            downloadUrl = "$BASE_URL/vits-vctk.tar.bz2",
            estimatedMemoryMb = 210,
            licenseId = "MPL-2.0",
            licenseUrl = "https://www.mozilla.org/en-US/MPL/2.0/",
            description = "Classic 109-speaker English VITS lexicon model (lexicon.txt-backed).",
            speakers = vctkFeaturedSpeakers
        ),

        // --- Kokoro Neural TTS Family ---
        CatalogModelSpec(
            id = "kokoro-int8-en-v0_19",
            name = "Kokoro English v0.19 (11 Voices · Int8)",
            family = "Kokoro",
            version = "v0.19-int8",
            engineType = ModelEngineType.KOKORO,
            language = "en",
            localeTag = "en-US/GB",
            gender = VoiceGender.MULTI,
            speakerName = "11 US/UK Voices (Bella, Adam, Emma...)",
            speakerId = 1,
            speakerCount = 11,
            sampleRateHz = 24000,
            quantization = "int8",
            sizeBytes = 103_248_205L,
            sha256 = "c9f0dd393615805b0bab050c340834d5e684e732aec91c0e860cd30e982c08bd",
            downloadUrl = "$BASE_URL/kokoro-int8-en-v0_19.tar.bz2",
            estimatedMemoryMb = 185,
            licenseId = "Apache-2.0",
            licenseUrl = "https://huggingface.co/hexgrad/Kokoro-82M",
            description = "82M-parameter expressive neural audiobook model with 11 US & UK English voices.",
            speakers = kokoroEnglishSpeakers.map { (sid, pair) ->
                SpeakerOption(sid, pair.first, "en", pair.second)
            }
        ),
        CatalogModelSpec(
            id = "kokoro-int8-multi-lang-v1_1",
            name = "Kokoro Multi-Lang v1.1 (103 Voices ZH+EN · Int8)",
            family = "Kokoro",
            version = "v1.1-int8",
            engineType = ModelEngineType.KOKORO,
            language = "en",
            localeTag = "zh-en",
            supportedLanguages = listOf("en", "zh"),
            gender = VoiceGender.MULTI,
            speakerName = "af_maple, af_sol, bf_vale + 100 ZH/EN",
            speakerId = 0,
            speakerCount = 103,
            sampleRateHz = 24000,
            quantization = "int8",
            sizeBytes = 147_052_523L,
            sha256 = "259c9c8bc906d6078e4e0570421885dabb68b539c2f970fcbb890a58eeaf3e9c",
            downloadUrl = "$BASE_URL/kokoro-int8-multi-lang-v1_1.tar.bz2",
            estimatedMemoryMb = 230,
            licenseId = "Apache-2.0",
            licenseUrl = "https://huggingface.co/hexgrad/Kokoro-82M-v1.1-zh",
            description = "Bilingual Kokoro v1.1 supporting 103 English and Chinese-accented speakers for Pinyin/Xianxia prose.",
            speakers = kokoroMultiLangSpeakers
        ),

        // --- Kitten Nano TTS ---
        CatalogModelSpec(
            id = "kitten-nano-en-v0_8-int8",
            name = "Kitten Nano v0.8 (8 Voices · Int8)",
            family = "Kitten",
            version = "v0.8-int8",
            engineType = ModelEngineType.KITTEN,
            language = "en",
            localeTag = "en-US",
            gender = VoiceGender.MULTI,
            speakerName = "8 Expressive English Voices",
            speakerId = 1,
            speakerCount = 8,
            sampleRateHz = 24000,
            quantization = "int8",
            sizeBytes = 31_220_690L,
            sha256 = "6fa5be852612ce761094ba74ee6123b4fc4acfefa79bf64dc63acae4a83af2fd",
            downloadUrl = "$BASE_URL/kitten-nano-en-v0_8-int8.tar.bz2",
            estimatedMemoryMb = 85,
            licenseId = "Apache-2.0",
            licenseUrl = "https://huggingface.co/KittenML/kitten-tts-nano-0.8",
            description = "Ultra-lightweight 30 MB KittenTTS v0.8 with 4 male + 4 female expressive speakers.",
            speakers = kittenSpeakers
        ),

        // --- Matcha TTS (Acoustic + Mandatory Vocos 22kHz Vocoder Dependency) ---
        CatalogModelSpec(
            id = "matcha-icefall-en_US-ljspeech",
            name = "Matcha LJSpeech (English US + Vocos)",
            family = "Matcha",
            version = "v1-fp32",
            engineType = ModelEngineType.MATCHA,
            language = "en",
            localeTag = "en-US",
            gender = VoiceGender.FEMALE,
            speakerName = "LJSpeech (Female)",
            speakerId = 0,
            speakerCount = 1,
            sampleRateHz = 22050,
            quantization = "fp32",
            sizeBytes = 76_764_067L,
            sha256 = "cff849fee69d7d3b22e0b0267aa6b863e32d05039a1eca963765a314a73450c0",
            downloadUrl = "$BASE_URL/matcha-icefall-en_US-ljspeech.tar.bz2",
            dependencies = listOf(vocos22kUnivDependency),
            estimatedMemoryMb = 195,
            licenseId = "Apache-2.0",
            licenseUrl = "https://github.com/k2-fsa/icefall",
            description = "Flow-matching Matcha acoustic model paired automatically with vocos-22khz-univ.onnx."
        ),
        CatalogModelSpec(
            id = "matcha-icefall-zh-en",
            name = "Matcha Bilingual (ZH+EN + Vocos)",
            family = "Matcha",
            version = "v1-fp32",
            engineType = ModelEngineType.MATCHA,
            language = "en",
            localeTag = "zh-en",
            supportedLanguages = listOf("en", "zh"),
            gender = VoiceGender.FEMALE,
            speakerName = "Bilingual ZH+EN (Female)",
            speakerId = 0,
            speakerCount = 1,
            sampleRateHz = 22050,
            quantization = "fp32",
            sizeBytes = 79_033_838L,
            sha256 = "271b804af570400d3bcdcb53bf6e53cc9f75180ee763b9f13eb5eaf2b0d086ef",
            downloadUrl = "$BASE_URL/matcha-icefall-zh-en.tar.bz2",
            dependencies = listOf(vocos22kUnivDependency),
            estimatedMemoryMb = 210,
            licenseId = "Apache-2.0",
            licenseUrl = "https://github.com/k2-fsa/icefall",
            description = "Mixed Mandarin/English flow-matching Matcha model with automatic Vocos 22kHz vocoder download."
        ),

        // --- Supertonic 3 (Multilingual 31 Languages including English & Hindi) ---
        CatalogModelSpec(
            id = "sherpa-onnx-supertonic-3-tts-int8-2026-05-11",
            name = "Supertonic 3 Multilingual (31 Langs EN/HI · Int8)",
            family = "Supertonic 3",
            version = "3-int8-2026-05-11",
            engineType = ModelEngineType.SUPERTONIC,
            language = "multi",
            localeTag = "multi (en, hi, +29)",
            supportedLanguages = listOf("en", "hi", "ko", "ja", "es", "fr", "de", "pt", "it", "ru", "ar"),
            gender = VoiceGender.MULTI,
            speakerName = "10 Presets (31 Languages)",
            speakerId = 0,
            speakerCount = 10,
            sampleRateHz = 44100,
            quantization = "int8",
            sizeBytes = 128_774_318L,
            sha256 = "82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427",
            downloadUrl = "$BASE_URL/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2",
            estimatedMemoryMb = 220,
            licenseId = "OpenRAIL-M",
            licenseUrl = "https://huggingface.co/Supertone/supertonic-3/blob/main/LICENSE",
            description = "Supertone Supertonic 3 int8 model supporting 31 languages (including English & Hindi) with 10 presets.",
            speakers = supertonicSpeakers
        ),

        // --- Hindi Piper Voices ---
        CatalogModelSpec(
            id = "vits-piper-hi_IN-priyamvada-medium-int8",
            name = "Priyamvada (Hindi · Int8)",
            family = "Piper VITS",
            version = "medium-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "hi",
            localeTag = "hi-IN",
            gender = VoiceGender.FEMALE,
            speakerName = "Priyamvada (Female)",
            sizeBytes = 21_097_319L,
            sha256 = "2997c7bbc211e524af83dfdffe7712942f10bd76c079a526af2e09d1f36a92f2",
            downloadUrl = "$BASE_URL/vits-piper-hi_IN-priyamvada-medium-int8.tar.bz2",
            estimatedMemoryMb = 72,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "Natural Hindi female narrator (Devanagari VITS-Piper int8).",
            isDefaultRecommended = true
        ),
        CatalogModelSpec(
            id = "vits-piper-hi_IN-pratham-medium-int8",
            name = "Pratham (Hindi · Int8)",
            family = "Piper VITS",
            version = "medium-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "hi",
            localeTag = "hi-IN",
            gender = VoiceGender.MALE,
            speakerName = "Pratham (Male)",
            sizeBytes = 20_987_965L,
            sha256 = "20f568c56207c13b9a0d9478aec8b7d1449122e618aeebc7211f6abc942b58b7",
            downloadUrl = "$BASE_URL/vits-piper-hi_IN-pratham-medium-int8.tar.bz2",
            estimatedMemoryMb = 72,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "Balanced Hindi male narrator (Devanagari VITS-Piper int8).",
            isDefaultRecommended = true
        ),
        CatalogModelSpec(
            id = "vits-piper-hi_IN-rohan-medium-int8",
            name = "Rohan (Hindi · Int8)",
            family = "Piper VITS",
            version = "medium-int8",
            engineType = ModelEngineType.VITS_PIPER,
            language = "hi",
            localeTag = "hi-IN",
            gender = VoiceGender.MALE,
            speakerName = "Rohan (Male)",
            sizeBytes = 21_064_499L,
            sha256 = "b306822fe16516d3c882e070a7205d781524bd9e8f2d121c3da3e504afe20e05",
            downloadUrl = "$BASE_URL/vits-piper-hi_IN-rohan-medium-int8.tar.bz2",
            estimatedMemoryMb = 72,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "Alternative Hindi male narrator voice (VITS-Piper int8)."
        ),

        // --- Full-Precision Piper Legacy Alternatives (Preserved for compatibility) ---
        CatalogModelSpec(
            id = "vits-piper-en_US-lessac-medium",
            name = "Lessac Full Precision (English US)",
            family = "Piper VITS",
            version = "medium-fp32",
            engineType = ModelEngineType.VITS_PIPER,
            language = "en",
            localeTag = "en-US",
            gender = VoiceGender.FEMALE,
            speakerName = "Lessac FP32 (Female)",
            quantization = "fp32",
            sizeBytes = 67_230_653L,
            sha256 = "9e3febfacf0abf4270172d2958bcec246032b7e88efc2720840cc80c93de334e",
            downloadUrl = "$BASE_URL/vits-piper-en_US-lessac-medium.tar.bz2",
            estimatedMemoryMb = 140,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "Full-precision fp32 Lessac US Female voice model."
        ),
        CatalogModelSpec(
            id = "vits-piper-hi_IN-priyamvada-medium",
            name = "Priyamvada Full Precision (Hindi)",
            family = "Piper VITS",
            version = "medium-fp32",
            engineType = ModelEngineType.VITS_PIPER,
            language = "hi",
            localeTag = "hi-IN",
            gender = VoiceGender.FEMALE,
            speakerName = "Priyamvada FP32 (Female)",
            quantization = "fp32",
            sizeBytes = 67_240_610L,
            sha256 = "399d91cc97eb288725633261f26b715f9a971e3bf7ec4fa1d7910cd0080d37eb",
            downloadUrl = "$BASE_URL/vits-piper-hi_IN-priyamvada-medium.tar.bz2",
            estimatedMemoryMb = 140,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "Full-precision fp32 Hindi female voice model."
        ),
        CatalogModelSpec(
            id = "vits-piper-hi_IN-pratham-medium",
            name = "Pratham Full Precision (Hindi)",
            family = "Piper VITS",
            version = "medium-fp32",
            engineType = ModelEngineType.VITS_PIPER,
            language = "hi",
            localeTag = "hi-IN",
            gender = VoiceGender.MALE,
            speakerName = "Pratham FP32 (Male)",
            quantization = "fp32",
            sizeBytes = 67_238_438L,
            sha256 = "2084d321e1d2752f2b64ed3012ba27751df01a80da46f52920098cdcb7e35648",
            downloadUrl = "$BASE_URL/vits-piper-hi_IN-pratham-medium.tar.bz2",
            estimatedMemoryMb = 140,
            licenseId = "MIT",
            licenseUrl = PIPER_LICENSE_URL,
            description = "Full-precision fp32 Hindi male voice model."
        ),

        // --- Experimental Zero-Shot / Cloning Engines ---
        CatalogModelSpec(
            id = "sherpa-onnx-zipvoice-distill-int8-zh-en-emilia",
            name = "ZipVoice Distill ZH-EN (+ Vocos 24kHz · Experimental)",
            family = "ZipVoice (Experimental)",
            version = "distill-int8",
            engineType = ModelEngineType.ZIPVOICE,
            language = "en",
            localeTag = "zh-en",
            supportedLanguages = listOf("en", "zh"),
            gender = VoiceGender.MULTI,
            speakerName = "Zero-Shot Reference Prompt",
            speakerCount = 1,
            sampleRateHz = 24000,
            quantization = "int8",
            sizeBytes = 109_162_785L,
            sha256 = "77219c8b40f4ee8d73a7f902305ff6c1128ef9b54461c41b4ca6ed890b6c2803",
            downloadUrl = "$BASE_URL/sherpa-onnx-zipvoice-distill-int8-zh-en-emilia.tar.bz2",
            dependencies = listOf(vocos24kDependency),
            estimatedMemoryMb = 260,
            licenseId = "Apache-2.0",
            licenseUrl = "https://github.com/k2-fsa/ZipVoice",
            description = "Experimental zero-shot bilingual flow-matching model requiring reference prompt audio + text.",
            isExperimental = true
        ),
        CatalogModelSpec(
            id = "sherpa-onnx-pocket-tts-int8-2026-01-26",
            name = "Pocket TTS Int8 (Zero-Shot · Experimental)",
            family = "Pocket TTS (Experimental)",
            version = "int8-2026-01-26",
            engineType = ModelEngineType.POCKET,
            language = "en",
            localeTag = "en-US",
            gender = VoiceGender.MULTI,
            speakerName = "Zero-Shot Reference Clip",
            speakerCount = 1,
            sampleRateHz = 24000,
            quantization = "int8",
            sizeBytes = 98_337_865L,
            sha256 = "f4da7c7bd465f7b91e89191487fe90504396a51d6f0bcf94d0787633e2657293",
            downloadUrl = "$BASE_URL/sherpa-onnx-pocket-tts-int8-2026-01-26.tar.bz2",
            estimatedMemoryMb = 250,
            licenseId = "Apache-2.0",
            licenseUrl = "https://github.com/k2-fsa/sherpa-onnx",
            description = "Experimental zero-shot PocketTTS int8 model using bundled/custom reference audio clips.",
            isExperimental = true
        )
    )

    val defaultNarratorProfiles: List<VoiceProfileRecord> = listOf(
        VoiceProfileRecord(
            id = "female",
            displayName = "Female Narrator",
            gender = VoiceGender.FEMALE,
            englishModelId = "vits-piper-en_US-lessac-medium-int8",
            englishSpeakerId = 0,
            hindiModelId = "vits-piper-hi_IN-priyamvada-medium-int8",
            hindiSpeakerId = 0,
            speed = 1.0f,
            pitch = 1.0f,
            updatedAt = 0L
        ),
        VoiceProfileRecord(
            id = "male",
            displayName = "Male Narrator",
            gender = VoiceGender.MALE,
            englishModelId = "vits-piper-en_US-joe-medium-int8",
            englishSpeakerId = 0,
            hindiModelId = "vits-piper-hi_IN-pratham-medium-int8",
            hindiSpeakerId = 0,
            speed = 1.0f,
            pitch = 1.0f,
            updatedAt = 0L
        )
    )

    fun findSpec(modelId: String): CatalogModelSpec? = models.firstOrNull { it.id == modelId }

    fun speakerOptionsFor(modelId: String): List<SpeakerOption> {
        val spec = findSpec(modelId) ?: return listOf(SpeakerOption(0, "Default Voice", "en", VoiceGender.FEMALE))
        if (spec.speakers.isNotEmpty()) return spec.speakers
        return listOf(SpeakerOption(spec.speakerId, spec.speakerName, spec.language, spec.gender))
    }
}
