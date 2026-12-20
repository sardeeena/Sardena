package com.example

import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.engine.godot.ReflectiveGodotBridge
import com.example.godot.GodotHQActivity
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs on an Android emulator with the exported first-party Godot AAR.
 * Verifies the real runtime and export marker are packaged, then launches the real Godot host.
 */
@RunWith(AndroidJUnit4::class)
class GodotHQRuntimeSmokeTest {
    @Test
    fun exportedGodotRuntimeAndProjectLaunchInsideAndroidHost() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val diagnostics = ReflectiveGodotBridge(context).diagnostics()

        assertTrue("Godot Android runtime class missing: ${diagnostics.detail}", diagnostics.godotClassFound)
        assertTrue("Exported Godot HQ archive marker missing: ${diagnostics.detail}", diagnostics.pckAssetFound)

        val launchIntent = Intent(context, GodotHQActivity::class.java).apply {
            putExtra(
                GodotHQActivity.EXTRA_INITIAL_SNAPSHOT,
                """{"schemaVersion":1,"sequenceNumber":1,"companyName":"Sardena OPS","worldWidth":12.0,"worldHeight":8.0,"zones":[],"avatars":[],"meetings":[],"collaborations":[],"recentMessages":[]}"""
            )
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        ActivityScenario.launch<GodotHQActivity>(launchIntent).use { scenario ->
            val runtimeReady = AtomicBoolean(false)
            var attempts = 0
            while (!runtimeReady.get() && attempts < 40) {
                scenario.onActivity { activity ->
                    assertNotNull("Godot host window was not created", activity.window)
                    assertNotNull("Godot host decor view was not created", activity.window?.decorView)
                    runtimeReady.set(activity.isGodotRuntimeReady())
                }
                if (!runtimeReady.get()) SystemClock.sleep(250)
                attempts++
            }
            assertTrue("Godot Android main loop never reported ready", runtimeReady.get())
        }
    }
}
