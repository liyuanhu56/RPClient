package me.kafuuneko.rpclient.libs.room.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v7 → v8：世界书表新增 RAG 语义过滤开关列。
 *
 * 手写迁移替代 AutoMigration：与 v6 → v7 相同，中间版本的导出 schema 未随仓库提交，
 * 版本推进后自动迁移因缺少来源 schema 无法生成。
 */
object LorebookRagFilterMigration : Migration(7, 8) {
    /**
     * 为世界书表补充 ragFilter 列；旧库补列默认关闭，新装库由 Room 直接建表不会进入本迁移。
     * @param db 正在执行结构迁移的数据库。
     */
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `lorebooks` ADD COLUMN `ragFilter` INTEGER NOT NULL DEFAULT 0")
    }
}
