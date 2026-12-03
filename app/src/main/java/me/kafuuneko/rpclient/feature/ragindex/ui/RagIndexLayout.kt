package me.kafuuneko.rpclient.feature.ragindex.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.ragindex.presentation.RagChunkView
import me.kafuuneko.rpclient.feature.ragindex.presentation.RagIndexDialogState
import me.kafuuneko.rpclient.feature.ragindex.presentation.RagIndexUiIntent
import me.kafuuneko.rpclient.feature.ragindex.presentation.RagIndexUiState
import me.kafuuneko.rpclient.feature.ragindex.presentation.RagScopeGroup
import me.kafuuneko.rpclient.libs.room.entity.RagChunkOwner
import me.kafuuneko.rpclient.ui.widgets.AppPageScaffold
import me.kafuuneko.rpclient.ui.widgets.AppTopBar

/** 检索索引详情页布局：范围分组、片段明细与记忆文件操作。 */
@Composable
fun RagIndexLayout(
    uiState: RagIndexUiState,
    emit: RagIndexUiIntent.() -> Unit = {},
) {
    BackHandler(enabled = uiState is RagIndexUiState.Normal, onBack = { RagIndexUiIntent.Back.emit() })
    when (uiState) {
        RagIndexUiState.None -> Unit
        RagIndexUiState.Finished -> Unit
        is RagIndexUiState.Normal -> {
            RagIndexContent(uiState, emit)
            RagIndexDialogs(uiState.dialogState, emit)
        }
    }
}

/** 组合导航栏与分组列表。 */
@Composable
private fun RagIndexContent(
    uiState: RagIndexUiState.Normal,
    emit: RagIndexUiIntent.() -> Unit,
) {
    AppPageScaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            AppTopBar(title = stringResource(R.string.rag_index_detail_title), onBack = { RagIndexUiIntent.Back.emit() })
        },
        content = { paddingValues ->
            if (uiState.groups.isEmpty()) {
                EmptyIndexView(paddingValues)
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(uiState.groups, key = { group -> group.scopeId }) { group ->
                        ScopeGroupCard(
                            group = group,
                            expanded = uiState.expandedScopeId == group.scopeId,
                            chunks = if (uiState.expandedScopeId == group.scopeId) uiState.expandedChunks else emptyList(),
                            loadingChunks = uiState.loadingChunks && uiState.expandedScopeId == group.scopeId,
                            busy = uiState.busy,
                            emit = emit,
                        )
                    }
                }
            }
        },
    )
}

