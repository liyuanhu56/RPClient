package me.kafuuneko.rpclient.libs.room.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import me.kafuuneko.rpclient.libs.room.entity.ChatVariableState

/** MVU 会话变量表的数据库访问接口。 */
@Dao
interface ChatVariableDao {
    /** 读取会话变量快照；不存在时返回空。 */
    @Query("SELECT * FROM chat_variable_states WHERE sessionId = :sessionId LIMIT 1")
    suspend fun find(sessionId: Long): ChatVariableState?

    /** 覆盖写入会话变量快照。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: ChatVariableState)

    /** 删除会话变量快照。 */
    @Query("DELETE FROM chat_variable_states WHERE sessionId = :sessionId")
    suspend fun delete(sessionId: Long)

    /** 统计已初始化变量的会话数量。 */
    @Query("SELECT COUNT(*) FROM chat_variable_states")
    suspend fun count(): Int
}
