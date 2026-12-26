package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.files.DeliverableFileManager
import com.example.data.prefs.SecurityPreferences
import com.example.engine.ai.ProviderUrlValidator
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.URI
import java.net.InetAddress
import java.net.UnknownHostException

@RunWith(RobolectricTestRunner::class)
class M8SecurityAndRedirectTest {

    @Test
    fun socketTimeDnsLookupRejectsMixedPublicAndPrivateAnswers() {
        val dns = ProviderUrlValidator.safeDns(
            allowLoopback = false,
            dnsLookup = {
                listOf(
                    InetAddress.getByName("8.8.8.8"),
                    InetAddress.getByName("192.168.1.10")
                )
            }
        )
        val error = runCatching { dns.lookup("provider.example") }.exceptionOrNull()
        assertTrue("A mixed public/private DNS answer must be rejected at socket lookup", error is UnknownHostException)
    }

    @Test
    fun crossOriginRedirectBlockedWithoutApiKey() {
        val original = URI("https://api.primary.example/v1/chat/completions")
        val res = ProviderUrlValidator.validateRedirect(
            originalUri = original,
            locationHeader = "https://attacker.other.example/steal",
            hasApiKey = false,
            resolveDns = false
        )
        assertTrue("Cross-origin redirect must be rejected even without an API key", res.isFailure)
        assertTrue(res.exceptionOrNull() is SecurityException)
    }

    @Test
    fun crossOriginRedirectBlockedAcrossPorts() {
        val original = URI("https://api.primary.example:8443/v1/chat")
        val res = ProviderUrlValidator.validateRedirect(
            originalUri = original,
            locationHeader = "https://api.primary.example:9443/v1/chat",
            hasApiKey = false,
            resolveDns = false
        )
        assertTrue("Different port is cross-origin and must be blocked", res.isFailure)
    }

    @Test
    fun httpsToHttpRedirectDowngradeBlocked() {
        val original = URI("https://api.primary.example/v1/chat")
        val res = ProviderUrlValidator.validateRedirect(
            originalUri = original,
            locationHeader = "http://api.primary.example/v1/chat",
            hasApiKey = false,
            resolveDns = false
        )
        assertTrue("HTTPS to HTTP downgrade must be rejected", res.isFailure)
    }

    @Test
    fun sameOriginHttpsRedirectAllowed() {
        val original = URI("https://api.primary.example/v1/old")
        val res = ProviderUrlValidator.validateRedirect(
            originalUri = original,
            locationHeader = "/v1/new",
            hasApiKey = false,
            resolveDns = false
        )
        assertTrue("Same-origin HTTPS relative redirect should succeed", res.isSuccess)
        assertEquals("https://api.primary.example/v1/new", res.getOrThrow().toString())
    }

    @Test
    fun xlsxNeutralizesUntrustedFormulasAndTriggers() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val manager = DeliverableFileManager(ctx)
        val deliverable = manager.writeXlsxDeliverable(
            title = "M8 Formula Safety",
            sheetName = "Audit",
            headers = listOf("Item", "Value", "Note"),
            rows = listOf(
                listOf("=CMD|' /C calc'!A0", "123.5", "+SUM(1,1)"),
                listOf("@WEBSERVICE(\"http://x\")", "NaN", "-1+1")
            ),
            createdByEmployeeId = "emp-ceo",
            departmentId = "dept-fin",
            projectId = null,
            taskId = null,
            summary = "Safety check"
        )

        val file = java.io.File(deliverable.filePath)
        java.util.zip.ZipFile(file).use { zip ->
            val xml = zip.getInputStream(zip.getEntry("xl/worksheets/sheet1.xml")).bufferedReader().readText()
            assertFalse("Untrusted row content must never produce <f> formula nodes", xml.contains("<f>"))
            assertFalse("Non-finite NaN must not be emitted as OOXML numeric <v>", xml.contains("<v>NaN</v>"))
            assertTrue("Formula trigger must be neutralized with leading apostrophe", xml.contains("&apos;=CMD|"))
            assertTrue("Plus trigger must be neutralized", xml.contains("&apos;+SUM(1,1)"))
            assertTrue("At trigger must be neutralized", xml.contains("&apos;@WEBSERVICE"))
        }

