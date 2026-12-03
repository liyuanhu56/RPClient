package me.kafuuneko.rpclient.libs.room.repository

import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.LlmCacheEntry
import me.kafuuneko.rpclient.libs.room.entity.LlmCacheKind
import me.kafuuneko.rpclient.libs.room.model.LlmCacheStats

/**
 * LLM 请求缓存仓库。
 *
 * - 负责响应缓存的读写、命中计数与过期清理。
 * - 同时记录多轮对话中保持稳定的提示词前缀，用于展示缓存覆盖面。
 * - 所有统计均为本地估算，不代表服务商账单。
 */
class LlmCacheRepository(
    private val mAppDatabase: AppDatabase
) {
    /** 缓存表访问入口，仅在仓库内暴露。 */
    private val mDao = mAppDatabase.getLlmCacheDao()

    /**
     * 读取仍然有效的响应缓存。
     *
     * @param cacheKey 请求内容指纹
     * @return 命中的缓存条目；不存在或已过期时为空
     */
    suspend fun findResponse(cacheKey: String): LlmCacheEntry? {
        val now = System.currentTimeMillis()
        val entry = mDao.findValid(cacheKey, now) ?: return null
        if (entry.kind != LlmCacheKind.Response) return null
        mDao.recordHit(cacheKey, now)
        return entry.copy(hitCount = entry.hitCount + 1, lastHitAt = now)
    }

    /**
     * 写入响应缓存。
     *
     * @param entry 待保存的缓存条目
     */
    suspend fun storeResponse(entry: LlmCacheEntry) {
        mDao.upsert(entry)
    }

    /**
     * 记录一次稳定提示词前缀的出现。
     *
     * 同一前缀再次出现时只增加命中次数，不覆盖原有创建时间。
     *
     * @param providerId 模型配置 ID
     * @param providerName 模型配置名称快照
     * @param model 模型名称快照
     * @param prefixHash 前缀指纹
     * @param estimatedTokens 前缀 Token 估算值
     */
    suspend fun observePrefix(
        providerId: Long?,
        providerName: String,
        model: String,
        prefixHash: String,
        estimatedTokens: Int,
    ) {
        val now = System.currentTimeMillis()
        val cacheKey = "$PREFIX_KEY_PREFIX$providerId:$prefixHash"
        val existing = mDao.findValid(cacheKey, now)
        if (existing == null) {
            mDao.upsert(
                LlmCacheEntry(
                    cacheKey = cacheKey,
                    kind = LlmCacheKind.PromptPrefix,
                    providerId = providerId,
                    providerName = providerName,
                    model = model,
                    prefixHash = prefixHash,
                    promptTokens = estimatedTokens,
                    createdAt = now,
                    lastHitAt = now,
                )
            )
        } else {
            mDao.recordHit(cacheKey, now)
        }
    }

    /** 清理已过期的缓存条目。 */
    suspend fun pruneExpired(): Int = mDao.deleteExpired(System.currentTimeMillis())

    /** 清空全部缓存条目。 */
    suspend fun clearAll(): Int = mDao.clearAll()

    /** 只清空响应缓存，保留前缀统计。 */
    suspend fun clearResponses(): Int = mDao.clearKind(LlmCacheKind.Response)

    /** 读取缓存汇总统计。 */
    suspend fun stats(): LlmCacheStats = mDao.readStats()

    companion object {
        /** 前缀条目使用独立键前缀，避免与响应条目冲突。 */
        private const val PREFIX_KEY_PREFIX = "prefix:"
    }
}
