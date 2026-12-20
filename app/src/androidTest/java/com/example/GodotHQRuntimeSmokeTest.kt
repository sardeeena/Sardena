package com.example

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.app.ActivityManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.engine.godot.ReflectiveGodotBridge
import com.example.godot.GodotHQActivity
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Runs on an Android emulator with the exported first-party Godot AAR.
 * Verifies packaged runtime/project assets and waits for the real Godot main-loop callback.
 * Uses an app-scoped broadcast because the Godot host deliberately runs in a separate process.
 */
@RunWith(AndroidJUnit4::class)
class GodotHQRuntimeSmokeTest {
    @Test
    fun exportedGodotRuntimeAndProjectReachReadyInsideAndroidHost() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val diagnostics = ReflectiveGodotBridge(context).diagnostics()
        assertTrue("Godot Android runtime class missing: ${diagnostics.detail}", diagnostics.godotClassFound)
        assertTrue("Exported Godot HQ archive marker missing: ${diagnostics.detail}", diagnostics.pckAssetFound)

        val ready = CountDownLatch(1)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == GodotHQActivity.ACTION_GODOT_READY) ready.countDown()
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(GodotHQActivity.ACTION_GODOT_READY),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        try {
            val launchIntent = Intent(context, GodotHQActivity::class.java).apply {
                putExtra(
                    GodotHQActivity.EXTRA_INITIAL_SNAPSHOT,
                    """{"schemaVersion":1,"sequenceNumber":1,"companyName":"Sardena OPS","worldWidth":12.0,"worldHeight":8.0,"zones":[],"avatars":[],"meetings":[],"collaborations":[],"recentMessages":[]}"""
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(launchIntent)
            assertTrue("Godot Android main loop never reported ready", ready.await(45, TimeUnit.SECONDS))
            SystemClock.sleep(1_500)
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val hostProcessAlive = manager.runningAppProcesses
                ?.any { it.processName == context.packageName + ":godot" } == true
            assertTrue("Godot host process exited immediately after startup", hostProcessAlive)
        } finally {
            context.unregisterReceiver(receiver)
        }
    }
}
