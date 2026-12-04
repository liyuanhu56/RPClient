package me.kafuuneko.rpclient.libs.room.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v6 → v7：新建 LLM 请求缓存表。
 *
 * 手写迁移替代 AutoMigration：中间版本的导出 schema（7.json）未随仓库提交，
 * 版本推进后自动迁移因缺少来源 schema 无法生成。表结构与
 * [me.kafuuneko.rpclient.libs.room.entity.LlmCacheEntry] 完全一致。
 */
object LlmCacheSchemaMigration : Migration(6, 7) {
    /**
     * 创建缓存表与查询索引；旧库不存在该表，新装库由 Room 直接建表不会进入本迁移。
     * @param db 正在执行结构迁移的数据库。
     */
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `llm_cache_entries` (
                `cacheKey` TEXT NOT NULL,
                `kind` TEXT NOT NULL,
                `providerId` INTEGER,
                `providerName` TEXT NOT NULL,
                `model` TEXT NOT NULL,
                `prefixHash` TEXT NOT NULL,
                `responseText` TEXT,
                `reasoningText` TEXT,
                `finishReason` TEXT,
                `hitCount` INTEGER NOT NULL,
                `promptTokens` INTEGER NOT NULL,
                `completionTokens` INTEGER NOT NULL,
                `createdAt` INTEGER NOT NULL,
                `lastHitAt` INTEGER NOT NULL,
                `expiresAt` INTEGER NOT NULL,
                PRIMARY KEY(`cacheKey`)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_llm_cache_entries_kind` ON `llm_cache_entries` (`kind`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_llm_cache_entries_expiresAt` ON `llm_cache_entries` (`expiresAt`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_llm_cache_entries_lastHitAt` ON `llm_cache_entries` (`lastHitAt`)")
    }
}
