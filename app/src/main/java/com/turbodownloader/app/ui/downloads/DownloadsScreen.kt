package com.turbodownloader.app.ui.downloads

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.turbodownloader.app.TurboApp
import com.turbodownloader.app.core.Fmt
import com.turbodownloader.app.core.NetState
import com.turbodownloader.app.data.DownloadEntity
import com.turbodownloader.app.data.DownloadStatus
import com.turbodownloader.app.download.DownloadEngine
import com.turbodownloader.app.ui.common.EmptyState
import com.turbodownloader.app.ui.common.ScreenHeader
import com.turbodownloader.app.ui.theme.TurboColors
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class DownloadsUi(
    val items: List<DownloadEntity> = emptyList(),
    val stats: Map<Long, DownloadEngine.LiveStats> = emptyMap(),
    val summary: DownloadEngine.Summary = DownloadEngine.Summary(),
    val net: NetState = NetState(true, true, ""),
)

class DownloadsViewModel : ViewModel() {
    private val c = TurboApp.container
    val ui: StateFlow<DownloadsUi> = combine(
        c.dao.observeUnfinished(), c.engine.stats, c.engine.summary, c.network.state,
    ) { items, stats, summary, net -> DownloadsUi(items, stats, summary, net) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DownloadsUi())

    fun pause(id: Long) = c.engine.pause(id)
    fun resume(id: Long) = c.engine.resume(id)
    fun cancel(id: Long) = c.engine.cancel(id)
    fun retry(id: Long) = c.engine.retry(id)
    fun pauseAll() = c.engine.pauseAll()
    fun resumeAll() = c.engine.resumeAll()
}

@Composable
fun DownloadsScreen(vm: DownloadsViewModel = viewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            title = "Downloads",
            subtitle = if (ui.summary.activeCount > 0)
                "${ui.summary.activeCount} active · ${Fmt.speed(ui.summary.speedBps)}"
            else "${ui.items.size} in queue",
        ) {
            NetworkBadge(ui.net)
        }
        if (ui.items.isNotEmpty()) {
            Row(Modifier.padding(horizontal = 12.dp)) {
                TextButton(onClick = vm::pauseAll) {
                    Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp)); Text("Pause all")
                }
                TextButton(onClick = vm::resumeAll) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp)); Text("Resume all")
                }
            }
        }
        if (ui.items.isEmpty()) {
            EmptyState(Icons.Filled.CloudDownload, "No active downloads", "Analyze a link on the Home tab to start downloading.")
        } else {
            val active = ui.items.filter { it.status.isActive }
            val queue = ui.items.filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.WAITING_NETWORK }
            val other = ui.items.filter { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED }
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                section("Active", active, ui, vm)
                section("Queue", queue, ui, vm)
                section("Paused & failed", other, ui, vm)
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.section(
    title: String,
    list: List<DownloadEntity>,
    ui: DownloadsUi,
    vm: DownloadsViewModel,
) {
    if (list.isEmpty()) return
    item(key = "h_$title") {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
    }
    items(list, key = { it.id }) { e -> DownloadCard(e, ui.stats[e.id], vm) }
}

@Composable
private fun NetworkBadge(net: NetState) {
    val (icon, tint) = when {
        !net.connected -> Icons.Filled.WifiOff to TurboColors.Error
        net.unmetered -> Icons.Filled.Wifi to TurboColors.Success
        else -> Icons.Filled.SignalCellularAlt to TurboColors.Warning
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(net.label, style = MaterialTheme.typography.bodyMedium, color = tint)
    }
}

@Composable
private fun DownloadCard(e: DownloadEntity, stats: DownloadEngine.LiveStats?, vm: DownloadsViewModel) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(e.fileName, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${e.formatLabel} · ${statusText(e)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = statusColor(e.status),
                    )
                }
                when (e.status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.MERGING, DownloadStatus.CONVERTING,
                    DownloadStatus.QUEUED, DownloadStatus.WAITING_NETWORK ->
                        IconButton(onClick = { vm.pause(e.id) }) { Icon(Icons.Filled.Pause, contentDescription = "Pause") }
                    DownloadStatus.PAUSED ->
                        IconButton(onClick = { vm.resume(e.id) }) { Icon(Icons.Filled.PlayArrow, contentDescription = "Resume") }
                    DownloadStatus.FAILED ->
                        IconButton(onClick = { vm.retry(e.id) }) { Icon(Icons.Filled.Refresh, contentDescription = "Retry") }
                    else -> {}
                }
                IconButton(onClick = { vm.cancel(e.id) }) { Icon(Icons.Filled.Close, contentDescription = "Cancel") }
            }
            Spacer(Modifier.height(8.dp))
            val stage = e.status == DownloadStatus.CONVERTING || e.status == DownloadStatus.MERGING
            val fraction: Float? = when {
                stage -> e.stageProgress / 100f
                e.totalBytes > 0 -> (e.downloadedBytes.toFloat() / e.totalBytes).coerceIn(0f, 1f)
                else -> null
            }
            if (fraction != null) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    color = if (stage) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                )
            } else if (e.status == DownloadStatus.DOWNLOADING) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(6.dp))
            } else {
                LinearProgressIndicator(progress = { 0f }, modifier = Modifier.fillMaxWidth().height(6.dp))
            }
            Spacer(Modifier.height(6.dp))
            Row {
                val sizeText = if (e.totalBytes > 0) "${Fmt.bytes(e.downloadedBytes)} / ${Fmt.bytes(e.totalBytes)}"
                else Fmt.bytes(e.downloadedBytes)
                Text(
                    if (stage) "${e.stageProgress}%" else sizeText,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (e.status == DownloadStatus.DOWNLOADING && stats != null) {
                    Text(
                        "${Fmt.speed(stats.speedBps)} · ${Fmt.eta(stats.etaSec)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (fraction != null && !stage) {
                    Text("${(fraction * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
                }
            }
            e.errorMessage?.let {
                Spacer(Modifier.height(6.dp))
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (e.status == DownloadStatus.FAILED) TurboColors.Error else TurboColors.Warning,
                )
            }
        }
    }
}

private fun statusText(e: DownloadEntity): String = when (e.status) {
    DownloadStatus.QUEUED -> "Queued"
    DownloadStatus.DOWNLOADING -> if (e.audioUrl != null) "Downloading video + audio" else "Downloading"
    DownloadStatus.MERGING -> "Merging streams"
    DownloadStatus.CONVERTING -> "Converting to MP3"
    DownloadStatus.PAUSED -> "Paused" + if (!e.resumable && e.downloadedBytes > 0) " (server can't resume; will restart)" else ""
    DownloadStatus.WAITING_NETWORK -> "Waiting for network"
    DownloadStatus.FAILED -> "Failed"
    DownloadStatus.COMPLETED -> "Completed"
    DownloadStatus.CANCELLED -> "Cancelled"
}

@Composable
private fun statusColor(s: DownloadStatus): Color = when (s) {
    DownloadStatus.FAILED -> TurboColors.Error
    DownloadStatus.WAITING_NETWORK, DownloadStatus.PAUSED -> TurboColors.Warning
    DownloadStatus.DOWNLOADING, DownloadStatus.MERGING, DownloadStatus.CONVERTING -> MaterialTheme.colorScheme.primary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}
