package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.prefs.SecurityPreferences
import com.example.engine.ai.ModelRouter
import com.example.engine.ai.ProviderUrlValidator
import com.example.engine.operations.ConnectorAuthState
import com.example.engine.operations.ConnectorInvocationContext
import com.example.engine.operations.ConnectorResult
import com.example.engine.operations.ConnectorStatus
import com.example.engine.operations.ExternalConnectorRegistry
import com.example.engine.operations.HttpEmailApiConnector
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OwnerUxAndEmailConnectorTest {

    @Test
    fun providerPresets_allPassUrlSecurityPolicy() {
        assertTrue(ModelRouter.PROVIDER_PRESETS.size >= 5)
        ModelRouter.PROVIDER_PRESETS.forEach { preset ->
            val validation = ProviderUrlValidator.validate(
                rawUrl = preset.baseUrl,
                hasApiKey = !preset.isLocalServer,
                resolveDns = false
            )
            assertTrue("Preset '${preset.label}' (${preset.baseUrl}) failed validation: ${validation.exceptionOrNull()?.message}", validation.isSuccess)
        }
    }

    @Test
    fun emailConnector_healthCheckReportsAccurateSetupStates() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SecurityPreferences(context)
        var secretState: SecurityPreferences.SecretReadResult = SecurityPreferences.SecretReadResult.Missing
        val connector = HttpEmailApiConnector(prefs, secretReader = { secretState })
        val registry = ExternalConnectorRegistry().apply { register(connector) }

        // Default unconfigured
        prefs.saveEmailConnectorConfig("", "", false)
        val d0 = registry.healthCheckAll().first { it.id == ExternalConnectorRegistry.ID_EMAIL }
        assertEquals(ConnectorStatus.UNCONFIGURED, d0.status)
        assertEquals(ConnectorAuthState.UNCONFIGURED, d0.authState)

        // Enabled with valid HTTPS endpoint & sender, but missing API key -> AUTH_REQUIRED
        prefs.saveEmailConnectorConfig("https://api.resend.com/emails", "ops@example.com", true)
        val d1 = connector.healthCheck()
        assertEquals(ConnectorStatus.AUTH_REQUIRED, d1.status)
        assertEquals(ConnectorAuthState.AUTH_REQUIRED, d1.authState)

        // A locally decryptable key is configuration, not proof of remote authentication.
        secretState = SecurityPreferences.SecretReadResult.Found("test-api-key")
        val d1Configured = connector.healthCheck()
        assertEquals(ConnectorStatus.UNAVAILABLE, d1Configured.status)
        assertEquals(ConnectorAuthState.UNVERIFIED, d1Configured.authState)
        assertTrue(d1Configured.statusNote.contains("not been verified", ignoreCase = true))

        // Cleartext HTTP endpoint rejected
        prefs.saveEmailConnectorConfig("http://api.resend.com/emails", "ops@example.com", true)
        val d2 = connector.healthCheck()
        assertEquals(ConnectorStatus.ERROR, d2.status)

        // Invalid sender address rejected
        prefs.saveEmailConnectorConfig("https://api.resend.com/emails", "not-an-email", true)
        val d3 = connector.healthCheck()
        assertEquals(ConnectorStatus.ERROR, d3.status)

        // Clean up back to disabled
        prefs.saveEmailConnectorConfig("", "", false)
        prefs.storeEncryptedSecret(SecurityPreferences.EMAIL_API_KEY_ALIAS, "")
    }

    @Test
    fun emailConnector_enforcesEmergencyStopApprovalAndValidation() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SecurityPreferences(context)
        var secretState: SecurityPreferences.SecretReadResult = SecurityPreferences.SecretReadResult.Missing
        val connector = HttpEmailApiConnector(prefs, secretReader = { secretState })

        val payload = JSONObject()
            .put("to", "client@example.com")
            .put("subject", "Status Update")
            .put("body", "Hello from Sardena OPS")

        // Emergency stop blocks execution
        val stopped = connector.execute(
            payload,
            ConnectorInvocationContext("comp-1", "emp-1", "external.email", approvalId = "appr-1", isEmergencyStopped = true)
        )
        assertTrue(stopped is ConnectorResult.Blocked)

        // Missing Owner approval blocks execution
        val unapproved = connector.execute(
            payload,
            ConnectorInvocationContext("comp-1", "emp-1", "external.email", approvalId = null, isEmergencyStopped = false)
        )
        assertTrue(unapproved is ConnectorResult.Blocked)

        // Unconfigured returns Unavailable
        prefs.saveEmailConnectorConfig("", "", false)
        val unavailable = connector.execute(
            payload,
            ConnectorInvocationContext("comp-1", "emp-1", "external.email", approvalId = "appr-1", isEmergencyStopped = false)
        )
        assertTrue(unavailable is ConnectorResult.Unavailable)

        // Enabled with missing key returns AuthRequired (not Executed)
        prefs.saveEmailConnectorConfig("https://api.resend.com/emails", "ops@example.com", true)
        secretState = SecurityPreferences.SecretReadResult.Missing
        val authReq = connector.execute(
            payload,
            ConnectorInvocationContext("comp-1", "emp-1", "external.email", approvalId = "appr-1", isEmergencyStopped = false)
        )
        assertTrue(authReq is ConnectorResult.AuthRequired)

        // Once configured, a real send still requires a stable idempotency key.
        secretState = SecurityPreferences.SecretReadResult.Found("test-api-key")
        val missingIdempotency = connector.execute(
            payload,
            ConnectorInvocationContext("comp-1", "emp-1", "external.email", approvalId = "appr-1", isEmergencyStopped = false)
        )
        assertTrue(missingIdempotency is ConnectorResult.Blocked)

        // Invalid payload rejected before auth/network
        val badPayload = connector.execute(
            JSONObject().put("to", "bad").put("subject", "").put("body", ""),
            ConnectorInvocationContext("comp-1", "emp-1", "external.email", approvalId = "appr-1", isEmergencyStopped = false)
        )
        assertTrue(badPayload is ConnectorResult.Failed)
        assertEquals("INVALID_PAYLOAD", (badPayload as ConnectorResult.Failed).code)

        // Reset clean
        prefs.saveEmailConnectorConfig("", "", false)
        prefs.storeEncryptedSecret(SecurityPreferences.EMAIL_API_KEY_ALIAS, "")
    }

    @Test
    fun credentialHealthDiagnostics_reportsMissingAliasesWithoutLeaking() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SecurityPreferences(context)
        val report = prefs.diagnoseCredentialHealth(
            listOf(
                "missing_test_provider_key" to "Test Provider API Key",
                "" to "Blank alias ignored"
            )
        )
        assertEquals(1, report.size)
        assertEquals("MISSING", report[0].status)
        assertEquals("Test Provider API Key", report[0].label)
        assertFalse(report[0].detail.contains("sk-"))
    }
}
