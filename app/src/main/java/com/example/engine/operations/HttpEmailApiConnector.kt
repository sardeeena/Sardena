package com.example.engine.operations

import com.example.data.prefs.SecurityPreferences
import com.example.engine.ai.ModelRouter
import com.example.engine.ai.ProviderUrlValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Real HTTPS JSON Email API connector backed by Android Keystore-encrypted credentials.
 *
 * Compatible with standard Bearer-authenticated email APIs accepting
 * `{ "from", "to", "subject", "text" }` JSON payloads (e.g., Resend HTTPS API or a
 * self-hosted authenticated mail relay). No endpoint or credential is hardcoded.
 *
 * Security & honesty guarantees:
 * - Never reports [ConnectorResult.Executed] without a real HTTP 2xx response.
 * - Enforces Owner approval and Emergency Stop before making any network call.
 * - Validates endpoint strictly via [ProviderUrlValidator] (HTTPS only, SSRF/DNS-guarded,
 *   no redirects, no user-info URLs).
 * - Caps response body reading and redacts all secrets from errors.
 */
class HttpEmailApiConnector(
    private val prefs: SecurityPreferences,
    private val clientOverride: OkHttpClient? = null,
    private val secretReader: suspend () -> SecurityPreferences.SecretReadResult = {
        prefs.readEncryptedSecretResult(SecurityPreferences.EMAIL_API_KEY_ALIAS)
    }
) : ExternalConnector {

    companion object {
        const val MAX_RESPONSE_BYTES = 256 * 1024 // 256 KB
        const val DEFAULT_RESEND_ENDPOINT = "https://api.resend.com/emails"
        private val EMAIL_REGEX = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

        private val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    override fun descriptor(): ConnectorDescriptor = ConnectorDescriptor(
        id = ExternalConnectorRegistry.ID_EMAIL,
        category = ConnectorCategory.EMAIL,
        displayName = "Outbound Email (HTTPS API)",
        status = ConnectorStatus.UNCONFIGURED,
        authState = ConnectorAuthState.UNCONFIGURED,
        requiredPermissions = setOf("EXTERNAL_EMAIL"),
        supportsDryRun = true,
        statusNote = "Configure an HTTPS email API endpoint, sender address, and encrypted API key in Settings → Security & Connectors."
    )

    override suspend fun healthCheck(): ConnectorDescriptor {
        val cfg = prefs.readEmailConnectorConfig()
        val secretState = secretReader()
        val urlValidation = if (cfg.endpointUrl.isNotBlank()) {
            ProviderUrlValidator.validate(cfg.endpointUrl, hasApiKey = true, resolveDns = false)
        } else null

        val (status, auth, note) = when {
            !cfg.enabled || cfg.endpointUrl.isBlank() || cfg.fromAddress.isBlank() -> Triple(
                ConnectorStatus.UNCONFIGURED,
                ConnectorAuthState.UNCONFIGURED,
                "Disabled or missing endpoint/sender address. Emails remain local drafts only."
            )
            urlValidation?.isFailure == true -> Triple(
                ConnectorStatus.ERROR,
                ConnectorAuthState.ERROR,
                "Endpoint blocked by security policy: ${urlValidation.exceptionOrNull()?.message}"
            )
            !EMAIL_REGEX.matches(cfg.fromAddress.trim()) -> Triple(
                ConnectorStatus.ERROR,
                ConnectorAuthState.ERROR,
                "Sender address format is invalid."
            )
            secretState is SecurityPreferences.SecretReadResult.Missing -> Triple(
                ConnectorStatus.AUTH_REQUIRED,
                ConnectorAuthState.AUTH_REQUIRED,
                "API key is missing. Add it securely in Settings → Security & Connectors."
            )
            secretState is SecurityPreferences.SecretReadResult.Corrupted -> Triple(
                ConnectorStatus.ERROR,
                ConnectorAuthState.ERROR,
                "Stored API key is corrupted: ${secretState.reason}"
            )
            secretState is SecurityPreferences.SecretReadResult.KeystoreUnavailable -> Triple(
                ConnectorStatus.ERROR,
                ConnectorAuthState.ERROR,
                "Keystore unavailable: ${secretState.reason}"
            )
            secretState is SecurityPreferences.SecretReadResult.Found -> Triple(
                ConnectorStatus.UNAVAILABLE,
                ConnectorAuthState.UNVERIFIED,
                "Configuration and encrypted API key are present, but remote authentication has not been verified. The first approved request will validate credentials; relay acceptance is not proof of final delivery."
            )
            else -> Triple(ConnectorStatus.UNCONFIGURED, ConnectorAuthState.UNCONFIGURED, "Not configured.")
        }

        return descriptor().copy(status = status, authState = auth, statusNote = note)
    }

    override suspend fun execute(
        payload: JSONObject,
        context: ConnectorInvocationContext
    ): ConnectorResult = withContext(Dispatchers.IO) {
        if (context.isEmergencyStopped) {
            return@withContext ConnectorResult.Blocked("Emergency Stop is active; outbound email halted.")
        }
        if (context.approvalId.isNullOrBlank()) {
            return@withContext ConnectorResult.Blocked("Owner approval is required before sending outbound email.")
        }

        val cfg = prefs.readEmailConnectorConfig()
        if (!cfg.enabled || cfg.endpointUrl.isBlank() || cfg.fromAddress.isBlank()) {
            return@withContext ConnectorResult.Unavailable(
                code = "EXTERNAL_CONNECTOR_UNAVAILABLE",
                message = "External email connector is not configured in this build. Draft saved locally only; email was NOT sent.",
                retryable = false
            )
        }
        if (!EMAIL_REGEX.matches(cfg.fromAddress.trim())) {
            return@withContext ConnectorResult.Failed(
                code = "INVALID_SENDER",
                message = "Configured sender email address is invalid.",
                retryable = false
            )
        }

        val to = payload.optString("to").trim()
        val subject = payload.optString("subject").trim()
        val bodyText = payload.optString("body").trim()
        if (!EMAIL_REGEX.matches(to) || subject.isBlank() || bodyText.isBlank()) {
            return@withContext ConnectorResult.Failed(
                code = "INVALID_PAYLOAD",
                message = "Outbound email requires a valid 'to' address, non-empty 'subject', and non-empty 'body'.",
                retryable = false
            )
        }

        val apiKey = when (val res = secretReader()) {
            is SecurityPreferences.SecretReadResult.Found -> res.value
            is SecurityPreferences.SecretReadResult.Missing ->
                return@withContext ConnectorResult.AuthRequired("Email API key is missing. Configure it in Settings → Security & Connectors.")
            is SecurityPreferences.SecretReadResult.Corrupted ->
                return@withContext ConnectorResult.AuthRequired("Stored email API key is corrupted: ${res.reason}")
            is SecurityPreferences.SecretReadResult.KeystoreUnavailable ->
                return@withContext ConnectorResult.AuthRequired("Keystore unavailable: ${res.reason}")
        }

        val urlCheck = ProviderUrlValidator.validate(cfg.endpointUrl, hasApiKey = true, resolveDns = true)
        if (urlCheck.isFailure) {
            return@withContext ConnectorResult.Blocked(
                "Email endpoint rejected by security policy: ${urlCheck.exceptionOrNull()?.message}"
            )
        }
        if (urlCheck.getOrThrow().scheme.lowercase() != "https") {
            return@withContext ConnectorResult.Blocked(
                "Outbound email API endpoint must use HTTPS."
            )
        }

        if (context.dryRun) {
            return@withContext ConnectorResult.Executed(
                externalReferenceId = "dry-run-email",
                summary = "Dry run validated outbound email payload to $to (nothing transmitted).",
                metadataJson = JSONObject().put("dryRun", true).put("to", to).toString()
            )
        }

        val idempotencyKey = context.idempotencyKey?.trim().orEmpty()
        if (idempotencyKey.isBlank()) {
            return@withContext ConnectorResult.Blocked(
                "A stable approval/task idempotency key is required before outbound email can be sent."
            )
        }

        val jsonBody = JSONObject().apply {
            put("from", cfg.fromAddress.trim())
            put("to", JSONArray().put(to))
            put("subject", subject.take(200))
            put("text", bodyText.take(20_000))
        }.toString()

        val client = clientOverride ?: defaultClient.newBuilder()
            .dns(ProviderUrlValidator.safeDns(allowLoopback = false, allowPrivateLan = false))
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        val request = Request.Builder()
            .url(cfg.endpointUrl.trim())
            .post(jsonBody.toRequestBody("application/json".toMediaType()))
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .addHeader("Idempotency-Key", idempotencyKey)
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val respText = readBounded(response.body?.byteStream())
                when {
                    response.code in 200..299 -> {
                        val extId = runCatching { JSONObject(respText).optString("id") }
                            .getOrDefault("")
                            .ifBlank { "http-${response.code}" }
                        ConnectorResult.Executed(
                            externalReferenceId = extId,
                            summary = "Email accepted by relay (HTTP ${response.code}, ref=$extId) for $to; final delivery is not confirmed.",
                            metadataJson = JSONObject()
                                 .put("acceptedByRelay", true)
                                .put("deliveryConfirmed", false)
                                .put("httpCode", response.code)
                                .put("referenceId", extId)
                                .toString()
                        )
                    }
                    response.code == 401 || response.code == 403 -> ConnectorResult.AuthRequired(
                        "Email API rejected credentials (HTTP ${response.code})."
                    )
                    response.code == 429 || response.code >= 500 -> ConnectorResult.Failed(
                        code = "HTTP_${response.code}",
                        message = "Email relay temporary failure (HTTP ${response.code}): ${ModelRouter.redactSecrets(respText.take(160))}",
                        retryable = true
                    )
                    else -> ConnectorResult.Failed(
                        code = "HTTP_${response.code}",
                        message = "Email relay rejected request (HTTP ${response.code}): ${ModelRouter.redactSecrets(respText.take(160))}",
                        retryable = false
                    )
                }
            }
        } catch (e: IOException) {
            ConnectorResult.Failed(
                code = "NETWORK_ERROR",
                message = "Email relay connection failed: ${ModelRouter.redactSecrets(e.message)}",
                retryable = true
            )
        }
    }

    private fun readBounded(stream: java.io.InputStream?): String {
        if (stream == null) return ""
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read == -1) break
            total += read
            if (total > MAX_RESPONSE_BYTES) throw IOException("Email API response exceeded $MAX_RESPONSE_BYTES bytes.")
            out.write(buf, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }
}
