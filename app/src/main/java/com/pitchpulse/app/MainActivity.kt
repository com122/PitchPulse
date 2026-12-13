package com.pitchpulse.app

import android.animation.ValueAnimator
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pitchpulse.app.data.diagnostics.FieldDiagnostics
import com.pitchpulse.app.data.model.ThemeMode
import com.pitchpulse.app.ui.navigation.PitchPulseNavHost
import com.pitchpulse.app.ui.components.StartupAnimation
import com.pitchpulse.app.ui.theme.PitchPulseTheme

class MainActivity : ComponentActivity() {
    override fun onResume() {
        super.onResume()
        FieldDiagnostics.record(this) { "app_foreground" }
        (application as PitchPulseApp).container.wearBridge.refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val playStartup = savedInstanceState == null && ValueAnimator.areAnimatorsEnabled()
        val container = (application as PitchPulseApp).container
        setContent {
            var showStartup by remember { mutableStateOf(playStartup) }
            val settings by container.settingsRepository.settings.collectAsStateWithLifecycle(initialValue = null)
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (settings?.themeMode ?: ThemeMode.SYSTEM) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
            }
            LaunchedEffect(darkTheme) {
                val barStyle = if (darkTheme) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
            }
            PitchPulseTheme(darkTheme = darkTheme) {
                Box(Modifier.fillMaxSize()) {
                    PitchPulseNavHost(container = container, settings = settings)
                    if (showStartup) StartupAnimation(onFinished = { showStartup = false })
                }
            }
        }
    }
}
