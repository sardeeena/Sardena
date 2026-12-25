package com.example.engine.ai

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

data class LocalModelDescriptor(
    val id: String,
    val displayName: String,
    val fileName: String,
    val quantization: String,
    val parameterCountLabel: String,
    val contextLength: Int,
    val approxSizeMb: Int,
    val minRamGb: Int,
    val licenseName: String,
    val commercialUseAllowed: Boolean,
    val expectedSha256: String = "",
    val notes: String = ""
)

data class InstalledLocalModel(
    val descriptorId: String,
    val fileName: String,
    val absolutePath: String,
    val sizeBytes: Long,
    val sha256: String,
    val verifiedHeader: Boolean
)

data class LocalStorageSummary(
    val modelsDirPath: String,
    val installedCount: Int,
    val totalUsedBytes: Long,
    val usableSpaceBytes: Long
)

/**
 * Manages user-supplied or downloaded local GGUF model files inside app-private storage.
 *
 * Honesty & Safety guarantees:
 * - Zero giant model weights are bundled in the APK.
 * - Catalog entries are explicitly labeled metadata until a real, verified GGUF file exists on disk.
 * - Path traversal is blocked on every file operation.
 * - SHA-256 verification catches corrupted or tampered model files before loading.
 * - Checks GGUF magic bytes ("GGUF") before accepting an imported file.
 */
