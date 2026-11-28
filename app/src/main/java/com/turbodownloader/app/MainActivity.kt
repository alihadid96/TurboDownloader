package com.turbodownloader.app

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.turbodownloader.app.data.AppSettings
import com.turbodownloader.app.download.Notifications
import com.turbodownloader.app.ui.MainScreen
import com.turbodownloader.app.ui.home.HomeViewModel
import com.turbodownloader.app.ui.theme.TurboTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val home: HomeViewModel by viewModels()
    private var startTab by mutableStateOf<Pair<String, Long>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Resume downloads that were interrupted when the app was last closed.
        TurboApp.container.engine.recover()
        if (savedInstanceState == null) handleIntent(intent)

        setContent {
            val settings by TurboApp.container.settings.settings
                .collectAsStateWithLifecycle(initialValue = AppSettings(clipboardConsentAsked = true))
            TurboTheme(settings.themeMode) {
                MainScreen(home = home, startTab = startTab)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        intent.getStringExtra(Notifications.EXTRA_TAB)?.let { startTab = it to System.nanoTime() }
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
                startTab = "home" to System.nanoTime()
                home.analyzeShared(text)
            }
            Intent.ACTION_VIEW -> intent.dataString?.let {
                startTab = "home" to System.nanoTime()
                home.analyzeShared(it)
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Android 10+ only allows reading the clipboard while the app has focus.
        if (!hasFocus) return
        lifecycleScope.launch {
            if (!TurboApp.container.settings.current().clipboardDetection) return@launch
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val text = runCatching {
                cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString()
            }.getOrNull()
            home.onClipboard(text)
        }
    }
}
