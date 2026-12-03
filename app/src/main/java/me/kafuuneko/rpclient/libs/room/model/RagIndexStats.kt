package me.kafuuneko.rpclient.libs.room.model

/** 本地 RAG 索引统计，用于设置页展示与索引健康检查。 */
data class RagIndexStats(
    /** 片段总数。 */
    val chunkCount: Long = 0,
    /** 世界书条目片段数。 */
    val worldBookChunkCount: Long = 0,
    /** 聊天消息片段数。 */
    val messageChunkCount: Long = 0,
    /** 会话摘要片段数。 */
    val summaryChunkCount: Long = 0,
    /** 记忆文件恢复片段数。 */
    val memoryChunkCount: Long = 0,
    /** 最近一次写入索引的时间，单位为毫秒。 */
    val lastIndexedAt: Long = 0,
)
