package com.gtrack.ui.automotive

import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import com.gtrack.ui.enablePhoneFullscreen
import com.gtrack.ui.hideSystemBars
import com.gtrack.ui.gtrack.GtColors
import com.gtrack.ui.gtrack.GtRoot

/** Tableau de bord AAOS : les 3 pages du mockup (pilotage, températures, chrono). */
class AutomotiveTelemetryActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        enableEdgeToEdge()
        enablePhoneFullscreen()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = GtColors.Bg,
                    surface = GtColors.Panel,
                    primary = GtColors.Red,
                    onPrimary = GtColors.White,
                    secondary = GtColors.Cyan
                )
            ) {
                GtRoot(onRequestPermissions = {})
            }
        }
    }

    override fun onStart() {
        super.onStart()
        hideSystemBars()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }
}
