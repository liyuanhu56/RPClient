package me.kafuuneko.rpclient.libs.room.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** 向量片段的所有者类型，区分世界书条目、聊天消息与摘要。 */
enum class RagChunkOwner {
    /** 世界书条目。 */
    WorldBookEntry,

    /** 普通聊天消息。 */
    ChatMessage,

    /** 会话摘要。 */
    ChatSummary,

    /** 从记忆文件恢复的历史摘要分节。 */
    MemoryFile
}

/**
 * 本地 RAG 向量片段。
 *
 * - 一个来源可以切分成多个片段，片段按 ownerType + ownerId 归组。
 * - vector 保存归一化后的单精度向量字节，供本地余弦检索使用。
 * - 全部数据都来自本机内容，检索过程不发起任何网络请求。
 */
@Entity(
    tableName = "rag_chunks",
    indices = [
        Index(value = ["ownerType", "ownerId"]),
        Index(value = ["scopeId", "ownerType"]),
        Index(value = ["modelId"]),
    ]
)
data class RagChunkEntity(
    /** 片段主键，由数据库自动生成。 */
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,

    /** 片段来源类型。 */
    val ownerType: RagChunkOwner,

    /** 片段来源实体的主键。 */
    val ownerId: Long,

    /** 检索范围 ID；聊天消息与摘要使用会话 ID，世界书条目使用世界书 ID。 */
    val scopeId: Long,

    /** 同一来源内的片段序号，从 0 开始。 */
    val chunkIndex: Int,

    /** 片段正文，检索命中后作为上下文注入。 */
    val text: String,

    /** 来源内容版本指纹，用于判断是否需要重新向量化。 */
    val sourceRevision: Long,

    /** 生成该向量时使用的嵌入模型标识。 */
    val modelId: String,

    /** 向量维度。 */
    val dimension: Int,

    /** 归一化后的向量字节，使用小端单精度存储。 */
    val vector: ByteArray,

    /** 最近一次写入时间，单位为毫秒。 */
    val updatedAt: Long,
)
