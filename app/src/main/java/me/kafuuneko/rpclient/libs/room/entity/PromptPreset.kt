package me.kafuuneko.rpclient.libs.room.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** 自定义提示词预设的元数据；系统默认预设使用 -1，不存入数据库。 */
@Entity(tableName = "prompt_presets")
data class PromptPreset(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(defaultValue = "''") val description: String = "",
    @ColumnInfo(defaultValue = "1") val revision: Long = 1,
    /** 导入预设的条目快照 JSON；空串表示没有条目列表，编辑页按字段目录展示。 */
    @ColumnInfo(defaultValue = "''") val stEntries: String = "",
    val createdAt: Long,
    val updatedAt: Long,
)
