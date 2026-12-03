package me.kafuuneko.rpclient.libs.room.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import me.kafuuneko.rpclient.libs.room.entity.RagChunkEntity
import me.kafuuneko.rpclient.libs.room.entity.RagChunkOwner
import me.kafuuneko.rpclient.libs.room.model.RagIndexStats

/** 本地 RAG 向量片段的数据库访问接口。 */
@Dao
interface RagChunkDao {
    /** 读取某来源实体的全部片段。 */
    @Query("SELECT * FROM rag_chunks WHERE ownerType = :ownerType AND ownerId = :ownerId")
    suspend fun findByOwner(ownerType: RagChunkOwner, ownerId: Long): List<RagChunkEntity>

    /** 删除某来源实体的全部片段。 */
    @Query("DELETE FROM rag_chunks WHERE ownerType = :ownerType AND ownerId = :ownerId")
    suspend fun deleteByOwner(ownerType: RagChunkOwner, ownerId: Long)

    /** 批量写入片段。 */
    @Insert
    suspend fun insertAll(chunks: List<RagChunkEntity>)

    /** 读取会话范围内的聊天消息与摘要片段。 */
    @Query(
        "SELECT * FROM rag_chunks WHERE scopeId = :sessionId " +
            "AND ownerType IN ('ChatMessage', 'ChatSummary', 'MemoryFile')"
    )
    suspend fun findConversationChunks(sessionId: Long): List<RagChunkEntity>

    /** 读取指定世界书的条目片段。 */
    @Query("SELECT * FROM rag_chunks WHERE scopeId = :lorebookId AND ownerType = 'WorldBookEntry'")
    suspend fun findWorldBookChunks(lorebookId: Long): List<RagChunkEntity>

    /** 读取某会话已建立索引的最大消息 ID，用于增量补充。 */
    @Query(
        """
        SELECT COALESCE(MAX(ownerId), 0) FROM rag_chunks
        WHERE scopeId = :sessionId AND ownerType = 'ChatMessage'
        """
    )
    suspend fun maxIndexedMessageId(sessionId: Long): Long

    /** 删除指定模型生成的片段，用于切换嵌入模型后重建索引。 */
    @Query("DELETE FROM rag_chunks WHERE modelId != :modelId")
    suspend fun deleteOtherModels(modelId: String): Int

    /** 清空全部向量片段。 */
    @Query("DELETE FROM rag_chunks")
    suspend fun deleteAll(): Int

    /** 按范围与来源类型统计片段数量，供索引详情页展示。 */
    @Query(
        """
        SELECT scopeId AS scopeId, ownerType AS ownerType,
               COUNT(*) AS chunkCount, COALESCE(MAX(updatedAt), 0) AS lastIndexedAt
        FROM rag_chunks
        GROUP BY scopeId, ownerType
        ORDER BY MAX(updatedAt) DESC
        """
    )
    suspend fun readScopeStats(): List<me.kafuuneko.rpclient.libs.room.model.RagScopeStat>

    /** 读取一个范围内的全部片段，按来源与片段序号排序。 */
    @Query("SELECT * FROM rag_chunks WHERE scopeId = :scopeId ORDER BY ownerType, ownerId, chunkIndex")
    suspend fun findChunksByScope(scopeId: Long): List<RagChunkEntity>

    /** 清除一个范围内的全部片段，用于会话或世界书索引重建。 */
    @Query("DELETE FROM rag_chunks WHERE scopeId = :scopeId")
    suspend fun deleteByScope(scopeId: Long): Int

    /** 读取索引统计。 */
    @Query(
        """
        SELECT COUNT(*) AS chunkCount,
               COALESCE(SUM(CASE WHEN ownerType = 'WorldBookEntry' THEN 1 ELSE 0 END), 0) AS worldBookChunkCount,
               COALESCE(SUM(CASE WHEN ownerType = 'ChatMessage' THEN 1 ELSE 0 END), 0) AS messageChunkCount,
               COALESCE(SUM(CASE WHEN ownerType = 'ChatSummary' THEN 1 ELSE 0 END), 0) AS summaryChunkCount,
               COALESCE(SUM(CASE WHEN ownerType = 'MemoryFile' THEN 1 ELSE 0 END), 0) AS memoryChunkCount,
               COALESCE(MAX(updatedAt), 0) AS lastIndexedAt
        FROM rag_chunks
        """
    )
    suspend fun readStats(): RagIndexStats
}
