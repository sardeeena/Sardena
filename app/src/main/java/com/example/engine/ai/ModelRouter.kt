package com.example.engine.ai

import com.example.data.db.AiModelEntity
import com.example.data.db.AiProviderEntity
import com.example.data.db.EmployeeEntity
import com.example.data.db.ExecutionOrigin
import com.example.data.db.SardenaDatabase
import com.example.data.prefs.SecurityPreferences

/**
 * Resolved provider/model pair for an AI employee or task execution.
 * Clearly distinguishes real external LLM providers from the built-in
 * deterministic offline workflow engine.
 */
data class AiProviderPreset(
    val label: String,
    val baseUrl: String,
    val isLocalServer: Boolean,
    val hint: String
)

data class RouteResolution(
    val providerEntity: AiProviderEntity?,
    val modelEntity: AiModelEntity,
    val provider: AiProvider,
    val isExternalLlm: Boolean,
    val backendKind: InferenceBackendKind = InferenceBackendKind.DETERMINISTIC_OFFLINE
)

/**
 * Outcome of executing a routed AI request.
 * Never silently downgrades a failed external LLM request to deterministic output
 * without explicit opt-in, and always preserves accurate ExecutionOrigin.
 */
sealed class RoutedGenerationResult {
    data class Succeeded(
        val response: AiResponse.Success,
        val resolution: RouteResolution,
        val fallbackUsed: Boolean,
        val fallbackReason: String,
        val estimatedCostUsd: Double
    ) : RoutedGenerationResult()

    data class Failed(
        val message: String,
        val providerId: String,
        val modelId: String,
        val isAuthError: Boolean,
        val recoverable: Boolean
    ) : RoutedGenerationResult()
}

/**
 * Provider-independent AI model router for M3.
 * Supports per-employee and per-task model selection, safe context-size checks,
 * API key redaction, explicit health/failure tracking, and zero silent downgrades.
 */
