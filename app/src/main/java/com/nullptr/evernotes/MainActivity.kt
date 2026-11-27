package com.nullptr.evernotes

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.nullptr.evernotes.ui.AppNav
import com.nullptr.evernotes.ui.theme.EdgeNotesTheme
import com.nullptr.evernotes.ui.theme.LocalNoteFontFamily

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as EdgeNotesApp).container
        setContent {
            EdgeNotesTheme {
                val noteFamily by container.noteFonts.family.collectAsState()
                CompositionLocalProvider(LocalNoteFontFamily provides noteFamily) {
                    AppNav(container)
                }
            }
        }
    }
}
