package me.kafuuneko.rpclient.libs.room.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** 缓存条目的用途分类：完整响应复用或稳定提示词前缀记录。 */
enum class LlmCacheKind {
    /** 与历史请求完全一致的完整模型响应。 */
    Response,

    /** 多轮对话里保持字节一致的提示词前缀，用于统计服务端缓存复用情况。 */
    PromptPrefix
}

/**
 * LLM 请求缓存表。
 *
 * - Response 条目保存可直接复用的模型正文，命中时无需再次请求服务端。
 * - PromptPrefix 条目只保存前缀指纹与命中次数，用于展示「高缓存」覆盖面，不保存任何正文。
 * - 正文只保存在本地数据库，过期后由仓库按需清理；cacheKey 是内容指纹，不包含 API Key。
 */
@Entity(
    tableName = "llm_cache_entries",
    indices = [
        Index(value = ["kind"]),
        Index(value = ["expiresAt"]),
        Index(value = ["lastHitAt"]),
    ]
)
data class LlmCacheEntry(
    /** 内容指纹，作为主键保证同一请求只保存一份。 */
    @PrimaryKey
    val cacheKey: String,

    /** 本条记录的缓存用途。 */
    val kind: LlmCacheKind,

    /** 产生该缓存的模型配置 ID；未保存的临时配置为空。 */
    val providerId: Long? = null,

    /** 请求发生时模型配置的显示名称快照。 */
    val providerName: String,

    /** 请求使用的模型名称快照。 */
    val model: String,

    /** 稳定提示词前缀的指纹；Response 条目同样记录请求时的前缀。 */
    val prefixHash: String,

    /** 可复用的模型正文；PromptPrefix 条目固定为空。 */
    val responseText: String? = null,

    /** 未并入正文的推理文本，用于原样恢复响应。 */
    val reasoningText: String? = null,

    /** 服务端返回的停止原因，用于恢复输出上限判断。 */
    val finishReason: String? = null,

    /** 该条目被复用的次数。 */
    val hitCount: Int = 0,

    /** 首次请求的输入 Token 数。 */
    val promptTokens: Int = 0,

    /** 首次请求的输出 Token 数。 */
    val completionTokens: Int = 0,

    /** 条目创建时间，单位为毫秒。 */
    val createdAt: Long,

    /** 最近一次命中时间，单位为毫秒；0 表示尚未命中。 */
    val lastHitAt: Long = 0,

    /** 过期时间；0 表示长期有效。 */
    val expiresAt: Long = 0,
)
