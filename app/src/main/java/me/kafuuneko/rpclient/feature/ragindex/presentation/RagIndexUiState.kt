package me.kafuuneko.rpclient.feature.ragindex.presentation

import me.kafuuneko.rpclient.libs.room.entity.RagChunkOwner

/**
 * 检索范围在索引详情页中的分组。
 *
 * @property scopeId 范围 ID；会话使用会话 ID，世界书使用世界书 ID。
 * @property title 展示标题，通常为会话或世界书名称。
 * @property isSession 是否为会话范围。
 * @property messageChunks 聊天消息片段数。
 * @property summaryChunks 摘要片段数。
 * @property memoryChunks 记忆文件恢复片段数。
 * @property worldBookChunks 世界书条目片段数。
 * @property chunkCount 片段总数。
 * @property lastIndexedAt 最近写入时间，单位为毫秒。
 * @property hasMemoryFile 该范围是否存在持久化记忆文件（仅会话范围）。
 * @property memoryFileBytes 记忆文件大小，单位为字节。
 * @property memorySectionCount 记忆文件分节数量。
 */
data class RagScopeGroup(
    val scopeId: Long,
    val title: String,
    val isSession: Boolean,
    val messageChunks: Long = 0L,
    val summaryChunks: Long = 0L,
    val memoryChunks: Long = 0L,
    val worldBookChunks: Long = 0L,
    val chunkCount: Long = 0L,
    val lastIndexedAt: Long = 0L,
    val hasMemoryFile: Boolean = false,
    val memoryFileBytes: Long = 0L,
    val memorySectionCount: Int = 0,
)

/** 展开范围内单条片段的只读视图。 */
data class RagChunkView(
    val ownerType: RagChunkOwner,
    val ownerId: Long,
    val chunkIndex: Int,
    val text: String,
    val modelId: String,
)

/** 索引详情页弹窗状态。 */
sealed class RagIndexDialogState {
    /** 查看会话记忆文件全文。 */
    data class MemoryFile(
        val sessionId: Long,
        val content: String,
    ) : RagIndexDialogState()

    /** 确认清空一个范围的索引。 */
    data class ConfirmClear(
        val scopeId: Long,
        val title: String,
    ) : RagIndexDialogState()

    /** 轻量提示信息。 */
    data class Info(val text: String) : RagIndexDialogState()
}

/** 索引详情页状态。 */
sealed class RagIndexUiState {
    /** 初始占位。 */
    data object None : RagIndexUiState()

    /** 页面结束，触发退出。 */
    data object Finished : RagIndexUiState()

    /**
     * 正常展示状态。
     *
     * @property groups 按范围聚合的分组列表。
     * @property expandedScopeId 当前展开的范围 ID；null 表示全部收起。
     * @property expandedChunks 展开范围内加载出的片段。
     * @property loadingChunks 片段加载中。
     * @property busy 正在执行清除或恢复。
     * @property dialogState 当前弹窗；null 表示无弹窗。
     */
    data class Normal(
        val groups: List<RagScopeGroup> = emptyList(),
        val expandedScopeId: Long? = null,
        val expandedChunks: List<RagChunkView> = emptyList(),
        val loadingChunks: Boolean = false,
        val busy: Boolean = false,
        val dialogState: RagIndexDialogState? = null,
    ) : RagIndexUiState()
}
