package com.example.godot

import android.os.Bundle
import org.godotengine.godot.Godot
import org.godotengine.godot.GodotActivity
import org.godotengine.godot.plugin.GodotPlugin

/**
 * Dedicated immersive HQ host. Kept in its own Android process so the Godot engine's
 * one-instance-per-process constraint cannot conflict with the Compose application UI.
 */
class GodotHQActivity : GodotActivity() {
    companion object {
        const val EXTRA_INITIAL_SNAPSHOT = "com.example.godot.INITIAL_SNAPSHOT"
    }

    override fun getHostPlugins(engine: Godot): Set<GodotPlugin> {
        val snapshot = intent.getStringExtra(EXTRA_INITIAL_SNAPSHOT).orEmpty().ifBlank { "{}" }
        return setOf(SardenaGodotPlugin(engine, snapshot))
    }
}
