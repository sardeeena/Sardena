package com.example.engine.operations

import com.example.engine.ai.ModelRouter
import org.json.JSONObject

/**
 * Business categories supported by the Sardena OPS external connector contract.
 * No connector ships with fake endpoints or simulated delivery — unconfigured
 * adapters always report [ConnectorStatus.UNCONFIGURED] and refuse execution.
 */
enum class ConnectorCategory {
    EMAIL,
    CALENDAR,
    SOCIAL_MEDIA,
    CRM,
    BUSINESS_SYSTEM,
    EXTERNAL_API
}

enum class ConnectorAuthState {
    UNCONFIGURED,
    AUTH_REQUIRED,
    AUTHENTICATED,
    UNVERIFIED,
    EXPIRED,
    ERROR
}

enum class ConnectorStatus {
    UNCONFIGURED,
    AUTH_REQUIRED,
    READY,
    UNAVAILABLE,
    RATE_LIMITED,
    ERROR
}

data class ConnectorRetryPolicy(
    val maxRetries: Int = 2,
    val baseBackoffMs: Long = 1_000L,
    val maxBackoffMs: Long = 15_000L
)

data class ConnectorDescriptor(
    val id: String,
    val category: ConnectorCategory,
    val displayName: String,
    val status: ConnectorStatus,
    val authState: ConnectorAuthState,
    val requiredPermissions: Set<String>,
    val supportsDryRun: Boolean = true,
    val retryPolicy: ConnectorRetryPolicy = ConnectorRetryPolicy(),
    val statusNote: String
)

data class ConnectorInvocationContext(
    val companyId: String,
    val actorEmployeeId: String,
    val actionName: String,
    val approvalId: String?,
    val isEmergencyStopped: Boolean,
    val dryRun: Boolean = false,
    val idempotencyKey: String? = null
)

sealed class ConnectorResult {
    data class Executed(
        val externalReferenceId: String,
        val summary: String,
        val metadataJson: String = "{}"
    ) : ConnectorResult()

    data class Unavailable(
        val code: String,
        val message: String,
        val retryable: Boolean = false
    ) : ConnectorResult()

    data class AuthRequired(
        val message: String
    ) : ConnectorResult()

    data class Blocked(
        val reason: String
    ) : ConnectorResult()

    data class Failed(
        val code: String,
        val message: String,
        val retryable: Boolean
    ) : ConnectorResult()
}

/**
 * Contract for real external system integrations.
 *
 * Implementations MUST:
 * - Never report [ConnectorResult.Executed] unless the external service confirmed completion.
 * - Redact secrets and tokens from all error messages and logs via [ModelRouter.redactSecrets].
 * - Respect [ConnectorInvocationContext.isEmergencyStopped] and Owner approval gates.
 */
interface ExternalConnector {
    fun descriptor(): ConnectorDescriptor
    suspend fun healthCheck(): ConnectorDescriptor = descriptor()
    suspend fun execute(payload: JSONObject, context: ConnectorInvocationContext): ConnectorResult
}

/**
 * Honest default adapter for categories that do not yet have live credentials or
 * external service bindings configured in this build.
 */
class UnconfiguredExternalConnector(
    private val id: String,
    private val category: ConnectorCategory,
    private val displayName: String,
    private val requiredPermissions: Set<String>,
    private val note: String
) : ExternalConnector {

    override fun descriptor(): ConnectorDescriptor = ConnectorDescriptor(
        id = id,
        category = category,
        displayName = displayName,
        status = ConnectorStatus.UNCONFIGURED,
        authState = ConnectorAuthState.UNCONFIGURED,
        requiredPermissions = requiredPermissions,
        statusNote = note
    )

    override suspend fun execute(payload: JSONObject, context: ConnectorInvocationContext): ConnectorResult {
        if (context.isEmergencyStopped) {
            return ConnectorResult.Blocked("Emergency Stop is active; external action halted.")
        }
        if (context.approvalId.isNullOrBlank()) {
            return ConnectorResult.Blocked("Owner approval is required before invoking $displayName.")
        }
        return ConnectorResult.Unavailable(
            code = "EXTERNAL_CONNECTOR_UNAVAILABLE",
            message = ModelRouter.redactSecrets(note),
            retryable = false
        )
    }
}

/**
 * Central registry exposing explicit connector status across all supported business
 * categories so UI, governance, and tools can inspect real integration readiness.
 */
