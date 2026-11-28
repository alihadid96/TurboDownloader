package com.turbodownloader.app.ui.settings

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.turbodownloader.app.BuildConfig
import com.turbodownloader.app.TurboApp
import com.turbodownloader.app.core.Fmt
import com.turbodownloader.app.data.AppSettings
import com.turbodownloader.app.data.ThemeMode
import com.turbodownloader.app.ui.common.ScreenHeader
import com.turbodownloader.app.ui.common.SectionCard
import kotlinx.coroutines.launch

private data class Choice<T>(val value: T, val label: String)

@Composable
fun SettingsScreen() {
    val c = TurboApp.container
    val s by c.settings.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var dialog by remember { mutableStateOf<String?>(null) }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            runCatching { c.storage.persistTreePermission(uri) }
            scope.launch { c.settings.setCustomFolder(uri.toString()) }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        ScreenHeader("Settings", "Version ${BuildConfig.VERSION_NAME}")
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionCard {
                Text("Downloads", style = MaterialTheme.typography.titleMedium)
                ClickRow("Default video resolution", "${s.defaultResolution}p") { dialog = "res" }
                ClickRow("Default MP3 quality", "${s.defaultMp3Kbps} kbps") { dialog = "mp3" }
                Text("Maximum simultaneous downloads: ${s.maxSimultaneous}", style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = s.maxSimultaneous.toFloat(),
                    onValueChange = { v -> scope.launch { c.settings.setMaxSimultaneous(v.toInt()) } },
                    valueRange = 1f..6f,
                    steps = 4,
                )
                Text("Connections per download: ${s.connectionsPerDownload}", style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = s.connectionsPerDownload.toFloat(),
                    onValueChange = { v -> scope.launch { c.settings.setConnections(v.toInt()) } },
                    valueRange = 1f..8f,
                    steps = 6,
                )
                ClickRow(
                    "Speed limit",
                    if (s.speedLimitBps <= 0) "Unlimited" else Fmt.speed(s.speedLimitBps),
                ) { dialog = "limit" }
                SwitchRow("Wi-Fi only", "Pause downloads on mobile data", s.wifiOnly) {
                    scope.launch { c.settings.setWifiOnly(it) }
                }
            }

            SectionCard {
                Text("Storage", style = MaterialTheme.typography.titleMedium)
                val folderName = s.customFolderUri?.let {
                    runCatching { DocumentFile.fromTreeUri(context, Uri.parse(it))?.name }.getOrNull() ?: "Custom folder"
                }
                ClickRow(
                    "Download location",
                    folderName ?: "Movies, Music and Download folders (TurboDownloader)",
                ) { folderPicker.launch(null) }
                if (s.customFolderUri != null) {
                    TextButton(onClick = { scope.launch { c.settings.setCustomFolder(null) } }) {
                        Text("Use default folders")
                    }
                }
                Text(
                    "Free space: ${Fmt.bytes(c.storage.availableBytes())}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SectionCard {
                Text("Appearance & notifications", style = MaterialTheme.typography.titleMedium)
                ClickRow("Theme", when (s.themeMode) {
                    ThemeMode.DARK -> "Dark"
                    ThemeMode.LIGHT -> "Light"
                    ThemeMode.SYSTEM -> "Follow system"
                }) { dialog = "theme" }
                SwitchRow("Progress notification", "Show speed and progress while downloading", s.notifyProgress) {
                    scope.launch { c.settings.setNotifyProgress(it) }
                }
                SwitchRow("Completion notifications", "Notify when a download finishes or fails", s.notifyComplete) {
                    scope.launch { c.settings.setNotifyComplete(it) }
                }
                SwitchRow(
                    "Detect copied links",
                    "When you open the app, offer to analyze a link you copied",
                    s.clipboardDetection,
                ) { scope.launch { c.settings.setClipboardDetection(it) } }
            }

            SectionCard {
                Text("History", style = MaterialTheme.typography.titleMedium)
                ClickRow("Clear download history", "Removes finished items from the list. Files stay on your device.") {
                    dialog = "clear"
                }
            }

            Text(
                "Turbo Downloader only downloads media that is openly accessible. It does not bypass DRM, " +
                    "encryption, sign-ins or the download restrictions of services such as YouTube. MP3 encoding " +
                    "uses the LAME encoder (LGPL).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(4.dp),
            )
            Spacer(Modifier.height(24.dp))
        }
    }

    when (dialog) {
        "res" -> ChoiceDialog(
            "Default video resolution",
            listOf(1080, 720, 480, 144).map { Choice(it, "${it}p") },
            s.defaultResolution,
            onDismiss = { dialog = null },
        ) { v -> scope.launch { c.settings.setDefaultResolution(v) } }
        "mp3" -> ChoiceDialog(
            "Default MP3 quality",
            listOf(320, 192, 128).map { Choice(it, "$it kbps") },
            s.defaultMp3Kbps,
            onDismiss = { dialog = null },
        ) { v -> scope.launch { c.settings.setDefaultMp3(v) } }
        "limit" -> ChoiceDialog(
            "Speed limit",
            listOf(0L, 256L * 1024, 512L * 1024, 1024L * 1024, 2L * 1024 * 1024, 5L * 1024 * 1024, 10L * 1024 * 1024)
                .map { Choice(it, if (it == 0L) "Unlimited" else Fmt.speed(it)) },
            s.speedLimitBps,
            onDismiss = { dialog = null },
        ) { v -> scope.launch { c.settings.setSpeedLimit(v) } }
        "theme" -> ChoiceDialog(
            "Theme",
            listOf(Choice(ThemeMode.DARK, "Dark"), Choice(ThemeMode.LIGHT, "Light"), Choice(ThemeMode.SYSTEM, "Follow system")),
            s.themeMode,
            onDismiss = { dialog = null },
        ) { v -> scope.launch { c.settings.setTheme(v) } }
        "clear" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Clear history?") },
            text = { Text("Finished and failed items will be removed from the app. Downloaded files are not deleted.") },
            confirmButton = {
                TextButton(onClick = {
                    dialog = null
                    scope.launch {
                        c.dao.clearHistory()
                        Toast.makeText(context, "History cleared", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ClickRow(title: String, value: String, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun <T> ChoiceDialog(
    title: String,
    choices: List<Choice<T>>,
    selected: T,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                choices.forEach { ch ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(ch.value); onDismiss() }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = ch.value == selected, onClick = { onSelect(ch.value); onDismiss() })
                        Text(ch.label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
