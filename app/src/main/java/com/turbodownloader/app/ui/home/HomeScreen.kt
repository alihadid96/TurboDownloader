package com.turbodownloader.app.ui.home

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.turbodownloader.app.core.Fmt
import com.turbodownloader.app.provider.AnalysisResult
import com.turbodownloader.app.provider.MediaInfo
import com.turbodownloader.app.provider.MediaKind
import com.turbodownloader.app.ui.common.AppLogo
import com.turbodownloader.app.ui.common.MessageCard
import com.turbodownloader.app.ui.common.SectionCard
import com.turbodownloader.app.ui.theme.TurboColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(vm: HomeViewModel, needsLegacyStorage: Boolean) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) pendingAction?.invoke()
        pendingAction = null
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /** Runs [action] after making sure the app may write to shared storage (Android 8/9 only). */
    fun guarded(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needsLegacyStorage &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingAction = action
            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            action()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppLogo(44.dp)
            Spacer(Modifier.width(12.dp))
            Column {
                Text("Turbo Downloader", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Video & MP3 Downloader",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Clipboard suggestion
        state.clipboardUrl?.let { clip ->
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Link, contentDescription = null)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Link copied", style = MaterialTheme.typography.labelLarge)
                        Text(clip, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    }
                    TextButton(onClick = { vm.dismissClipboard() }) { Text("Dismiss") }
                    Button(onClick = { vm.analyzeShared(clip) }) { Text("Analyze") }
                }
            }
        }

        // URL input
        SectionCard {
            OutlinedTextField(
                value = state.url,
                onValueChange = vm::setUrl,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Paste a video, audio or file link") },
                leadingIcon = { Icon(Icons.Filled.Link, contentDescription = null) },
                trailingIcon = {
                    if (state.url.isNotEmpty()) {
                        IconButton(onClick = { vm.clear() }) { Icon(Icons.Filled.Clear, contentDescription = "Clear") }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { vm.analyze() }),
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
                        if (text.isNullOrBlank()) vm.setUrl("") else vm.setUrl(text.trim())
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Paste")
                }
                Button(
                    onClick = { vm.analyze() },
                    enabled = !state.analyzing,
                    modifier = Modifier.weight(1.4f),
                ) {
                    Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Analyze URL")
                }
            }
        }

        if (state.analyzing) {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Analyzing link…", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Detecting media formats and sizes",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { vm.cancelAnalyze() }) { Text("Cancel") }
                }
            }
        }

        when (val r = state.result) {
            is AnalysisResult.Failure -> MessageCard(Icons.Filled.ErrorOutline, "Can't use this link", r.message, TurboColors.Error)
            is AnalysisResult.NotPermitted -> MessageCard(Icons.Filled.Block, "${r.provider}: downloading not permitted", r.message, TurboColors.Warning)
            is AnalysisResult.Success -> ResultSection(
                info = r.info,
                state = state,
                vm = vm,
                onVideo = { guarded { vm.downloadVideo() } },
                onMp3 = { guarded { vm.downloadMp3() } },
                onOriginal = { guarded { vm.downloadOriginal() } },
            )
            null -> if (!state.analyzing) Tips()
        }
        Spacer(Modifier.height(24.dp))
    }

    state.duplicate?.let { d ->
        AlertDialog(
            onDismissRequest = { vm.dismissDuplicate() },
            title = { Text("Already downloaded") },
            text = { Text(HomeViewModel.describeExisting(d.existing) + "\n\nDownload it again?") },
            confirmButton = { TextButton(onClick = { vm.confirmDuplicate() }) { Text("Download again") } },
            dismissButton = { TextButton(onClick = { vm.dismissDuplicate() }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultSection(
    info: MediaInfo,
    state: HomeState,
    vm: HomeViewModel,
    onVideo: () -> Unit,
    onMp3: () -> Unit,
    onOriginal: () -> Unit,
) {
    SectionCard {
        // Preview
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(14.dp))
                .background(TurboColors.headerGradient),
            contentAlignment = Alignment.Center,
        ) {
            if (info.thumbnailUrl != null) {
                AsyncImage(
                    model = info.thumbnailUrl,
                    contentDescription = "Thumbnail",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                val icon = when (info.kind) {
                    MediaKind.VIDEO -> Icons.Filled.Movie
                    MediaKind.AUDIO -> Icons.Filled.MusicNote
                    MediaKind.FILE -> Icons.Filled.InsertDriveFile
                }
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
            }
            if (info.durationMs > 0) {
                Text(
                    Fmt.duration(info.durationMs),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(TurboColors.Ink.copy(alpha = 0.75f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = androidx.compose.ui.graphics.Color.White,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(info.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        val details = buildList {
            add(info.providerName)
            if (info.host.isNotBlank()) add(info.host)
            if (info.durationMs > 0) add(Fmt.duration(info.durationMs))
            val size = info.formats.firstOrNull()?.sizeBytes ?: -1
            if (info.kind != MediaKind.VIDEO && size > 0) add(Fmt.bytes(size))
            info.formats.firstOrNull()?.mimeType?.let { add(it) }
        }
        Text(details.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    if (info.kind == MediaKind.VIDEO && state.resolutions.isNotEmpty()) {
        SectionCard {
            Text("Video quality", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.resolutions.forEach { choice ->
                    val sizeText = choice.format?.sizeBytes?.takeIf { it > 0 }?.let { "~" + Fmt.bytes(it) }
                    FilterChip(
                        selected = state.selectedTier == choice.tier,
                        onClick = { vm.selectTier(choice.tier) },
                        enabled = choice.available,
                        label = {
                            Column(Modifier.padding(vertical = 6.dp)) {
                                Text(choice.label, fontWeight = FontWeight.SemiBold)
                                Text(
                                    when {
                                        !choice.available -> "Not available"
                                        sizeText != null -> sizeText
                                        else -> "Size unknown"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    )
                }
            }
            val selected = state.resolutions.firstOrNull { it.tier == state.selectedTier }?.format
            if (selected != null && selected.audioUrl != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Video and audio come as separate streams and will be merged automatically.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (selected != null && !selected.hasAudio) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "This rendition has no audio track.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TurboColors.Warning,
                )
            }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onVideo,
                enabled = state.selectedTier != null,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(Icons.Filled.Download, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Download Video")
            }
        }
    }

    if (info.kind == MediaKind.AUDIO || info.kind == MediaKind.FILE) {
        SectionCard {
            Text(if (info.kind == MediaKind.FILE) "File" else "Original audio", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = onOriginal,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(Icons.Filled.Download, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (info.kind == MediaKind.FILE) "Download File" else "Download Original")
            }
        }
    }

    if (info.audioSource != null && info.kind != MediaKind.FILE) {
        SectionCard {
            Text("MP3 audio", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(320, 192, 128).forEach { k ->
                    val est = if (info.durationMs > 0) Fmt.bytes(k * 1000L / 8 * info.durationMs / 1000) else null
                    FilterChip(
                        selected = state.mp3Kbps == k,
                        onClick = { vm.selectMp3(k) },
                        label = {
                            Column(Modifier.padding(vertical = 6.dp)) {
                                Text("$k kbps", fontWeight = FontWeight.SemiBold)
                                Text(est?.let { "~$it" } ?: "Size unknown", style = MaterialTheme.typography.bodyMedium)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.secondary,
                            selectedLabelColor = MaterialTheme.colorScheme.onSecondary,
                        ),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = onMp3,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.secondary),
            ) {
                Icon(Icons.Filled.AudioFile, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Download MP3")
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Saved to Music with title and cover art.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Tips() {
    SectionCard {
        Text("How it works", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        val tips = listOf(
            "Paste a direct video/audio link, an HLS (.m3u8) stream, or a web page that openly publishes its video.",
            "Or tap Share → Turbo Downloader in any app or in the built-in browser.",
            "Pick a resolution or an MP3 quality, then download. Large files use several connections for speed.",
            "Sites that don't permit downloads (YouTube, streaming services) show a notice instead.",
        )
        tips.forEach {
            Text("•  $it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
        }
    }
}