class ExternalConnectorRegistry(
    initialConnectors: List<ExternalConnector> = defaultUnconfiguredConnectors()
) {
    private val connectors = linkedMapOf<String, ExternalConnector>()

    init {
        initialConnectors.forEach { register(it) }
    }

    fun register(connector: ExternalConnector) {
        connectors[connector.descriptor().id] = connector
    }

    fun listDescriptors(): List<ConnectorDescriptor> = connectors.values.map { it.descriptor() }

    suspend fun healthCheckAll(): List<ConnectorDescriptor> = connectors.values.map { connector ->
        try {
            connector.healthCheck()
        } catch (t: Throwable) {
            connector.descriptor().copy(
                status = ConnectorStatus.ERROR,
                authState = ConnectorAuthState.ERROR,
                statusNote = ModelRouter.redactSecrets(t.message)
            )
        }
    }

    fun get(id: String): ExternalConnector? = connectors[id]

    fun listByCategory(category: ConnectorCategory): List<ConnectorDescriptor> =
        connectors.values.map { it.descriptor() }.filter { it.category == category }

    suspend fun invoke(
        connectorId: String,
        payload: JSONObject,
        context: ConnectorInvocationContext
    ): ConnectorResult {
        if (context.isEmergencyStopped) {
            return ConnectorResult.Blocked("Emergency Stop is active; connector '$connectorId' was not invoked.")
        }
        val connector = connectors[connectorId]
            ?: return ConnectorResult.Unavailable(
                code = "CONNECTOR_NOT_REGISTERED",
                message = "No external connector is registered with id '$connectorId'.",
                retryable = false
            )
        return try {
            connector.execute(payload, context)
        } catch (t: Throwable) {
            ConnectorResult.Failed(
                code = "CONNECTOR_EXCEPTION",
                message = ModelRouter.redactSecrets(t.message),
                retryable = false
            )
        }
    }

    companion object {
        const val ID_EMAIL = "connector.email"
        const val ID_CALENDAR = "connector.calendar"
        const val ID_SOCIAL_MEDIA = "connector.social"
        const val ID_CRM = "connector.crm"
        const val ID_BUSINESS_SYSTEM = "connector.business"
        const val ID_EXTERNAL_API = "connector.external_api"

        fun defaultUnconfiguredConnectors(): List<ExternalConnector> = listOf(
            UnconfiguredExternalConnector(
                id = ID_EMAIL,
                category = ConnectorCategory.EMAIL,
                displayName = "Outbound Email (SMTP / API)",
                requiredPermissions = setOf("EXTERNAL_EMAIL"),
                note = "External email connector is not configured in this build. Draft saved locally only; email was NOT sent."
            ),
            UnconfiguredExternalConnector(
                id = ID_CALENDAR,
                category = ConnectorCategory.CALENDAR,
                displayName = "Calendar Sync",
                requiredPermissions = setOf("EXTERNAL_CALENDAR"),
                note = "Calendar integration is not configured in this build. Meetings remain local to Sardena OPS."
            ),
            UnconfiguredExternalConnector(
                id = ID_SOCIAL_MEDIA,
                category = ConnectorCategory.SOCIAL_MEDIA,
                displayName = "Social & Content Publishing",
                requiredPermissions = setOf("PUBLISH_CONTENT"),
                note = "External publication connector is not configured in this build. Asset kept as local draft; nothing was published."
            ),
            UnconfiguredExternalConnector(
                id = ID_CRM,
                category = ConnectorCategory.CRM,
                displayName = "CRM Integration",
                requiredPermissions = setOf("EXTERNAL_CRM"),
                note = "CRM connector is not configured in this build. Contact and lead records remain local only."
            ),
            UnconfiguredExternalConnector(
                id = ID_BUSINESS_SYSTEM,
                category = ConnectorCategory.BUSINESS_SYSTEM,
                displayName = "Business / ERP System",
                requiredPermissions = setOf("EXTERNAL_ERP"),
                note = "Business/ERP connector is not configured in this build. No external financial or operational mutation was sent."
            ),
            UnconfiguredExternalConnector(
                id = ID_EXTERNAL_API,
                category = ConnectorCategory.EXTERNAL_API,
                displayName = "Generic External API",
                requiredPermissions = setOf("EXTERNAL_API"),
                note = "No custom external API endpoint is bound in this build. Outbound requests remain disabled."
            )
        )
    }
}
