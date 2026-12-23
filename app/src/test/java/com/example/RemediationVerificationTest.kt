package com.example

import android.content.Context
import android.content.res.XmlResourceParser
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.BackupManager
import com.example.data.backup.RestoreResult
import com.example.data.db.CompanySeeder
import com.example.data.db.SardenaDatabase
import com.example.data.prefs.SecurityPreferences
import com.example.engine.ai.ModelRouter
import com.example.engine.operations.ConnectorCategory
import com.example.engine.operations.ConnectorInvocationContext
import com.example.engine.operations.ConnectorResult
import com.example.engine.operations.ConnectorStatus
import com.example.engine.operations.ExternalConnectorRegistry
import com.example.godot.GodotHQActivity
import com.example.godot.GodotRuntimeState
import com.example.godot.SardenaGodotPlugin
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
class RemediationVerificationTest {

    @Test
    fun fileProviderPathsXml_exposesOnlyDeliverablesSubdirectory() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val parser = context.resources.getXml(R.xml.file_paths)
        val exposedPaths = mutableListOf<Pair<String, String>>()
        var event = parser.eventType
        while (event != XmlResourceParser.END_DOCUMENT) {
            if (event == XmlResourceParser.START_TAG && parser.name != "paths") {
                val path = parser.getAttributeValue(null, "path").orEmpty()
                exposedPaths.add(parser.name to path)
            }
            event = parser.next()
        }
        assertTrue("Expected at least one FileProvider path", exposedPaths.isNotEmpty())
        assertFalse("FileProvider must never expose broad '.' paths: $exposedPaths", exposedPaths.any { it.second == "." || it.second == "./" || it.second.isBlank() })
        assertEquals(listOf("files-path" to "deliverables/"), exposedPaths)
    }

    @Test
    fun secretRedaction_scrubsBearerAndApiKeyFormats() {
        val sample = "err Bearer abcdefghij123456 sk-testvalue1234567890 AIzaSyDummyTestKeyValue1234567890 api_key=mysecretvalue123 token:anothersecret456"
        val redacted = ModelRouter.redactSecrets(sample)
        assertFalse(redacted.contains("abcdefghij123456"))
        assertFalse(redacted.contains("sk-testvalue1234567890"))
        assertFalse(redacted.contains("AIzaSyDummyTestKeyValue1234567890"))
        assertFalse(redacted.contains("mysecretvalue123"))
        assertFalse(redacted.contains("anothersecret456"))
        assertTrue(redacted.contains("[REDACTED]"))
    }

    @Test
    fun securityPreferences_returnsExplicitMissingForUnsetAndBlankAliases() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SecurityPreferences(context)
        assertTrue(prefs.readEncryptedSecretResult("") is SecurityPreferences.SecretReadResult.Missing)
        assertTrue(prefs.readEncryptedSecretResult("nonexistent_alias_check") is SecurityPreferences.SecretReadResult.Missing)
    }

    @Test
    fun externalConnectorRegistry_reportsAllCategoriesHonestUnconfiguredAndGatesExecution() = runBlocking {
        val registry = ExternalConnectorRegistry()
        val descriptors = registry.listDescriptors()
        val categories = descriptors.map { it.category }.toSet()
        assertEquals(ConnectorCategory.entries.toSet(), categories)
        assertTrue(descriptors.all { it.status == ConnectorStatus.UNCONFIGURED })

        // Blocked by Emergency Stop
        val stopped = registry.invoke(
            ExternalConnectorRegistry.ID_EMAIL,
            JSONObject().put("to", "owner@example.com"),
            ConnectorInvocationContext("comp-1", "emp-1", "external.email", approvalId = "appr-1", isEmergencyStopped = true)
        )
        assertTrue(stopped is ConnectorResult.Blocked)

        // Blocked without Owner approval
        val unapproved = registry.invoke(
            ExternalConnectorRegistry.ID_SOCIAL_MEDIA,
            JSONObject().put("channel", "web"),
            ConnectorInvocationContext("comp-1", "emp-1", "external.publish", approvalId = null, isEmergencyStopped = false)
        )
        assertTrue(unapproved is ConnectorResult.Blocked)

        // Approved but unconfigured honestly reports Unavailable (never Executed)
        val unavailable = registry.invoke(
            ExternalConnectorRegistry.ID_EMAIL,
            JSONObject().put("to", "owner@example.com"),
            ConnectorInvocationContext("comp-1", "emp-1", "external.email", approvalId = "appr-1", isEmergencyStopped = false)
        )
        assertTrue(unavailable is ConnectorResult.Unavailable)
        assertEquals("EXTERNAL_CONNECTOR_UNAVAILABLE", (unavailable as ConnectorResult.Unavailable).code)
    }

    @Test
    fun godotBridgeContract_includesSelectWorkflowAndQueryHandshakeConstants() {
        assertTrue(SardenaGodotPlugin.ALLOWED_INTENT_ACTIONS.contains("SELECT_WORKFLOW"))
        assertTrue(SardenaGodotPlugin.ALLOWED_INTENT_ACTIONS.contains("SELECT_EMPLOYEE"))
        assertTrue(SardenaGodotPlugin.ALLOWED_INTENT_ACTIONS.contains("SELECT_DEPARTMENT"))
        assertTrue(SardenaGodotPlugin.ALLOWED_INTENT_ACTIONS.contains("SELECT_MEETING"))
        assertEquals("com.example.godot.QUERY_READY", GodotHQActivity.ACTION_QUERY_READY)
        assertEquals("com.example.godot.RUNTIME_STATE", GodotHQActivity.EXTRA_RUNTIME_STATE)
        assertTrue(GodotRuntimeState.MAIN_LOOP_READY.name == "MAIN_LOOP_READY")
    }

    @Test
    fun backupManager_v8ExcludesSecretsAndRejectsCorruptedArchives() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            CompanySeeder.seedIfNeeded(db, "Sardena Test Co", "Software", "Owner")
            val manager = BackupManager(db)
            val (bytes, _) = manager.createEncryptedBackupBytes("StrongPass!1")
            val preview = manager.inspectAndDecrypt(bytes, "StrongPass!1")
            assertTrue(preview is RestoreResult.Success)
            val json = (preview as RestoreResult.Success).preview.rawJson
            assertEquals(8, json.getInt("schemaVersion"))
            assertFalse(json.has("apiKeys"))
            assertFalse(json.has("secrets"))
            assertFalse(json.has("keystore"))
            assertFalse(json.has("passcodeHash"))

            // Corrupt a byte in the authenticated archive and verify rejection
            val tampered = bytes.copyOf()
            tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0xFF).toByte()
            assertTrue(manager.inspectAndDecrypt(tampered, "StrongPass!1") is RestoreResult.Error)

            // Reject truncated archive cleanly
            assertTrue(manager.inspectAndDecrypt(bytes.copyOf(10), "StrongPass!1") is RestoreResult.Error)

            // Reject wrong password cleanly
            assertTrue(manager.inspectAndDecrypt(bytes, "WrongPass!9") is RestoreResult.Error)
        } finally {
            db.close()
        }
    }
}