        // Round-trip XLSX import
        val parsed = manager.readXlsxWorkbook(file.readBytes())
        assertTrue("XLSX import should succeed", parsed.isSuccess)
        val sheets = parsed.getOrThrow()
        assertEquals(1, sheets.size)
        assertEquals("Audit", sheets[0].sheetName)
        assertEquals("Item", sheets[0].rows[0][0])
        assertEquals("123.5", sheets[0].rows[1][1])
    }

    @Test
    fun xlsxAllowsExplicitTrustedFormulaAndBlocksUnsafeTrustedFormula() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val manager = DeliverableFileManager(ctx)
        val deliverable = manager.writeXlsxDeliverable(
            title = "M8 Trusted Formula",
            sheetName = "Totals",
            headers = listOf("Q1", "Q2", "Sum", "Blocked"),
            rows = listOf(listOf("10", "20", "", "")),
            createdByEmployeeId = "emp-ceo",
            departmentId = "dept-fin",
            projectId = null,
            taskId = null,
            summary = "Trusted formula test",
            trustedFormulas = mapOf(
                (0 to 2) to "=SUM(A2:B2)",
                (0 to 3) to "=WEBSERVICE(\"https://evil.example\")"
            )
        )

        val file = java.io.File(deliverable.filePath)
        java.util.zip.ZipFile(file).use { zip ->
            val xml = zip.getInputStream(zip.getEntry("xl/worksheets/sheet1.xml")).bufferedReader().readText()
            assertTrue("Explicit safe formula should be emitted", xml.contains("<f>SUM(A2:B2)</f>"))
            assertFalse("Dangerous trusted formula token must be blocked", xml.contains("WEBSERVICE"))
        }
    }

    @Test
    fun ownerLockoutBackoffPersistsAndResets() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SecurityPreferences(ctx)
        prefs.resetUnlockAttempts()

        val t0 = 1_000_000L
        assertEquals(0L, prefs.recordFailedUnlockAttempt(t0).remainingLockoutMs(t0)) // 1
        assertEquals(0L, prefs.recordFailedUnlockAttempt(t0).remainingLockoutMs(t0)) // 2
        assertEquals(0L, prefs.recordFailedUnlockAttempt(t0).remainingLockoutMs(t0)) // 3
        val fourth = prefs.recordFailedUnlockAttempt(t0) // 4 -> 5s lockout
        assertEquals(4, fourth.failedAttempts)
        assertTrue(fourth.isLockedOut(t0 + 1_000L))
        assertFalse(fourth.isLockedOut(t0 + 6_000L))

        // Verify persistence via fresh SecurityPreferences instance
        val reloaded = SecurityPreferences(ctx).getLockoutSnapshot()
        assertEquals(4, reloaded.failedAttempts)
        assertTrue(reloaded.isLockedOut(t0 + 1_000L))

        prefs.resetUnlockAttempts()
        val afterReset = prefs.getLockoutSnapshot()
        assertEquals(0, afterReset.failedAttempts)
        assertFalse(afterReset.isLockedOut(t0))
    }

    @Test
    fun sessionTimeoutLocksAfterBackgroundDuration() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SecurityPreferences(ctx)
        prefs.setSessionLockEnabled(true)
        prefs.setSessionTimeoutMinutes(5)
        prefs.recordBackgroundedAt(100_000L)

        assertFalse(prefs.shouldLockOnResume(100_000L + 60_000L))
        assertTrue(prefs.shouldLockOnResume(100_000L + 5 * 60_000L))

        prefs.setSessionTimeoutMinutes(0)
        assertFalse(prefs.shouldLockOnResume(100_000L + 60 * 60_000L))
    }
}
