package com.example

import android.app.Application
import com.example.brain.MayraBrainContainer
import com.example.rgb.RgbEdgeStateCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MayraApplication : Application() {
    val container: MayraBrainContainer by lazy { MayraBrainContainer(this) }
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        // Sync persisted RGB preferences safely into RgbEdgeStateCoordinator without blocking startup
        appScope.launch {
            container.preferencesStore.settingsFlow.collectLatest { settings ->
                RgbEdgeStateCoordinator.applySettings(
                    enabled = settings.rgbEnabled,
                    style = settings.rgbStyle,
                    speed = settings.rgbSpeed,
                    thicknessDp = settings.rgbThicknessDp,
                    opacity = settings.rgbOpacity,
                    ambientIdle = settings.rgbAmbientIdle
                )
            }
        }
    }
}
