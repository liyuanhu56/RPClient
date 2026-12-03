package me.kafuuneko.rpclient.libs.rag

/**
 * RAG 片段来源类型，用于索引与检索结果回溯到原始业务实体。
 *
 * 取值与持久化索引中的归属字段一一对应，新增类型时需要同步升级索引版本。
 */
enum class RagOwnerType {
    WorldBookEntry,

    ChatMessage,

    ChatSummary,

    /** 从记忆文件恢复的历史摘要分节。 */
    MemoryFile
}

/**
 * 待索引的原始文本片段。
 *
 * @param id 片段唯一 ID，由上层生成并保证稳定
 * @param ownerType 片段归属的业务类型
 * @param ownerId 片段归属的业务实体 ID
 * @param text 参与向量化的正文，不含展示装饰
 * @param revision 内容版本号，用于判断是否需要重建向量
 */
data class RagSourceChunk(
    val id: Long,
    val ownerType: RagOwnerType,
    val ownerId: Long,
    val text: String,
    val revision: Long = 0,
)

/**
 * 检索命中的片段及其相似度。
 *
 * @param id 命中片段 ID
 * @param score 与查询向量的余弦相似度
 */
data class RagScoredChunk(
    val id: Long,
    val score: Float,
)

/**
 * 一次检索请求。
 *
 * @param text 用于向量化的查询文本
 * @param topK 最多返回的片段数量
 * @param minScore 余弦相似度下限，低于该值的片段会被过滤
 */
data class RagQuery(
    val text: String,
    val topK: Int = 8,
    val minScore: Float = 0.35f,
)
