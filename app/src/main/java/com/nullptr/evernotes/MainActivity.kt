package com.nullptr.evernotes

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import com.nullptr.evernotes.data.share.ShareIntentParser
import com.nullptr.evernotes.ui.AppNav
import com.nullptr.evernotes.ui.theme.EdgeNotesTheme
import com.nullptr.evernotes.ui.theme.LocalNoteFontFamily
import kotlinx.coroutines.launch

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
            EdgeNotesTheme {
                val noteFamily by container.noteFonts.family.collectAsState()
                CompositionLocalProvider(LocalNoteFontFamily provides noteFamily) {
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