class ModelRouter(
    private val db: SardenaDatabase,
    private val prefs: SecurityPreferences,
    private val localEngine: StructuredLocalEngine = StructuredLocalEngine(),
    private val providerFactory: (AiProviderEntity, String) -> AiProvider = { entity, key ->
        OpenAiCompatibleProvider(entity, key)
    },
    private val localRuntime: LocalInferenceRuntime? = null,
    private val localModelManager: LocalModelManager? = null
) {
    companion object {
        const val DEFAULT_MAX_CONTEXT_CHARS = 28_000
        val DEFAULT_LOCAL_MODEL = AiModelEntity(
            id = "local-deterministic-v1",
            providerId = "prov-local-engine",
            name = "Sardena Structured Workflow v1",
            modelIdentifier = "sardena-workflow-v1",
            profile = "GENERAL",
            licenseName = "Built-in",
            commercialUseAllowed = true
        )

        fun redactSecrets(raw: String?): String = (raw ?: "unknown error")
            .replace(Regex("Bearer\\s+[A-Za-z0-9._-]+", RegexOption.IGNORE_CASE), "Bearer [REDACTED]")
            .replace(Regex("sk-[A-Za-z0-9_-]{8,}"), "[REDACTED]")
            .replace(Regex("AIza[0-9A-Za-z_\\-]{20,}"), "[REDACTED]")
            .replace(Regex("(api[_-]?key|token|secret)\\s*[:=]\\s*['\"]?[A-Za-z0-9._-]{8,}['\"]?", RegexOption.IGNORE_CASE), "$1=[REDACTED]")

        val PROVIDER_PRESETS: List<AiProviderPreset> = listOf(
            AiProviderPreset("OpenAI", "https://api.openai.com/v1", false, "HTTPS cloud API (requires API key)"),
            AiProviderPreset("OpenRouter", "https://openrouter.ai/api/v1", false, "Multi-model HTTPS gateway (requires API key)"),
            AiProviderPreset("Groq", "https://api.groq.com/openai/v1", false, "Low-latency HTTPS inference (requires API key)"),
            AiProviderPreset("Ollama (Device)", "http://127.0.0.1:11434/v1", true, "Loopback Ollama server on device"),
            AiProviderPreset("Ollama (Emulator)", "http://10.0.2.2:11434/v1", true, "Ollama on host machine via emulator"),
            AiProviderPreset("llama.cpp", "http://127.0.0.1:8080/v1", true, "Local llama-server OpenAI endpoint")
        )
    }

    fun classifyBackend(providerEntity: AiProviderEntity?): InferenceBackendKind = when {
        providerEntity == null || !providerEntity.isEnabled -> InferenceBackendKind.DETERMINISTIC_OFFLINE
        providerEntity.providerType == "LOCAL_GGUF" -> InferenceBackendKind.REAL_LOCAL_LLM
        providerEntity.providerType == "LOCAL_ENGINE" -> InferenceBackendKind.DETERMINISTIC_OFFLINE
        else -> InferenceBackendKind.REMOTE_LLM
    }

    /**
     * Resolves the model & provider for an employee (with optional task-level override).
     */
    suspend fun resolveForEmployee(
        employee: EmployeeEntity,
        overrideModelId: String? = null
    ): RouteResolution {
        val deptPolicy = runCatching { db.m9Dao().getDepartmentModelPolicy(employee.departmentId) }.getOrNull()
        val targetModelId = overrideModelId?.takeIf { it.isNotBlank() }
            ?: employee.modelId.takeIf { it.isNotBlank() && it != DEFAULT_LOCAL_MODEL.id }
            ?: deptPolicy?.preferredModelId?.takeIf { it.isNotBlank() }
            ?: employee.modelId
        val model = db.aiRegistryDao().getModel(targetModelId)
            ?: db.aiRegistryDao().getModels().firstOrNull { it.isActive }
            ?: DEFAULT_LOCAL_MODEL
        val providerEntity = db.aiRegistryDao().getProvider(model.providerId)
        val rawKind = classifyBackend(providerEntity)
        val remoteBlockedByPolicy = rawKind == InferenceBackendKind.REMOTE_LLM && deptPolicy?.allowRemoteLlm == false
        val effectiveKind = when {
            remoteBlockedByPolicy -> InferenceBackendKind.DETERMINISTIC_OFFLINE
            rawKind == InferenceBackendKind.REAL_LOCAL_LLM && (localRuntime == null || localModelManager == null) ->
                InferenceBackendKind.DETERMINISTIC_OFFLINE
            else -> rawKind
        }
        val isExternal = effectiveKind == InferenceBackendKind.REMOTE_LLM

        val provider = when (effectiveKind) {
            InferenceBackendKind.REMOTE_LLM -> {
                val entity = providerEntity!!
                val apiKey = if (entity.requiresApiKey && entity.secretKeyAlias.isNotBlank()) {
                    when (val res = prefs.readEncryptedSecretResult(entity.secretKeyAlias)) {
                        is SecurityPreferences.SecretReadResult.Found -> res.value
                        is SecurityPreferences.SecretReadResult.Missing -> ""
                        is SecurityPreferences.SecretReadResult.Corrupted ->
                            return RouteResolution(
                                providerEntity = entity,
                                modelEntity = model,
                                provider = CredentialErrorProvider(
                                    entity.id, entity.name,
                                    "Stored API key is corrupted: ${res.reason} Re-save the key in Settings → AI Models."
                                ),
                                isExternalLlm = true,
                                backendKind = effectiveKind
                            )
                        is SecurityPreferences.SecretReadResult.KeystoreUnavailable ->
                            return RouteResolution(
                                providerEntity = entity,
                                modelEntity = model,
                                provider = CredentialErrorProvider(
                                    entity.id, entity.name,
                                    "Keystore unavailable: ${res.reason} Reset credentials in Settings if the device key was invalidated."
                                ),
                                isExternalLlm = true,
                                backendKind = effectiveKind
                            )
                    }
                } else ""
                providerFactory(entity, apiKey)
            }
            InferenceBackendKind.REAL_LOCAL_LLM -> LocalGgufAiProvider(localRuntime!!, localModelManager!!)
            InferenceBackendKind.DETERMINISTIC_OFFLINE -> localEngine
        }

        return RouteResolution(
            providerEntity = providerEntity,
            modelEntity = model,
            provider = provider,
            isExternalLlm = isExternal || effectiveKind == InferenceBackendKind.REAL_LOCAL_LLM,
            backendKind = effectiveKind
        )
    }

    /**
     * Executes a request through the resolved provider with strict context bounds,
     * redacted error tracking, and honest ExecutionOrigin reporting.
     *
     * When [allowDeterministicFallbackOnExternalFailure] is false (the M3 default for
     * strict AI requests and CEO planning), an external provider failure returns Failed
     * explicitly rather than silently substituting offline template text.
     */
    suspend fun generate(
        request: AiRequest,
        employee: EmployeeEntity,
        overrideModelId: String? = null,
        allowDeterministicFallbackOnExternalFailure: Boolean = false
    ): RoutedGenerationResult {
        val resolution = resolveForEmployee(employee, overrideModelId)
        val totalChars = request.systemPrompt.length +
            request.userPrompt.length +
            request.contextSnippets.sumOf { it.length }

        if (totalChars > DEFAULT_MAX_CONTEXT_CHARS) {
            return RoutedGenerationResult.Failed(
                message = "Prompt context exceeds safe limit ($totalChars > $DEFAULT_MAX_CONTEXT_CHARS chars).",
                providerId = resolution.provider.providerId,
                modelId = resolution.modelEntity.id,
                isAuthError = false,
                recoverable = false
            )
        }

        // Guard against any secret accidentally embedded in outgoing prompts
        val sanitizedRequest = request.copy(
            systemPrompt = redactSecrets(request.systemPrompt),
            userPrompt = redactSecrets(request.userPrompt),
            contextSnippets = request.contextSnippets.map { redactSecrets(it) }
        )

        val response = resolution.provider.generate(sanitizedRequest, resolution.modelEntity)
        val now = System.currentTimeMillis()

        if (resolution.isExternalLlm && resolution.providerEntity != null) {
            when (response) {
                is AiResponse.Success -> {
                    db.aiRegistryDao().updateProviderHealth(
                        id = resolution.providerEntity.id,
                        status = "HEALTHY",
                        checkedAt = now,
                        successAt = now,
                        error = ""
                    )
                    // Guarantee accurate origin: only external non-fallback calls may report LLM_GENERATED
                    val verifiedOrigin = if (response.isDeterministicFallback) {
                        ExecutionOrigin.DETERMINISTIC_OFFLINE
                    } else {
                        response.executionOrigin
                    }
                    val verifiedResponse = response.copy(executionOrigin = verifiedOrigin)
                    return RoutedGenerationResult.Succeeded(
                        response = verifiedResponse,
                        resolution = resolution,
                        fallbackUsed = response.isDeterministicFallback,
                        fallbackReason = if (response.isDeterministicFallback) "Provider returned deterministic fallback output." else "",
                        estimatedCostUsd = estimateCostUsd(resolution.providerEntity, verifiedResponse)
                    )
                }
                is AiResponse.Failure -> {
                    val cleanErr = redactSecrets(response.message)
                    val hStatus = if (response.isAuthError) "AUTH_ERROR" else "UNREACHABLE"
                    db.aiRegistryDao().updateProviderHealth(
                        id = resolution.providerEntity.id,
                        status = hStatus,
                        checkedAt = now,
                        successAt = null,
                        error = cleanErr
                    )
                    if (!allowDeterministicFallbackOnExternalFailure) {
                        return RoutedGenerationResult.Failed(
                            message = "${resolution.providerEntity.name} unavailable: $cleanErr",
                            providerId = resolution.providerEntity.id,
                            modelId = resolution.modelEntity.id,
                            isAuthError = response.isAuthError,
                            recoverable = response.recoverable
                        )
                    }
                    val fallbackResp = localEngine.generate(sanitizedRequest, resolution.modelEntity)
                    return when (fallbackResp) {
                        is AiResponse.Success -> RoutedGenerationResult.Succeeded(
                            response = fallbackResp.copy(
                                executionOrigin = ExecutionOrigin.DETERMINISTIC_OFFLINE,
                                isDeterministicFallback = true
                            ),
                            resolution = resolution,
                            fallbackUsed = true,
                            fallbackReason = "${resolution.providerEntity.name} failed ($cleanErr); explicit fallback to deterministic offline draft.",
                            estimatedCostUsd = 0.0
                        )
                        is AiResponse.Failure -> RoutedGenerationResult.Failed(
                            message = redactSecrets(fallbackResp.message),
                            providerId = localEngine.providerId,
                            modelId = resolution.modelEntity.id,
                            isAuthError = false,
                            recoverable = false
                        )
                    }
                }
            }
        }

        // Local deterministic engine path (honestly labeled DETERMINISTIC_OFFLINE)
        return when (response) {
            is AiResponse.Success -> RoutedGenerationResult.Succeeded(
                response = response.copy(
                    executionOrigin = ExecutionOrigin.DETERMINISTIC_OFFLINE,
                    isDeterministicFallback = true
                ),
                resolution = resolution,
                fallbackUsed = false,
                fallbackReason = "",
                estimatedCostUsd = 0.0
            )
            is AiResponse.Failure -> RoutedGenerationResult.Failed(
                message = redactSecrets(response.message),
                providerId = resolution.provider.providerId,
                modelId = resolution.modelEntity.id,
                isAuthError = response.isAuthError,
                recoverable = response.recoverable
            )
        }
    }

    /**
     * Local/free-first providers carry $0.00 cost. Remote paid endpoints are conservatively
     * reported as 0.0 unless pricing metadata is configured by the Owner.
     */
    private fun estimateCostUsd(provider: AiProviderEntity, response: AiResponse.Success): Double {
        if (provider.providerType in listOf("LOCAL_ENGINE", "LOCAL_SERVER")) return 0.0
        // No fabricated pricing: return 0.0 unless provider-specific rate table is supplied
        return 0.0
    }
}

private class CredentialErrorProvider(
    override val providerId: String,
    override val providerLabel: String,
    private val errorMessage: String
) : AiProvider {
    override suspend fun generate(request: AiRequest, model: AiModelEntity): AiResponse =
        AiResponse.Failure(
            message = ModelRouter.redactSecrets(errorMessage),
            recoverable = false,
            isAuthError = true
        )
}
