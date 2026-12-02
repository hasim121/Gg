package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.settings.MayraSettingsState
import com.example.ui.navigation.MayraAppRoot
import com.example.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as MayraApplication
        setContent {
            val settings by app.container.preferencesStore.settingsFlow
                .collectAsStateWithLifecycle(initialValue = MayraSettingsState())

            MyApplicationTheme(darkTheme = settings.darkTheme) {
                MayraAppRoot()
            }
        }
    }
}
