package me.kafuuneko.rpclient.libs.room.model

import me.kafuuneko.rpclient.libs.room.entity.RagChunkOwner

/**
 * 单个检索范围内的片段统计。
 *
 * @property scopeId 检索范围 ID；聊天消息、摘要与记忆文件使用会话 ID，世界书条目使用世界书 ID。
 * @property ownerType 该统计行对应的来源类型。
 * @property chunkCount 该范围内的片段数量。
 * @property lastIndexedAt 最近一次写入时间，单位为毫秒。
 */
data class RagScopeStat(
    val scopeId: Long,
    val ownerType: RagChunkOwner,
    val chunkCount: Long,
    val lastIndexedAt: Long,
)
