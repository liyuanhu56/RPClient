package me.kafuuneko.rpclient.libs.room.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * MVU 变量框架的会话级变量快照。
 *
 * - 变量以 JSON 对象文本保存，键路径与 MVU 的 stat_data 约定一致。
 * - 每个会话只保留一份最新快照，删除会话时级联删除。
 * - 变量完全保存在本地，不随聊天内容发送给主模型之外的服务。
 */
@Entity(
    tableName = "chat_variable_states",
    foreignKeys = [
        ForeignKey(
            entity = ChatSession::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("sessionId")]
)
data class ChatVariableState(
    /** 会话 ID，与聊天会话一一对应。 */
    @PrimaryKey
    val sessionId: Long,

    /** 变量快照 JSON 文本；空对象表示尚未初始化。 */
    val variablesJson: String = "{}",

    /** 最近一次更新时间，单位为毫秒。 */
    val updatedAt: Long = 0,
)
