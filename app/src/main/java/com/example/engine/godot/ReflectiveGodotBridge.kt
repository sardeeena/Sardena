package com.example.engine.godot

import android.content.Context
import java.lang.reflect.Method

/**
 * Runtime-safe bridge binding for a genuinely bundled Godot 4.x Android AAR + project assets.
 *
 * How it works:
 * - Checks at runtime for `org.godotengine.godot.Godot` AND an exported HQ archive marker (or exported PCK).
 * - If BOTH are genuinely present, exposes READY_AAR_PRESENT / ACTIVE and invokes registered
 *   singleton methods on `SardenaGodotPlugin`.
 * - If either is missing (such as this cloud build environment without Godot SDK/NDK), cleanly
 *   reports NOT_BUNDLED_IN_BUILD with diagnostic details and never fakes 3D rendering or uses a WebView.
 */
class ReflectiveGodotBridge(
    context: Context
) : GodotBridgeContract {

    private val godotClassPresent: Boolean
    private val pckAssetPresent: Boolean
    private var activePluginInstance: Any? = null
    private var receiveEventMethod: Method? = null
    private var fullSyncMethod: Method? = null
    private var renderModeMethod: Method? = null
    private var focusZoneMethod: Method? = null
    private var followEmployeeMethod: Method? = null
    private var lifecycleMethod: Method? = null
    private var resetCameraMethod: Method? = null
    private var currentRenderMode: String = "BALANCED"
    private var lastRuntimeError: String? = null

    init {
        godotClassPresent = runCatching {
            Class.forName("org.godotengine.godot.Godot", false, context.classLoader)
            true
        }.getOrDefault(false)

        pckAssetPresent = runCatching {
            val assets = context.assets.list("")?.toSet().orEmpty()
            assets.contains("sardena_hq_exported.marker") || assets.contains("sardena_hq.pck") || assets.contains("godot_hq.pck")
        }.getOrDefault(false)
    }

    override val availability: GodotBridgeAvailability
        get() = when {
            lastRuntimeError != null -> GodotBridgeAvailability.FAILED_FALLBACK
            activePluginInstance != null -> GodotBridgeAvailability.ACTIVE
            godotClassPresent && pckAssetPresent -> GodotBridgeAvailability.READY_AAR_PRESENT
            else -> GodotBridgeAvailability.NOT_BUNDLED_IN_BUILD
        }

    /**
     * Called by a real Godot Android host activity after registering `SardenaGodotPlugin`.
     * Never called unless a real Godot Engine instance exists.
     */
    fun attachPluginInstance(plugin: Any): Boolean = runCatching {
        val cls = plugin.javaClass
        receiveEventMethod = cls.methods.firstOrNull { it.name == "dispatchEventJson" && it.parameterCount == 1 }
        fullSyncMethod = cls.methods.firstOrNull { it.name == "dispatchFullSyncJson" && it.parameterCount == 1 }
        renderModeMethod = cls.methods.firstOrNull { it.name == "setRenderMode" && it.parameterCount == 1 }
        focusZoneMethod = cls.methods.firstOrNull { it.name == "focusZone" && it.parameterCount == 1 }
        followEmployeeMethod = cls.methods.firstOrNull { it.name == "followEmployee" && it.parameterCount == 1 }
        lifecycleMethod = cls.methods.firstOrNull { it.name == "setLifecycleActive" && it.parameterCount == 1 }
        resetCameraMethod = cls.methods.firstOrNull { it.name == "resetCamera" && it.parameterCount == 0 }
        activePluginInstance = plugin
        lastRuntimeError = null
        true
    }.getOrElse { err ->
        lastRuntimeError = err.message
        false
    }

    fun detachPluginInstance() {
        activePluginInstance = null
        receiveEventMethod = null
        fullSyncMethod = null
        renderModeMethod = null
        focusZoneMethod = null
        followEmployeeMethod = null
        lifecycleMethod = null
        resetCameraMethod = null
    }

    override fun dispatchEvent(event: OfficeEvent) {
        val plugin = activePluginInstance ?: return
        runCatching { receiveEventMethod?.invoke(plugin, event.toBridgeJson()) }
            .onFailure { lastRuntimeError = it.message }
    }

    override fun syncFullState(snapshotJson: String) {
        val plugin = activePluginInstance ?: return
        runCatching { fullSyncMethod?.invoke(plugin, snapshotJson) }
            .onFailure { lastRuntimeError = it.message }
    }

    override fun setRenderMode(mode: String) {
        currentRenderMode = mode
        val plugin = activePluginInstance ?: return
        runCatching { renderModeMethod?.invoke(plugin, mode) }
            .onFailure { lastRuntimeError = it.message }
    }

    override fun focusZone(zoneId: String) {
        val plugin = activePluginInstance ?: return
        runCatching { focusZoneMethod?.invoke(plugin, zoneId) }
            .onFailure { lastRuntimeError = it.message }
    }

    override fun followEmployee(employeeId: String?) {
        val plugin = activePluginInstance ?: return
        runCatching { followEmployeeMethod?.invoke(plugin, employeeId.orEmpty()) }
            .onFailure { lastRuntimeError = it.message }
    }

    override fun setLifecycleState(isActive: Boolean) {
        val plugin = activePluginInstance ?: return
        runCatching { lifecycleMethod?.invoke(plugin, isActive) }
            .onFailure { lastRuntimeError = it.message }
    }

    override fun resetCamera() {
        val plugin = activePluginInstance ?: return
        runCatching { resetCameraMethod?.invoke(plugin) }
            .onFailure { lastRuntimeError = it.message }
    }

    override fun diagnostics(): GodotRuntimeDiagnostics {
        val detail = when {
            lastRuntimeError != null -> "Godot runtime error: $lastRuntimeError. Native fallback active."
            activePluginInstance != null -> "Godot 4.x Android engine attached and streaming live events."
            godotClassPresent && pckAssetPresent -> "Godot 4.x Android runtime and exported HQ archive detected; waiting for the immersive host activity."
            godotClassPresent && !pckAssetPresent -> "Godot AAR found, but exported HQ archive / PCK assets are missing. Native fallback active."
            !godotClassPresent && pckAssetPresent -> "Godot HQ archive marker found, but org.godotengine:godot AAR is not bundled. Native fallback active."
            else -> "Godot 4.x runtime or project assets are not bundled in this build. Native interactive HQ fallback active."
        }
        return GodotRuntimeDiagnostics(
            availability = availability,
            godotClassFound = godotClassPresent,
            pckAssetFound = pckAssetPresent,
            activeRenderMode = currentRenderMode,
            detail = detail
        )
    }
}
