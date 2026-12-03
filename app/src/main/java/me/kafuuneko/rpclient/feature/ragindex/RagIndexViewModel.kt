package me.kafuuneko.rpclient.feature.ragindex

import android.content.Context
import java.io.File
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.ragindex.presentation.RagChunkView
import me.kafuuneko.rpclient.feature.ragindex.presentation.RagIndexDialogState
import me.kafuuneko.rpclient.feature.ragindex.presentation.RagIndexUiIntent
import me.kafuuneko.rpclient.feature.ragindex.presentation.RagIndexUiState
import me.kafuuneko.rpclient.feature.ragindex.presentation.RagScopeGroup
import me.kafuuneko.rpclient.libs.core.CoreViewModel
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.rag.MemoryFileStore
import me.kafuuneko.rpclient.libs.rag.RagIndexService
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.RagChunkOwner
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.LorebookRepository
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 索引详情页状态持有者。
 *
 * 核心职责与调度：
 * - 按范围聚合索引统计，解析会话与世界书名称，让用户能看到索引里有什么。
 * - 展开范围时加载片段明细；支持清空范围与从记忆文件恢复会话记忆。
 * - 记忆文件支持查看与导出，作为摘要的持久化兜底。
 */
class RagIndexViewModel : CoreViewModel<RagIndexUiIntent, RagIndexUiState>(
    RagIndexUiState.None
), KoinComponent {
    private val mRagIndexService by inject<RagIndexService>()
    private val mAppDatabase by inject<AppDatabase>()
    private val mChatRepository by inject<ChatRepository>()
    private val mLorebookRepository by inject<LorebookRepository>()
    private val mMemoryFileStore by inject<MemoryFileStore>()

    private val mRagChunkDao = mAppDatabase.getRagChunkDao()

    private val mContext by inject<Context>()

    /** 导出进行中的提示去重，避免重复覆盖文件名时间戳。 */
    private var mExporting = false

    /** 初始化页面并加载范围统计。 */
    @UiIntentObserver(RagIndexUiIntent.Init::class)
    private suspend fun onInit() {
        if (getOrNull<RagIndexUiState.Normal>() != null) return
        RagIndexUiState.Normal().setup()
        loadGroups()
    }

    /** 返回上一页。 */
    @UiIntentObserver(RagIndexUiIntent.Back::class)
    private fun onBack() {
        RagIndexUiState.Finished.setup()
    }

    /** 展开或收起一个范围；展开时加载片段明细。 */
    @UiIntentObserver(RagIndexUiIntent.ToggleExpand::class)
    private suspend fun onToggleExpand(intent: RagIndexUiIntent.ToggleExpand) {
        val state = getOrNull<RagIndexUiState.Normal>() ?: return
        if (state.expandedScopeId == intent.scopeId) {
            state.copy(expandedScopeId = null, expandedChunks = emptyList()).setup()
            return
        }
        state.copy(
            expandedScopeId = intent.scopeId,
            expandedChunks = emptyList(),
            loadingChunks = true,
        ).setup()
        val chunks = mRagChunkDao.findChunksByScope(intent.scopeId).map { chunk ->
            RagChunkView(
                ownerType = chunk.ownerType,
                ownerId = chunk.ownerId,
                chunkIndex = chunk.chunkIndex,
                text = chunk.text,
                modelId = chunk.modelId,
            )
        }
        getOrNull<RagIndexUiState.Normal>()?.copy(
            expandedChunks = chunks,
            loadingChunks = false,
        )?.setup()
    }

    /** 请求确认清空一个范围的索引。 */
    @UiIntentObserver(RagIndexUiIntent.ShowClearConfirm::class)
    private fun onShowClearConfirm(intent: RagIndexUiIntent.ShowClearConfirm) {
        getOrNull<RagIndexUiState.Normal>()?.copy(
            dialogState = RagIndexDialogState.ConfirmClear(intent.scopeId, intent.title),
        )?.setup()
    }

    /** 清空一个范围的索引并刷新统计。 */
    @UiIntentObserver(RagIndexUiIntent.ClearScope::class)
    private suspend fun onClearScope(intent: RagIndexUiIntent.ClearScope) {
        val state = getOrNull<RagIndexUiState.Normal>() ?: return
        state.copy(busy = true, dialogState = null).setup()
        mRagIndexService.clearScope(intent.scopeId)
        loadGroups()
        getOrNull<RagIndexUiState.Normal>()?.copy(busy = false)?.setup()
    }

    /** 查看会话记忆文件全文。 */
    @UiIntentObserver(RagIndexUiIntent.ShowMemoryFile::class)
    private fun onShowMemoryFile(intent: RagIndexUiIntent.ShowMemoryFile) {
        val content = mMemoryFileStore.readAll(intent.sessionId)
        getOrNull<RagIndexUiState.Normal>()?.copy(
            dialogState = RagIndexDialogState.MemoryFile(
                sessionId = intent.sessionId,
                content = content.ifBlank {
                    mContext.getString(R.string.rag_memory_file_empty)
                },
            ),
        )?.setup()
    }

    /** 从记忆文件恢复可检索记忆并刷新统计。 */
    @UiIntentObserver(RagIndexUiIntent.RestoreMemoryFile::class)
    private suspend fun onRestoreMemoryFile(intent: RagIndexUiIntent.RestoreMemoryFile) {
        val state = getOrNull<RagIndexUiState.Normal>() ?: return
        val sections = mMemoryFileStore.readSections(intent.sessionId)
        if (sections.isEmpty()) {
            state.copy(
                dialogState = RagIndexDialogState.Info(
                    mContext.getString(R.string.rag_memory_file_empty),
                ),
            ).setup()
            return
        }
        state.copy(busy = true).setup()
        val written = mRagIndexService.indexMemoryFileSections(
            sessionId = intent.sessionId,
            sections = sections.map { section -> section.body },
        )
        loadGroups()
        getOrNull<RagIndexUiState.Normal>()?.copy(
            busy = false,
            dialogState = RagIndexDialogState.Info(
                mContext.getString(R.string.rag_memory_restored, written),
            ),
        )?.setup()
    }

    /** 导出会话记忆文件到公共下载目录。 */
    @UiIntentObserver(RagIndexUiIntent.ExportMemoryFile::class)
    private fun onExportMemoryFile(intent: RagIndexUiIntent.ExportMemoryFile) {
        if (mExporting) return
        if (!mMemoryFileStore.exists(intent.sessionId)) {
            getOrNull<RagIndexUiState.Normal>()?.copy(
                dialogState = RagIndexDialogState.Info(
                    mContext.getString(R.string.rag_memory_file_empty),
                ),
            )?.setup()
            return
        }
        mExporting = true
        val content = mMemoryFileStore.readAll(intent.sessionId)
        runCatching {
            val dir = File("/sdcard/Download/DSH-Go")
            dir.mkdirs()
            val target = File(dir, "RPClient记忆-chat-${intent.sessionId}.txt")
            target.writeText(content)
            mContext.getString(R.string.rag_memory_exported, target.absolutePath)
        }.onSuccess { message ->
            mExporting = false
            getOrNull<RagIndexUiState.Normal>()?.copy(
                dialogState = RagIndexDialogState.Info(message),
            )?.setup()
        }.onFailure {
            mExporting = false
            getOrNull<RagIndexUiState.Normal>()?.copy(
                dialogState = RagIndexDialogState.Info(
                    mContext.getString(R.string.rag_memory_export_failed),
                ),
            )?.setup()
        }
    }

    /** 关闭当前弹窗。 */
    @UiIntentObserver(RagIndexUiIntent.DismissDialog::class)
    private fun onDismissDialog() {
        getOrNull<RagIndexUiState.Normal>()?.copy(dialogState = null)?.setup()
    }

    /** 重新加载范围统计并解析展示名称。 */
    private suspend fun loadGroups() {
        val stats = mRagChunkDao.readScopeStats()
        // 同一范围的多类片段合并为一张卡片，按最近写入排序。
        val grouped = stats.groupBy { stat -> stat.scopeId }
        val groups = grouped.map { (scopeId, rows) ->
            val isSession = rows.any { row -> row.ownerType != RagChunkOwner.WorldBookEntry }
            val title = if (isSession) {
                mChatRepository.getSessionById(scopeId)?.title
                    ?: mContext.getString(R.string.rag_scope_session_fallback, scopeId)
            } else {
                mLorebookRepository.getLorebookById(scopeId)?.name
                    ?: mContext.getString(R.string.rag_scope_lorebook_fallback, scopeId)
            }
            RagScopeGroup(
                scopeId = scopeId,
                title = title,
                isSession = isSession,
                messageChunks = rows.firstOrNull { it.ownerType == RagChunkOwner.ChatMessage }?.chunkCount ?: 0L,
                summaryChunks = rows.firstOrNull { it.ownerType == RagChunkOwner.ChatSummary }?.chunkCount ?: 0L,
                memoryChunks = rows.firstOrNull { it.ownerType == RagChunkOwner.MemoryFile }?.chunkCount ?: 0L,
                worldBookChunks = rows.firstOrNull { it.ownerType == RagChunkOwner.WorldBookEntry }?.chunkCount ?: 0L,
                chunkCount = rows.sumOf { it.chunkCount },
                lastIndexedAt = rows.maxOf { it.lastIndexedAt },
                hasMemoryFile = isSession && mMemoryFileStore.exists(scopeId),
                memoryFileBytes = if (isSession) mMemoryFileStore.sizeBytes(scopeId) else 0L,
                memorySectionCount = if (isSession) mMemoryFileStore.sectionCount(scopeId) else 0,
            )
        }.sortedByDescending { group -> group.lastIndexedAt }
        getOrNull<RagIndexUiState.Normal>()?.copy(groups = groups)?.setup()
    }
}
