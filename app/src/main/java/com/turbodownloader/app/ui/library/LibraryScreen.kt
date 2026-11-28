package com.turbodownloader.app.ui.library

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.turbodownloader.app.TurboApp
import com.turbodownloader.app.core.Fmt
import com.turbodownloader.app.data.DownloadEntity
import com.turbodownloader.app.data.FileCategory
import com.turbodownloader.app.ui.common.EmptyState
import com.turbodownloader.app.ui.common.ScreenHeader
import com.turbodownloader.app.ui.player.PlayerActivity
import com.turbodownloader.app.ui.theme.TurboColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SortOrder(val label: String) { NEWEST("Newest first"), OLDEST("Oldest first"), NAME("Name A–Z"), SIZE("Largest first") }

data class LibraryUi(
    val category: FileCategory = FileCategory.VIDEO,
    val query: String = "",
    val sort: SortOrder = SortOrder.NEWEST,
    val items: List<DownloadEntity> = emptyList(),
    val counts: Map<FileCategory, Int> = emptyMap(),
)

class LibraryViewModel : ViewModel() {
    private val c = TurboApp.container
    private val category = MutableStateFlow(FileCategory.VIDEO)
    private val query = MutableStateFlow("")
    private val sort = MutableStateFlow(SortOrder.NEWEST)
    val message = MutableStateFlow<String?>(null)

    val ui: StateFlow<LibraryUi> = combine(c.dao.observeCompleted(), category, query, sort) { all, cat, q, s ->
        val counts = all.groupingBy { it.category }.eachCount()
        val filtered = all.filter { it.category == cat }
            .filter { q.isBlank() || it.fileName.contains(q, ignoreCase = true) || it.title.contains(q, ignoreCase = true) }
        val sorted = when (s) {
            SortOrder.NEWEST -> filtered.sortedByDescending { it.completedAt }
            SortOrder.OLDEST -> filtered.sortedBy { it.completedAt }
            SortOrder.NAME -> filtered.sortedBy { it.fileName.lowercase() }
            SortOrder.SIZE -> filtered.sortedByDescending { it.finalSize }
        }
        LibraryUi(cat, q, s, sorted, counts)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LibraryUi())

    fun setCategory(v: FileCategory) { category.value = v }
    fun setQuery(v: String) { query.value = v }
    fun setSort(v: SortOrder) { sort.value = v }

    fun rename(e: DownloadEntity, newName: String) {
        val clean = Fmt.safeFileName(newName.substringBeforeLast('.').ifBlank { newName })
        viewModelScope.launch {
            try {
                val r = withContext(Dispatchers.IO) { c.storage.rename(e, clean) }
                c.dao.update(e.copy(fileName = r.displayName, contentUri = r.contentUri, filePath = r.filePath))
                message.value = "Renamed to ${r.displayName}"
            } catch (ex: Exception) {
                message.value = "Couldn't rename: ${ex.message}"
            }
        }
    }

    fun delete(e: DownloadEntity, deleteFile: Boolean) {
        viewModelScope.launch {
            if (deleteFile) {
                val ok = withContext(Dispatchers.IO) { c.storage.delete(e) }
                if (!ok) {
                    message.value = "Couldn't delete the file (it may have been moved or belongs to another app). Removed from the list."
                }
            }
            c.dao.delete(e.id)
        }
    }

    fun exists(e: DownloadEntity) = c.storage.exists(e)
}

