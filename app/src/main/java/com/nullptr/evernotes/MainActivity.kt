package com.nullptr.evernotes

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import com.nullptr.evernotes.data.share.ShareIntentParser
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.LocalAppLanguage
import com.nullptr.evernotes.i18n.resolveLanguage
import com.nullptr.evernotes.ui.AppNav
import com.nullptr.evernotes.ui.theme.EdgeNotesTheme
import com.nullptr.evernotes.ui.theme.LocalNoteFontFamily
import com.nullptr.evernotes.ui.theme.resolveDarkTheme
import androidx.compose.ui.platform.LocalConfiguration
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val appContainer: AppContainer
        get() = (application as EdgeNotesApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            handleIncomingShare(intent)
        }
        val container = appContainer
        setContent {
            val themeMode by container.uiPreferences.themeMode.collectAsState()
            val appTheme by container.uiPreferences.appTheme.collectAsState()
            val appLanguage by container.uiPreferences.appLanguage.collectAsState()
            val config = LocalConfiguration.current
            val systemLocale = if (config.locales.isEmpty) Locale.getDefault() else config.locales[0]
            val resolvedLanguage = resolveLanguage(appLanguage, systemLocale)
            AppI18n.updateSystemLocale(systemLocale)
            AppI18n.updatePreference(appLanguage)
            val dark = resolveDarkTheme(themeMode, isSystemInDarkTheme())
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
                    else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
                    else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                )
            }
            EdgeNotesTheme(theme = appTheme, themeMode = themeMode) {
                val noteFamily by container.noteFonts.family.collectAsState()
                CompositionLocalProvider(
                    LocalNoteFontFamily provides noteFamily,
                    LocalAppLanguage provides resolvedLanguage,
                ) {
                    AppNav(container)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShare(intent)
    }

    private fun handleIncomingShare(intent: Intent?) {
        if (!ShareIntentParser.isShareIntent(intent)) return
        val shareIntent = intent ?: return
        lifecycleScope.launch {
            val payload = ShareIntentParser.extractAndStage(this@MainActivity, shareIntent)
            if (payload != null) {
                appContainer.submitShare(payload)
            }
        }
    }
}