/** 索引为空时的占位说明。 */
@Composable
private fun EmptyIndexView(paddingValues: PaddingValues) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(paddingValues)
            .padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.rag_index_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // 空态同时说明隔离规则，回应用户对串台的担忧。
        Text(
            text = stringResource(R.string.rag_index_isolation_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 单个范围的卡片：统计、记忆文件操作与可展开的片段明细。 */
@Composable
private fun ScopeGroupCard(
    group: RagScopeGroup,
    expanded: Boolean,
    chunks: List<RagChunkView>,
    loadingChunks: Boolean,
    busy: Boolean,
    emit: RagIndexUiIntent.() -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !busy) { RagIndexUiIntent.ToggleExpand(group.scopeId).emit() },
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = group.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = groupCompositionText(group),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                }
                if (busy) {
                    Text(
                        text = stringResource(R.string.rag_index_working),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            // 会话范围提供记忆文件操作：查看、恢复检索、导出。
            if (group.isSession) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(enabled = !busy, onClick = { RagIndexUiIntent.ShowMemoryFile(group.scopeId).emit() }) {
                        Icon(
                            imageVector = Icons.Rounded.Visibility,
                            contentDescription = stringResource(R.string.rag_memory_view),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    IconButton(enabled = !busy, onClick = { RagIndexUiIntent.RestoreMemoryFile(group.scopeId).emit() }) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.rag_memory_restore),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    IconButton(enabled = !busy, onClick = { RagIndexUiIntent.ExportMemoryFile(group.scopeId).emit() }) {
                        Icon(
                            imageVector = Icons.Rounded.SaveAlt,
                            contentDescription = stringResource(R.string.rag_memory_export),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (group.hasMemoryFile) {
                        Text(
                            text = stringResource(
                                R.string.rag_memory_file_summary,
                                group.memorySectionCount,
                                group.memoryFileBytes / 1024,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .weight(1f)
                                .align(Alignment.CenterVertically),
                        )
                    }
                }
            }
            if (expanded) {
                if (loadingChunks) {
                    Text(
                        text = stringResource(R.string.rag_index_loading_chunks),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (chunks.isEmpty()) {
                    Text(
                        text = stringResource(R.string.rag_index_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    chunks.take(80).forEach { chunk -> ChunkRow(chunk) }
                    if (chunks.size > 80) {
                        Text(
                            text = stringResource(R.string.rag_index_more_chunks, chunks.size - 80),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                // 清空只影响当前范围，避免误删其他会话或世界书。
                TextButton(enabled = !busy, onClick = {
                    RagIndexUiIntent.ShowClearConfirm(group.scopeId, group.title).emit()
                }) {
                    Icon(imageVector = Icons.Rounded.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.rag_index_clear_scope),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

/** 拼接分组副标题：来源构成与片段总数。 */
@Composable
private fun groupCompositionText(group: RagScopeGroup): String {
    val parts = mutableListOf<String>()
    if (group.messageChunks > 0) {
        parts.add(stringResource(R.string.rag_chunk_label_messages, group.messageChunks))
    }
    if (group.summaryChunks > 0) {
        parts.add(stringResource(R.string.rag_chunk_label_summaries, group.summaryChunks))
    }
    if (group.memoryChunks > 0) {
        parts.add(stringResource(R.string.rag_chunk_label_memory, group.memoryChunks))
    }
    if (group.worldBookChunks > 0) {
        parts.add(stringResource(R.string.rag_chunk_label_lorebook, group.worldBookChunks))
    }
    if (parts.isEmpty()) parts.add("0")
    return parts.joinToString(" · ")
}

/** 单条片段行：来源标签加正文预览。 */
@Composable
private fun ChunkRow(chunk: RagChunkView) {
    val label = when (chunk.ownerType) {
        RagChunkOwner.ChatMessage -> stringResource(R.string.rag_chunk_label_message_id, chunk.ownerId)
        RagChunkOwner.ChatSummary -> stringResource(R.string.rag_chunk_label_summaries_short)
        RagChunkOwner.MemoryFile -> stringResource(R.string.rag_chunk_label_memory_id, chunk.ownerId)
        RagChunkOwner.WorldBookEntry -> stringResource(R.string.rag_chunk_label_entry_id, chunk.ownerId)
    }
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Text(
            text = "$label · ${chunk.chunkIndex} · ${chunk.modelId}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = chunk.text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 弹窗分发。 */
@Composable
private fun RagIndexDialogs(
    dialogState: RagIndexDialogState?,
    emit: RagIndexUiIntent.() -> Unit,
) {
    when (dialogState) {
        is RagIndexDialogState.MemoryFile -> MemoryFileDialog(dialogState.content, emit)
        is RagIndexDialogState.ConfirmClear -> ClearConfirmDialog(dialogState, emit)
        is RagIndexDialogState.Info -> InfoDialog(dialogState.text, emit)
        null -> Unit
    }
}

/** 记忆文件全文查看弹窗。 */
@Composable
private fun MemoryFileDialog(
    content: String,
    emit: RagIndexUiIntent.() -> Unit,
) {
    AlertDialog(
        onDismissRequest = { RagIndexUiIntent.DismissDialog.emit() },
        title = { Text(stringResource(R.string.rag_memory_view)) },
        text = {
            LazyColumn(modifier = Modifier.height(360.dp)) {
                item {
                    Text(text = content, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { RagIndexUiIntent.DismissDialog.emit() }) {
                Text(stringResource(R.string.close))
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    )
}

/** 清空范围确认弹窗。 */
@Composable
private fun ClearConfirmDialog(
    state: RagIndexDialogState.ConfirmClear,
    emit: RagIndexUiIntent.() -> Unit,
) {
    AlertDialog(
        onDismissRequest = { RagIndexUiIntent.DismissDialog.emit() },
        title = { Text(stringResource(R.string.rag_index_clear_scope)) },
        text = { Text(stringResource(R.string.rag_index_clear_scope_hint, state.title)) },
        confirmButton = {
            TextButton(onClick = { RagIndexUiIntent.ClearScope(state.scopeId).emit() }) {
                Text(stringResource(R.string.confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = { RagIndexUiIntent.DismissDialog.emit() }) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

/** 轻量提示弹窗。 */
@Composable
private fun InfoDialog(text: String, emit: RagIndexUiIntent.() -> Unit) {
    AlertDialog(
        onDismissRequest = { RagIndexUiIntent.DismissDialog.emit() },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = { RagIndexUiIntent.DismissDialog.emit() }) {
                Text(stringResource(R.string.confirm))
            }
        },
    )
}
