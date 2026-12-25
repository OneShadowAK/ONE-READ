package com.oneread.update

/**
 * Strict Semantic Versioning (SemVer 2.0.0) parser and comparator.
 * Accepts optional leading `v`/`V` prefix and ignores build metadata (`+...`) for precedence.
 */
data class SemanticVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: List<String> = emptyList()
) : Comparable<SemanticVersion> {

    override fun compareTo(other: SemanticVersion): Int {
        val majorCmp = major.compareTo(other.major)
        if (majorCmp != 0) return majorCmp
        val minorCmp = minor.compareTo(other.minor)
        if (minorCmp != 0) return minorCmp
        val patchCmp = patch.compareTo(other.patch)
        if (patchCmp != 0) return patchCmp

        // Stable release has higher precedence than any pre-release of the same version
        if (preRelease.isEmpty() && other.preRelease.isEmpty()) return 0
        if (preRelease.isEmpty()) return 1
        if (other.preRelease.isEmpty()) return -1

        val maxLen = maxOf(preRelease.size, other.preRelease.size)
        for (i in 0 until maxLen) {
            val a = preRelease.getOrNull(i) ?: return -1
            val b = other.preRelease.getOrNull(i) ?: return 1
            if (a == b) continue
            val aNum = a.toLongOrNull()
            val bNum = b.toLongOrNull()
            return when {
                aNum != null && bNum != null -> aNum.compareTo(bNum)
                aNum != null -> -1 // Numeric identifiers always have lower precedence than non-numeric
                bNum != null -> 1
                else -> a.compareTo(b)
            }
        }
        return 0
    }

    override fun toString(): String {
        val base = "$major.$minor.$patch"
        return if (preRelease.isEmpty()) base else "$base-${preRelease.joinToString(".")}"
    }

    companion object {
        private val SEMVER_REGEX = Regex(
            """^[vV]?(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?(?:\+([0-9A-Za-z.-]+))?$"""
        )

        fun parseOrNull(raw: String): SemanticVersion? {
            val trimmed = raw.trim()
            val match = SEMVER_REGEX.matchEntire(trimmed) ?: return null
            val major = match.groupValues[1].toIntOrNull() ?: return null
            val minor = match.groupValues[2].toIntOrNull() ?: return null
            val patch = match.groupValues[3].toIntOrNull() ?: return null
            val pre = match.groupValues[4]
                .takeIf { it.isNotEmpty() }
                ?.split('.')
                ?: emptyList()
            return SemanticVersion(major, minor, patch, pre)
        }

        fun parse(raw: String): SemanticVersion =
            parseOrNull(raw) ?: throw IllegalArgumentException("Invalid semantic version: '$raw'")
    }
}

object UpdateManifestValidator {

    fun isChannelCompatible(manifestChannelRaw: String, preferredChannel: UpdateChannel): Boolean {
        val manifestChannel = when (manifestChannelRaw.trim().uppercase()) {
            "STABLE" -> UpdateChannel.STABLE
            "BETA" -> UpdateChannel.BETA
            else -> return false
        }
        return when (preferredChannel) {
            UpdateChannel.STABLE -> manifestChannel == UpdateChannel.STABLE
            UpdateChannel.BETA -> manifestChannel == UpdateChannel.STABLE || manifestChannel == UpdateChannel.BETA
        }
    }

    fun isNewerVersion(candidateRaw: String, currentRaw: String): Boolean {
        val candidate = SemanticVersion.parseOrNull(candidateRaw) ?: return false
        val current = SemanticVersion.parseOrNull(currentRaw) ?: return false
        return candidate > current
    }

    fun isMandatoryUpdate(manifest: UpdateManifest, currentRaw: String): Boolean {
        if (manifest.mandatory) return true
        val minSupported = manifest.minSupportedVersion?.takeIf { it.isNotBlank() } ?: return false
        val minVer = SemanticVersion.parseOrNull(minSupported) ?: return false
        val currentVer = SemanticVersion.parseOrNull(currentRaw) ?: return false
        return currentVer < minVer
    }

    fun selectBestAsset(
        manifest: UpdateManifest,
        platform: UpdatePlatform,
        arch: String,
        isRunningAsAppImage: Boolean
    ): UpdateAsset? {
        val normalizedArch = normalizeArch(arch)
        val platformAssets = manifest.assets.filter {
            it.platform.equals(platform.id, ignoreCase = true)
        }
        if (platformAssets.isEmpty()) return null

        val archCompatible = platformAssets.filter { asset ->
            val a = normalizeArch(asset.arch)
            a == "universal" || a == normalizedArch
        }.ifEmpty { return null }

        return when (platform) {
            UpdatePlatform.ANDROID -> {
                archCompatible.firstOrNull { it.packageType.equals("apk", ignoreCase = true) && normalizeArch(it.arch) == normalizedArch }
                    ?: archCompatible.firstOrNull { it.packageType.equals("apk", ignoreCase = true) && normalizeArch(it.arch) == "universal" }
                    ?: archCompatible.firstOrNull { it.packageType.equals("apk", ignoreCase = true) }
            }
            UpdatePlatform.LINUX -> {
                if (isRunningAsAppImage) {
                    archCompatible.firstOrNull { it.packageType.equals("appimage", ignoreCase = true) }
                        ?: archCompatible.firstOrNull { it.packageType.equals("tar.gz", ignoreCase = true) }
                } else {
                    archCompatible.firstOrNull { it.packageType.equals("appimage", ignoreCase = true) }
                        ?: archCompatible.firstOrNull { it.packageType.equals("tar.gz", ignoreCase = true) }
                        ?: archCompatible.firstOrNull()
                }
            }
            UpdatePlatform.WINDOWS -> {
                archCompatible.firstOrNull { it.packageType.equals("msi", ignoreCase = true) }
                    ?: archCompatible.firstOrNull { it.packageType.equals("exe", ignoreCase = true) }
                    ?: archCompatible.firstOrNull { it.packageType.equals("zip", ignoreCase = true) }
                    ?: archCompatible.firstOrNull()
            }
        }
    }

    fun normalizeArch(raw: String): String = when (raw.trim().lowercase()) {
        "amd64", "x86_64", "x64" -> "x86_64"
        "aarch64", "arm64", "arm64-v8a" -> "arm64-v8a"
        "armeabi-v7a", "arm", "armv7" -> "armeabi-v7a"
        "universal", "any", "all" -> "universal"
        else -> raw.trim().lowercase()
    }
}
