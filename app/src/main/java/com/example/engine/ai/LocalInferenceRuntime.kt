package com.example.engine.ai

import android.app.ActivityManager
import android.content.Context
import com.example.data.db.AiModelEntity
import com.example.data.db.ExecutionOrigin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Explicit runtime origin taxonomy distinguishing:
 * - REAL_LOCAL_LLM: On-device llama.cpp/GGUF inference executing locally.
 * - REMOTE_LLM: External HTTPS or loopback OpenAI-compatible HTTP LLM server.
 * - DETERMINISTIC_OFFLINE: Built-in non-LLM workflow template engine.
 */
enum class InferenceBackendKind {
    REAL_LOCAL_LLM,
    REMOTE_LLM,
    DETERMINISTIC_OFFLINE
}

data class LocalInferenceParams(
    val contextLength: Int = 4096,
    val maxTokens: Int = 512,
    val temperature: Float = 0.3f,
    val threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 6),
    val timeoutMs: Long = 90_000L
) {
    fun normalized(): LocalInferenceParams = copy(
        contextLength = contextLength.coerceIn(512, 32_768),
        maxTokens = maxTokens.coerceIn(32, 4096),
        temperature = temperature.coerceIn(0f, 1.5f),
        threads = threads.coerceIn(1, 8),
        timeoutMs = timeoutMs.coerceIn(5_000L, 300_000L)
    )
}

data class LocalRuntimeAvailability(
    val nativeLibraryLoaded: Boolean,
    val backendName: String,
    val supportedQuantizations: List<String>,
    val availableMemoryMb: Long,
    val lowMemoryDetected: Boolean,
    val detail: String
)

/**
 * Honest contract for a native on-device GGUF inference runtime (e.g. llama.cpp JNI).
 * Implementations must NEVER fabricate tokens when the native `.so` library or model file is absent.
 */
interface LocalInferenceRuntime {
    fun checkAvailability(context: Context? = null): LocalRuntimeAvailability
    suspend fun loadModel(modelFile: File, params: LocalInferenceParams): Result<Unit>
    suspend fun unloadModel()
    fun loadedModelPath(): String?
    fun streamCompletion(prompt: String, systemPrompt: String, params: LocalInferenceParams): Flow<String>
    suspend fun complete(prompt: String, systemPrompt: String, params: LocalInferenceParams): Result<String>
}

/**
 * Safe runtime bridge checking for a genuinely packaged native `libsardena_llama.so`.
 * In cloud builds without Android NDK/CMake, this honestly reports unavailable and
 * refuses to pretend offline templates are local LLM outputs.
 */
class LlamaCppJniRuntime(
    private val context: Context? = null,
    private val nativeLoader: () -> Boolean = { defaultTryLoadNativeLibrary() }
) : LocalInferenceRuntime {

    private val loadMutex = Mutex()
    private val cancelled = AtomicBoolean(false)
    @Volatile private var activeModelPath: String? = null
    @Volatile private var nativeLoaded: Boolean? = null

    private fun isNativeAvailable(): Boolean {
        nativeLoaded?.let { return it }
        val loaded = runCatching { nativeLoader() }.getOrDefault(false)
        nativeLoaded = loaded
        return loaded
    }

    override fun checkAvailability(context: Context?): LocalRuntimeAvailability {
        val ctx = context ?: this.context
        val (availMb, isLowMem) = readMemoryState(ctx)
        val hasLib = isNativeAvailable()
        return LocalRuntimeAvailability(
            nativeLibraryLoaded = hasLib,
            backendName = if (hasLib) "llama.cpp (JNI)" else "llama.cpp JNI (not compiled in APK)",
            supportedQuantizations = listOf("Q4_K_M", "Q5_K_M", "Q6_K", "Q8_0"),
            availableMemoryMb = availMb,
            lowMemoryDetected = isLowMem,
            detail = if (hasLib) {
                "Native llama.cpp library loaded. Load a verified GGUF model to run on-device inference."
            } else {
                LlamaCppNativeContract.STATUS_NOTE
            }
        )
    }

    override suspend fun loadModel(modelFile: File, params: LocalInferenceParams): Result<Unit> = loadMutex.withLock {
        withContext(Dispatchers.IO) {
            if (!isNativeAvailable()) {
                return@withContext Result.failure(
                    UnsupportedOperationException("Native llama.cpp library is not bundled in this build.")
                )
            }
            if (!modelFile.exists() || !modelFile.isFile || modelFile.length() < 1024L) {
                return@withContext Result.failure(
                    IllegalArgumentException("GGUF model file is missing or incomplete: ${modelFile.name}")
                )
            }
            val (_, isLowMem) = readMemoryState(context)
            if (isLowMem) {
                return@withContext Result.failure(
                    IllegalStateException("Device reports low memory; refusing to load local GGUF model.")
                )
            }
            // Enforce single-model-in-memory invariant before switching models
            if (activeModelPath != null && activeModelPath != modelFile.canonicalPath) {
                activeModelPath = null
            }
            Result.failure(
                UnsupportedOperationException(
                    "Native JNI bindings for libsardena_llama.so are not linked in this build artifact."
                )
            )
        }
    }

    override suspend fun unloadModel() {
        loadMutex.withLock {
            cancelled.set(true)
            activeModelPath = null
        }
    }

    override fun loadedModelPath(): String? = activeModelPath

    override fun streamCompletion(
        prompt: String,
        systemPrompt: String,
        params: LocalInferenceParams
    ): Flow<String> = flow {
        if (!isNativeAvailable() || activeModelPath == null) {
            throw UnsupportedOperationException(
                "No native llama.cpp runtime and loaded GGUF model available in this build."
            )
        }
        throw UnsupportedOperationException(
            "Native streaming completion requires compiling libsardena_llama.so with Android NDK/CMake."
        )
    }

    override suspend fun complete(
        prompt: String,
        systemPrompt: String,
        params: LocalInferenceParams
    ): Result<String> {
        val safeParams = params.normalized()
        cancelled.set(false)
        return try {
            withTimeout(safeParams.timeoutMs) {
                val sb = StringBuilder()
                streamCompletion(prompt, systemPrompt, safeParams).collect { chunk ->
                    if (cancelled.get()) throw CancellationException("Local inference cancelled by caller.")
                    sb.append(chunk)
                }
                Result.success(sb.toString())
            }
        } catch (ce: CancellationException) {
            Result.failure(ce)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    companion object {
        private const val NATIVE_LIB_NAME = "sardena_llama"

        private fun defaultTryLoadNativeLibrary(): Boolean = try {
            System.loadLibrary(NATIVE_LIB_NAME)
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        } catch (_: SecurityException) {
            false
        }

        internal fun readMemoryState(context: Context?): Pair<Long, Boolean> {
            val am = context?.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val info = ActivityManager.MemoryInfo()
                am.getMemoryInfo(info)
                return (info.availMem / (1024L * 1024L)) to info.lowMemory
            }
            val rt = Runtime.getRuntime()
            val freeMb = (rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())) / (1024L * 1024L)
            return freeMb.coerceAtLeast(0L) to (freeMb < 256L)
        }
    }
}