@Composable
fun LibraryScreen(vm: LibraryViewModel = viewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var sortMenu by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<DownloadEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<DownloadEntity?>(null) }

    LaunchedEffect(message) {
        message?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            vm.message.value = null
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Library", "${ui.counts.values.sum()} completed downloads") {
            Box {
                IconButton(onClick = { sortMenu = true }) { Icon(Icons.Filled.Sort, contentDescription = "Sort") }
                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                    SortOrder.entries.forEach { s ->
                        DropdownMenuItem(
                            text = { Text((if (s == ui.sort) "✓  " else "     ") + s.label) },
                            onClick = { vm.setSort(s); sortMenu = false },
                        )
                    }
                }
            }
        }
        ScrollableTabRow(
            selectedTabIndex = FileCategory.entries.indexOf(ui.category),
            edgePadding = 12.dp,
            containerColor = MaterialTheme.colorScheme.background,
        ) {
            FileCategory.entries.forEach { cat ->
                Tab(
                    selected = ui.category == cat,
                    onClick = { vm.setCategory(cat) },
                    text = { Text("${cat.label} (${ui.counts[cat] ?: 0})") },
                )
            }
        }
        OutlinedTextField(
            value = ui.query,
            onValueChange = vm::setQuery,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            placeholder = { Text("Search downloads") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
        )
        if (ui.items.isEmpty()) {
            EmptyState(
                Icons.Filled.Folder,
                if (ui.query.isBlank()) "Nothing here yet" else "No matches",
                if (ui.query.isBlank()) "Finished ${ui.category.label.lowercase()} appear here." else "Try a different search.",
            )
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(ui.items, key = { it.id }) { e ->
                    LibraryItem(
                        e = e,
                        onPlay = { play(context, e, vm) },
                        onShare = {
                            val i = TurboApp.container.storage.shareIntent(e)
                            if (i != null) context.startActivity(i)
                            else Toast.makeText(context, "The file no longer exists.", Toast.LENGTH_SHORT).show()
                        },
                        onRename = { renameTarget = e },
                        onDelete = { deleteTarget = e },
                    )
                }
            }
        }
    }

    renameTarget?.let { e ->
        var name by remember(e.id) { mutableStateOf(e.fileName.substringBeforeLast('.')) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename") },
            text = {
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("File name") })
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = { vm.rename(e, name); renameTarget = null },
                ) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } },
        )
    }

    deleteTarget?.let { e ->
        var alsoFile by remember(e.id) { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete download?") },
            text = {
                Column {
                    Text(e.fileName)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { alsoFile = !alsoFile }) {
                        Checkbox(checked = alsoFile, onCheckedChange = { alsoFile = it })
                        Text("Also delete the file from storage")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.delete(e, alsoFile); deleteTarget = null }) { Text("Delete", color = TurboColors.Error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } },
        )
    }
}

private fun play(context: Context, e: DownloadEntity, vm: LibraryViewModel) {
    val storage = TurboApp.container.storage
    val uri = storage.uriFor(e)
    if (uri == null || !vm.exists(e)) {
        Toast.makeText(context, "The file no longer exists. It may have been moved or deleted.", Toast.LENGTH_LONG).show()
        return
    }
    if (e.category == FileCategory.VIDEO || e.category == FileCategory.MUSIC) {
        context.startActivity(PlayerActivity.intent(context, uri, e.fileName))
    } else {
        try {
            storage.openIntent(e)?.let { context.startActivity(it) }
        } catch (ex: ActivityNotFoundException) {
            Toast.makeText(context, "No app installed can open this file.", Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
private fun LibraryItem(
    e: DownloadEntity,
    onPlay: () -> Unit,
    onShare: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.clickable(onClick = onPlay),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(TurboColors.headerGradient),
                contentAlignment = Alignment.Center,
            ) {
                val icon = when (e.category) {
                    FileCategory.VIDEO -> Icons.Filled.Movie
                    FileCategory.MUSIC -> Icons.Filled.MusicNote
                    FileCategory.DOCUMENT -> Icons.Filled.Description
                    FileCategory.OTHER -> Icons.Filled.InsertDriveFile
                }
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                if (e.thumbnailUrl != null && (e.category == FileCategory.VIDEO || e.category == FileCategory.MUSIC)) {
                    AsyncImage(
                        model = e.thumbnailUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(e.fileName, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    "${Fmt.bytes(e.finalSize)} · ${e.formatLabel}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    Fmt.date(e.completedAt),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onPlay) {
                Icon(
                    if (e.category == FileCategory.VIDEO || e.category == FileCategory.MUSIC) Icons.Filled.PlayArrow else Icons.Filled.Description,
                    contentDescription = "Open",
                )
            }
            IconButton(onClick = onShare) { Icon(Icons.Filled.Share, contentDescription = "Share") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = { Icon(Icons.Filled.DriveFileRenameOutline, contentDescription = null) },
                        onClick = { menu = false; onRename() },
                    )
                    DropdownMenuItem(
                        text = { Text("Delete") },
                        leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                        onClick = { menu = false; onDelete() },
                    )
                }
            }
        }
    }
}
