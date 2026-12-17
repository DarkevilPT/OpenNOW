package com.opencloudgaming.opennow.xbox

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent

/** The standalone Xbox Cloud Gaming surface: catalog, sign-in and launch, nothing else. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            OpenNowXboxTheme {
                XboxApp()
            }
        }
    }
}
