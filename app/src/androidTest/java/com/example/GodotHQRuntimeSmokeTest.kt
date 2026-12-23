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
                    """{"schemaVersion":1,"sequenceNumber":1,"companyId":"co-smoke","companyName":"Sardena OPS","isCompanyPaused":false,"renderMode":"BALANCED","showLabels":true,"worldWidth":12.0,"worldHeight":8.0,"zones":[{"id":"DEPT_d-eng","title":"Engineering","zoneType":"DEPARTMENT","departmentId":"d-eng","gx":0.0,"gy":0.0,"gw":2.9,"gh":2.25,"accentHex":"#8B6CFF","isPaused":false}],"avatars":[{"employeeId":"e1","name":"Agent One","displayName":"Agent One","jobTitle":"Engineer","departmentId":"d-eng","departmentName":"Engineering","seniority":"SPECIALIST","avatarColorHex":"#8B6CFF","avatarInitials":"AO","status":"ACTIVE","animationState":"IDLE","zoneId":"DEPT_d-eng","gx":1.45,"gy":1.3,"activityLabel":"Available","lodTier":"FULL"}],"hierarchyLinks":[],"meetings":[],"collaborations":[],"recentMessages":[{"messageId":"m1","conversationId":"team","senderId":"e1","senderName":"Agent One","participantIds":["e1","e2"],"body":"Testing the immersive office speech bubble.","timestamp":1,"threadType":"CHAT"}]}"""
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(launchIntent)
            val deadlineNs = System.nanoTime() + TimeUnit.SECONDS.toNanos(240)
            var isReady = false
            while (System.nanoTime() < deadlineNs) {
                if (ready.await(5, TimeUnit.SECONDS)) {
                    isReady = true
                    break
                }
                // Query live readiness in case the one-shot broadcast raced with process startup.
                context.sendBroadcast(
                    Intent(GodotHQActivity.ACTION_QUERY_READY).setPackage(context.packageName)
                )
            }
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val hostProcessAliveNow = manager.runningAppProcesses
                ?.any { it.processName == context.packageName + ":godot" } == true
            assertTrue(
                "Godot Android main loop never reported ready (hostProcessAlive=$hostProcessAliveNow, detail=${diagnostics.detail})",
                isReady
            )
            SystemClock.sleep(1_500)
            val hostProcessAlive = manager.runningAppProcesses
                ?.any { it.processName == context.packageName + ":godot" } == true
            assertTrue("Godot host process exited immediately after startup", hostProcessAlive)
        } finally {
            context.unregisterReceiver(receiver)
        }
    }
}
