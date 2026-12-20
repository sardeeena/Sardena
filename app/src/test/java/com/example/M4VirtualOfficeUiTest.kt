package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.data.db.*
import com.example.engine.godot.BridgeSyncStats
import com.example.engine.godot.GodotBridgeAvailability
import com.example.engine.godot.GodotRuntimeDiagnostics
import com.example.ui.office.VirtualOfficeScreen
import com.example.ui.theme.SardenaOpsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class M4VirtualOfficeUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun virtualOfficeScreen_showsHonestGodotStatusAndOpensBridgeDiagnostics() {
        val dept = DepartmentEntity("d-ai", "co-1", "AI Systems", "AIS", "Models", "Build", accentHex = "#8B6CFF", floorZone = "AIS")
        val emp = EmployeeEntity("e-ceo", "co-1", "Elena Vance", "CEO", "d-ai", "C_LEVEL", avatarInitials = "EV")
        var resyncCalled = false

        composeTestRule.setContent {
            SardenaOpsTheme(darkTheme = true) {
                VirtualOfficeScreen(
                    departments = listOf(dept),
                    employees = listOf(emp),
                    officeConfig = OfficeConfigurationEntity("co-1", renderMode = "BALANCED", enable3D = true, showLabels = true),
                    events = emptyList(),
                    isCompanyPaused = false,
                    bridgeDiagnostics = GodotRuntimeDiagnostics(
                        availability = GodotBridgeAvailability.NOT_BUNDLED_IN_BUILD,
                        godotClassFound = false,
                        pckAssetFound = false,
                        activeRenderMode = "BALANCED",
                        detail = "Godot 4.x AAR not bundled; native interactive fallback active."
                    ),
                    bridgeStats = BridgeSyncStats(lastSequenceDispatched = 4L, resyncCount = 1),
                    onUpdateConfig = { _, _, _ -> },
                    onMessageEmployee = {},
                    onCallMeeting = { _, _, _ -> },
                    onResyncOffice = { resyncCalled = true }
                )
            }
        }

        composeTestRule.onNodeWithTag("office_engine_status").assertIsDisplayed()
        composeTestRule.onNodeWithTag("virtual_office_canvas").assertIsDisplayed()
        composeTestRule.onNodeWithTag("office_minimap").assertIsDisplayed()
        composeTestRule.onNodeWithText("Orbit").assertDoesNotExist()

        composeTestRule.onNodeWithTag("office_diagnostics_button").performClick()
        composeTestRule.onNodeWithTag("office_bridge_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("NOT BUNDLED IN BUILD").assertIsDisplayed()
        composeTestRule.onNodeWithTag("office_resync_button").performClick()
        assertTrue(resyncCalled)
    }

    @Test
    fun virtualOfficeScreen_listFallbackDisplaysDynamicZonesAndOpensEmployeeProfileShortcut() {
        val customDept = DepartmentEntity("d-quantum", "co-1", "Quantum Labs", "QLAB", "R&D", "Explore", accentHex = "#43C9A3", floorZone = "QLAB")
        val emp = EmployeeEntity("e-q1", "co-1", "Nora Lin", "Lead Researcher", "d-quantum", "DIRECTOR", avatarInitials = "NL", skillsCsv = "Research,Simulation")
        val task = TaskEntity("t-q1", "co-1", null, "d-quantum", "Analyze benchmark", "", "o", "e-q1", status = TaskStatus.IN_PROGRESS.name)
        var openedProfileId: String? = null

        composeTestRule.setContent {
            SardenaOpsTheme(darkTheme = true) {
                VirtualOfficeScreen(
                    departments = listOf(customDept),
                    employees = listOf(emp),
                    tasks = listOf(task),
                    officeConfig = OfficeConfigurationEntity("co-1", renderMode = "PERFORMANCE", enable3D = false, showLabels = true),
                    events = emptyList(),
                    isCompanyPaused = false,
                    onUpdateConfig = { _, _, _ -> },
                    onMessageEmployee = {},
                    onCallMeeting = { _, _, _ -> },
                    onOpenEmployeeProfile = { openedProfileId = it.id }
                )
            }
        }

        composeTestRule.onNodeWithTag("office_list_fallback").assertIsDisplayed()
        composeTestRule.onNodeWithText("Quantum Labs").assertIsDisplayed()
        composeTestRule.onNodeWithText("NL • thinking").assertIsDisplayed()

        composeTestRule.onNodeWithText("NL • thinking").performClick()
        composeTestRule.onNodeWithTag("office_employee_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("Nora Lin").assertIsDisplayed()
        composeTestRule.onNodeWithTag("office_open_profile_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals("e-q1", openedProfileId)
    }
}