/**
 * AiProvider adapter wrapping a [LocalInferenceRuntime] with single-model load enforcement,
 * honest failure reporting, and accurate ExecutionOrigin labeling.
 */
class LocalGgufAiProvider(
    private val runtime: LocalInferenceRuntime,
    private val modelManager: LocalModelManager,
    override val providerId: String = "prov-local-gguf",
    override val providerLabel: String = "On-Device GGUF (llama.cpp)"
) : AiProvider {

    suspend fun testConnection(): ProviderHealthResult {
        val status = runtime.checkAvailability()
        return if (status.nativeLibraryLoaded) {
            val installed = modelManager.listInstalledModels()
            ProviderHealthResult(
                status = if (installed.isNotEmpty()) "HEALTHY" else "UNREACHABLE",
                message = if (installed.isNotEmpty()) {
                    "Native runtime ready with ${installed.size} installed GGUF model(s)."
                } else {
                    "Native runtime loaded, but no verified GGUF model files are installed yet."
                },
                availableModels = installed.map { it.descriptorId },
                modelAvailable = installed.isNotEmpty()
            )
        } else {
            ProviderHealthResult(
                status = "UNREACHABLE",
                message = status.detail,
                modelAvailable = false
            )
        }
    }

    override suspend fun generate(request: AiRequest, model: AiModelEntity): AiResponse {
        val availability = runtime.checkAvailability()
        if (!availability.nativeLibraryLoaded) {
            return AiResponse.Failure(
                message = "Local GGUF runtime unavailable: ${availability.detail}",
                recoverable = false
            )
        }
        val modelFile = modelManager.resolveInstalledFile(model.id)
            ?: return AiResponse.Failure(
                message = "Model '${model.name}' is not installed locally. Import or download a verified GGUF file first.",
                recoverable = false
            )

        val params = LocalInferenceParams(
            maxTokens = request.maxTokens,
            temperature = request.temperature
        )
        val started = System.currentTimeMillis()
        val loadRes = runtime.loadModel(modelFile, params)
        if (loadRes.isFailure) {
            return AiResponse.Failure(
                message = loadRes.exceptionOrNull()?.message ?: "Failed to load local model.",
                recoverable = false
            )
        }
        val completion = runtime.complete(request.userPrompt, request.systemPrompt, params)
        val duration = (System.currentTimeMillis() - started).coerceAtLeast(1L)
        return completion.fold(
            onSuccess = { text ->
                AiResponse.Success(
                    content = text,
                    modelUsed = model.modelIdentifier,
                    providerId = providerId,
                    providerLabel = providerLabel,
                    executionOrigin = ExecutionOrigin.LLM_GENERATED,
                    promptTokensEst = (request.systemPrompt.length + request.userPrompt.length) / 4,
                    completionTokensEst = text.length / 4,
                    durationMs = duration,
                    isDeterministicFallback = false
                )
            },
            onFailure = { err ->
                AiResponse.Failure(
                    message = err.message ?: "Local GGUF inference failed.",
                    recoverable = false
                )
            }
        )
    }
}
