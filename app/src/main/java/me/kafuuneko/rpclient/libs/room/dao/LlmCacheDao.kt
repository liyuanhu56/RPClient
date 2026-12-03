package me.kafuuneko.rpclient.libs.room.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import me.kafuuneko.rpclient.libs.room.entity.LlmCacheEntry
import me.kafuuneko.rpclient.libs.room.entity.LlmCacheKind
import me.kafuuneko.rpclient.libs.room.model.LlmCacheStats

/** LLM 请求缓存表的数据库访问接口。 */
@Dao
interface LlmCacheDao {
    /** 读取未过期的缓存条目；expiresAt 为 0 表示长期有效。 */
    @Query(
        """
        SELECT * FROM llm_cache_entries
        WHERE cacheKey = :cacheKey AND (expiresAt = 0 OR expiresAt > :now)
        LIMIT 1
        """
    )
    suspend fun findValid(cacheKey: String, now: Long): LlmCacheEntry?

    /** 按主键覆盖写入缓存条目。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: LlmCacheEntry)

    /** 记录一次命中并刷新最近命中时间。 */
    @Query(
        """
        UPDATE llm_cache_entries
        SET hitCount = hitCount + 1, lastHitAt = :now
        WHERE cacheKey = :cacheKey
        """
    )
    suspend fun recordHit(cacheKey: String, now: Long)

    /** 删除所有已过期条目。 */
    @Query("DELETE FROM llm_cache_entries WHERE expiresAt != 0 AND expiresAt <= :now")
    suspend fun deleteExpired(now: Long): Int

    /** 清空全部缓存条目。 */
    @Query("DELETE FROM llm_cache_entries")
    suspend fun clearAll(): Int

    /** 删除指定类型的全部条目。 */
    @Query("DELETE FROM llm_cache_entries WHERE kind = :kind")
    suspend fun clearKind(kind: LlmCacheKind): Int

    /** 读取缓存汇总统计，用于设置页展示。 */
    @Query(
        """
        SELECT COUNT(*) AS entryCount,
               COALESCE(SUM(CASE WHEN kind = 'Response' THEN 1 ELSE 0 END), 0) AS responseCount,
               COALESCE(SUM(CASE WHEN kind = 'PromptPrefix' THEN 1 ELSE 0 END), 0) AS prefixCount,
               COALESCE(SUM(hitCount), 0) AS hitCount,
               COALESCE(
                   SUM(
                       CASE WHEN kind = 'Response' THEN hitCount * (promptTokens + completionTokens)
                            ELSE 0 END
                   ),
                   0
               ) AS responseSavedTokens,
               COALESCE(
                   SUM(CASE WHEN kind = 'PromptPrefix' THEN hitCount * promptTokens ELSE 0 END),
                   0
               ) AS prefixSavedTokens,
               COALESCE(SUM(LENGTH(responseText)), 0) AS storedBytes
        FROM llm_cache_entries
        """
    )
    suspend fun readStats(): LlmCacheStats
}
