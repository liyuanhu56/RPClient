package me.kafuuneko.rpclient.libs.room.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v7 → v8：提示词预设表增加条目快照列。
 *
 * 手写迁移替代 AutoMigration：v7 的导出 schema 未随仓库提交，自动迁移无法生成。
 * 列定义与 [me.kafuuneko.rpclient.libs.room.entity.PromptPreset.stEntries] 保持一致，
 * 迁移后 Room 的运行时结构校验可通过。
 */
object PromptPresetSnapshotMigration : Migration(7, 8) {
    /**
     * 为 prompt_presets 追加条目快照 JSON 列，旧数据按无快照处理。
     * @param db 正在执行结构迁移的数据库。
     */
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `prompt_presets` ADD COLUMN `stEntries` TEXT NOT NULL DEFAULT ''")
    }
}