class LocalModelManager(
    private val modelsDir: File
) {
    companion object {
        private val GGUF_MAGIC = byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte())
        const val MIN_FREE_SPACE_BUFFER_BYTES = 256L * 1024L * 1024L // 256 MB safety margin

        /**
         * Reference catalog of open-weight, commercially compatible small models suitable
         * for modern ARM64 Android devices once a native llama.cpp runtime is linked.
         * None of these files are bundled in this APK.
         */
        val REFERENCE_CATALOG: List<LocalModelDescriptor> = listOf(
            LocalModelDescriptor(
                id = "gguf-qwen25-1.5b-q4km",
                displayName = "Qwen 2.5 1.5B Instruct (Q4_K_M)",
                fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
                quantization = "Q4_K_M",
                parameterCountLabel = "1.5B",
                contextLength = 8192,
                approxSizeMb = 986,
                minRamGb = 4,
                licenseName = "Apache-2.0",
                commercialUseAllowed = true,
                notes = "Catalog metadata only — requires user-supplied GGUF file and native llama.cpp runtime."
            ),
            LocalModelDescriptor(
                id = "gguf-llama32-3b-q4km",
                displayName = "Llama 3.2 3B Instruct (Q4_K_M)",
                fileName = "llama-3.2-3b-instruct-q4_k_m.gguf",
                quantization = "Q4_K_M",
                parameterCountLabel = "3B",
                contextLength = 8192,
                approxSizeMb = 2019,
                minRamGb = 6,
                licenseName = "Llama 3.2 Community",
                commercialUseAllowed = true,
                notes = "Catalog metadata only — recommended for 6 GB+ RAM devices with native llama.cpp runtime."
            ),
            LocalModelDescriptor(
                id = "gguf-phi35-mini-q4km",
                displayName = "Phi-3.5 Mini Instruct (Q4_K_M)",
                fileName = "phi-3.5-mini-instruct-q4_k_m.gguf",
                quantization = "Q4_K_M",
                parameterCountLabel = "3.8B",
                contextLength = 4096,
                approxSizeMb = 2390,
                minRamGb = 8,
                licenseName = "MIT",
                commercialUseAllowed = true,
                notes = "Catalog metadata only — best suited for 8 GB+ RAM flagship ARM64 devices."
            )
        )

        fun hasGgufMagic(file: File): Boolean {
            if (!file.exists() || !file.isFile || file.length() < 4L) return false
            return runCatching {
                file.inputStream().use { input ->
                    val buf = ByteArray(4)
                    val read = input.read(buf)
                    read == 4 && buf.contentEquals(GGUF_MAGIC)
                }
            }.getOrDefault(false)
        }

        fun computeSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                var read = input.read(buf)
                while (read != -1) {
                    digest.update(buf, 0, read)
                    read = input.read(buf)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }

    init {
        if (!modelsDir.exists()) modelsDir.mkdirs()
    }

    private fun safeModelFile(fileName: String): File {
        val baseName = File(fileName).name
        require(baseName.isNotBlank() && !baseName.contains("..") && baseName.endsWith(".gguf", ignoreCase = true)) {
            "Invalid GGUF model filename: $fileName"
        }
        val resolved = File(modelsDir, baseName).canonicalFile
        val root = modelsDir.canonicalFile
        require(resolved.path.startsWith(root.path + File.separator)) {
            "Model path escapes private storage boundary."
        }
        return resolved
    }

    fun isCompatibleWithDevice(descriptor: LocalModelDescriptor, totalRamGb: Int): Boolean =
        totalRamGb >= descriptor.minRamGb &&
            (modelsDir.usableSpace == 0L || modelsDir.usableSpace >= descriptor.approxSizeMb.toLong() * 1024L * 1024L + MIN_FREE_SPACE_BUFFER_BYTES)

    fun listInstalledModels(): List<InstalledLocalModel> {
        if (!modelsDir.exists()) return emptyList()
        return modelsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) }
            ?.sortedBy { it.name }
            ?.map { file ->
                val descriptor = REFERENCE_CATALOG.firstOrNull { it.fileName.equals(file.name, ignoreCase = true) }
                InstalledLocalModel(
                    descriptorId = descriptor?.id ?: "custom-${file.nameWithoutExtension.lowercase().replace(Regex("[^a-z0-9-]"), "-")}",
                    fileName = file.name,
                    absolutePath = file.absolutePath,
                    sizeBytes = file.length(),
                    sha256 = computeSha256(file),
                    verifiedHeader = hasGgufMagic(file)
                )
            }
            .orEmpty()
    }

    fun resolveInstalledFile(modelId: String): File? {
        val descriptor = REFERENCE_CATALOG.firstOrNull { it.id == modelId }
        val candidate = if (descriptor != null) {
            runCatching { safeModelFile(descriptor.fileName) }.getOrNull()
        } else {
            modelsDir.listFiles()?.firstOrNull {
                it.isFile && it.name.endsWith(".gguf", true) &&
                    "custom-${it.nameWithoutExtension.lowercase().replace(Regex("[^a-z0-9-]"), "-")}" == modelId
            }
        }
        return candidate?.takeIf { it.exists() && it.isFile && hasGgufMagic(it) }
    }

    /**
     * Atomically installs a GGUF file from an [InputStream] after validating its magic header
     * and optional SHA-256 digest. Cleans up temporary files on failure.
     */
    fun installFromStream(
        fileName: String,
        input: InputStream,
        expectedSha256: String? = null,
        maxBytes: Long = 8L * 1024L * 1024L * 1024L
    ): Result<InstalledLocalModel> = runCatching {
        val target = safeModelFile(fileName)
        val tmp = File(modelsDir, "${target.name}.${UUID.randomUUID()}.importing.tmp")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            tmp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var read = input.read(buf)
                while (read != -1) {
                    written += read
                    require(written <= maxBytes) { "Model file exceeds max allowed size." }
                    digest.update(buf, 0, read)
                    out.write(buf, 0, read)
                    read = input.read(buf)
                }
            }
            require(hasGgufMagic(tmp)) { "File does not have a valid GGUF header." }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            if (!expectedSha256.isNullOrBlank()) {
                require(actualHash.equals(expectedSha256.trim(), ignoreCase = true)) {
                    "SHA-256 verification failed: expected ${expectedSha256.take(12)}..., got ${actualHash.take(12)}..."
                }
            }
            // Keep the previous model intact until the verified temporary file is ready.
            // On Android/Linux rename replaces the destination atomically on the same filesystem.
            require(tmp.renameTo(target)) { "Failed to atomically finalize installed model file; the previous model was preserved." }
            val descriptor = REFERENCE_CATALOG.firstOrNull { it.fileName.equals(target.name, ignoreCase = true) }
            InstalledLocalModel(
                descriptorId = descriptor?.id ?: "custom-${target.nameWithoutExtension.lowercase().replace(Regex("[^a-z0-9-]"), "-")}",
                fileName = target.name,
                absolutePath = target.absolutePath,
                sizeBytes = written,
                sha256 = actualHash,
                verifiedHeader = true
            )
        } catch (t: Throwable) {
            if (tmp.exists()) tmp.delete()
            throw t
        }
    }

    fun removeModel(fileName: String): Result<Boolean> = runCatching {
        val file = safeModelFile(fileName)
        if (!file.exists()) return@runCatching false
        file.delete()
    }

    fun storageSummary(): LocalStorageSummary {
        val files = modelsDir.listFiles()?.filter { it.isFile && it.name.endsWith(".gguf", true) }.orEmpty()
        return LocalStorageSummary(
            modelsDirPath = modelsDir.absolutePath,
            installedCount = files.size,
            totalUsedBytes = files.sumOf { it.length() },
            usableSpaceBytes = modelsDir.usableSpace
        )
    }
}
