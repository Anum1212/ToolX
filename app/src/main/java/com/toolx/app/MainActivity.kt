package com.toolx.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import com.toolx.app.core.AppSettings
import com.toolx.app.core.update.Updater
import com.toolx.app.tools.links.LINK_CLEAN_ID
import com.toolx.app.tools.links.SharedLink
import com.toolx.app.ui.navigation.ToolXNavHost
import com.toolx.app.ui.theme.Themes
import com.toolx.app.ui.theme.ToolXTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.init(this)
        Updater.init(this)
        // Shared from another app's share sheet: open Clean link with the text.
        // Only on a fresh start, since navigation restores itself after rotation.
        val shared = if (savedInstanceState == null) SharedLink.textOf(intent) else null
        if (shared != null) SharedLink.pending = shared
        enableEdgeToEdge()
        setContent {
            val themeId = AppSettings.themeId
            val dark = Themes.resolve(themeId, isSystemInDarkTheme()).dark
            // Status/navigation bar icons must follow the app theme, not the phone's setting
            // (a dark app theme on a light phone would otherwise get dark icons on dark).
            LaunchedEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
                else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            ToolXTheme(themeId) {
                ToolXNavHost(openTool = if (shared != null) LINK_CLEAN_ID else null)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        Updater.onAppOpened()
    }
}
