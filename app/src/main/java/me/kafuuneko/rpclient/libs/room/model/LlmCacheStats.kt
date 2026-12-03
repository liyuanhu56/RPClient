package me.kafuuneko.rpclient.libs.room.model

/**
 * LLM 缓存表汇总。
 *
 * - 数值均为本地统计，不代表服务商账单；命中节省量按缓存条目的 Token 快照估算。
 */
data class LlmCacheStats(
    /** 缓存条目总数。 */
    val entryCount: Long = 0,
    /** 可复用的完整响应条目数。 */
    val responseCount: Long = 0,
    /** 稳定提示词前缀条目数。 */
    val prefixCount: Long = 0,
    /** 全部条目的命中次数合计。 */
    val hitCount: Long = 0,
    /** 响应缓存估算节省的输入与输出 Token 合计。 */
    val responseSavedTokens: Long = 0,
    /** 前缀缓存估算节省的输入 Token 合计。 */
    val prefixSavedTokens: Long = 0,
    /** 已占用的正文存储字节数。 */
    val storedBytes: Long = 0,
)
