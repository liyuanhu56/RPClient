package me.kafuuneko.rpclient.libs.rag

import me.kafuuneko.rpclient.libs.room.dao.RagChunkDao
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.LorebookEntry
import me.kafuuneko.rpclient.libs.room.entity.RagChunkEntity
import me.kafuuneko.rpclient.libs.room.entity.RagChunkOwner
import me.kafuuneko.rpclient.libs.room.model.RagIndexStats

/**
 * 本地检索索引服务。
 *
 * - 把世界书条目与聊天消息切词、向量化后写入本地索引，不发起任何网络请求。
 * - 索引按来源版本增量维护：内容未变化的来源不会重复向量化。
 * - 检索时以查询向量做余弦排序，返回可注入提示词的片段与来源 ID。
 */
class RagIndexService(
    private val mRagChunkDao: RagChunkDao,
    private val mModelProvider: LocalEmbeddingModelProvider,
) {

    /** 已完成异模型清理的模型 ID；切换嵌入模型档位后首次使用时清理旧片段。 */
    @Volatile
    private var mPrunedModelId: String? = null

    /**
     * 清理当前模型之外的其他档位片段，避免维度不一致的旧向量混入检索。
     *
     * @param model 当前生效的嵌入模型
     */
    private suspend fun pruneForeignChunks(model: EmbeddingModel) {
        val pruned = mPrunedModelId
        if (pruned == model.id) return
        mRagChunkDao.deleteOtherModels(model.id)
        mPrunedModelId = model.id
    }

    /**
     * 增量索引世界书条目。
     *
     * @param entries 当前会话可用的世界书条目
     * @return 本次新写入的片段数量
     */
    suspend fun indexWorldBookEntries(entries: List<LorebookEntry>): Int {
        val model = mModelProvider.model()
        pruneForeignChunks(model)
        val pending = mutableListOf<PendingChunk>()
        // 先筛选需要重建的条目，避免对未变化内容重复推理。
        entries.forEach { entry ->
            if (entry.disabled) return@forEach
            val text = buildWorldBookText(entry)
            if (text.isBlank()) return@forEach
            val revision = revisionOf(text)
            val existing = mRagChunkDao.findByOwner(RagChunkOwner.WorldBookEntry, entry.id)
            val reusable = existing.isNotEmpty() &&
                existing.all { chunk -> chunk.sourceRevision == revision && chunk.modelId == model.id }
            if (reusable) return@forEach
            RagChunker.chunkPlainText(text).forEach { part ->
                pending += PendingChunk(
                    ownerType = RagChunkOwner.WorldBookEntry,
                    ownerId = entry.id,
                    scopeId = entry.lorebookId,
                    revision = revision,
                    text = part,
                )
            }
        }
        if (pending.isEmpty()) return 0
        // 批量向量化后再事务式替换来源片段。
        val vectors = model.embed(pending.map { chunk -> chunk.text })
        val written = mutableListOf<RagChunkEntity>()
        pending.forEachIndexed { index, chunk ->
            written += chunk.toEntity(
                chunkIndex = index,
                model = model,
                vector = vectors.getOrElse(index) { FloatArray(model.dimension) },
            )
        }
        val ownerKeys = written.map { entity -> entity.ownerType to entity.ownerId }.distinct()
        ownerKeys.forEach { (ownerType, ownerId) ->
            mRagChunkDao.deleteByOwner(ownerType, ownerId)
        }
        val now = System.currentTimeMillis()
        mRagChunkDao.insertAll(written.map { entity -> entity.copy(updatedAt = now) })
        return written.size
    }

    /**
     * 增量索引会话消息与会话摘要。
     *
     * @param sessionId 会话 ID
     * @param messages 当前会话消息快照，按消息 ID 递增排列
     * @param summaryText 当前生效的会话摘要；为空时跳过摘要索引
     * @return 本次新写入的片段数量
     */
    suspend fun indexConversation(
        sessionId: Long,
        messages: List<RagConversationMessage>,
        summaryText: String?,
    ): Int {
        val model = mModelProvider.model()
        pruneForeignChunks(model)
        val maxIndexedId = mRagChunkDao.maxIndexedMessageId(sessionId)
        val pending = mutableListOf<PendingChunk>()
        // 只处理尚未进入索引的新消息，保持每轮索引开销接近常数。
        messages.forEach { message ->
            if (message.id <= maxIndexedId) return@forEach
            val text = message.text.trim()
            if (text.isEmpty()) return@forEach
            RagChunker.chunkPlainText(text).forEach { part ->
                pending += PendingChunk(
                    ownerType = RagChunkOwner.ChatMessage,
                    ownerId = message.id,
                    scopeId = sessionId,
                    revision = revisionOf(text),
                    text = part,
                )
            }
        }
        // 摘要正文随摘要更新而变化，因此摘要片段按版本重建。
        val summaryRevision = summaryText?.trim()?.takeIf { text -> text.isNotEmpty() }?.let(::revisionOf)
        if (summaryText != null && summaryRevision != null) {
            val existing = mRagChunkDao.findByOwner(RagChunkOwner.ChatSummary, SUMMARY_OWNER_ID)
            if (existing.firstOrNull()?.sourceRevision != summaryRevision) {
                RagChunker.chunkPlainText(summaryText).forEach { part ->
                    pending += PendingChunk(
                        ownerType = RagChunkOwner.ChatSummary,
                        ownerId = SUMMARY_OWNER_ID,
                        scopeId = sessionId,
                        revision = summaryRevision,
                        text = part,
                    )
                }
                mRagChunkDao.deleteByOwner(RagChunkOwner.ChatSummary, SUMMARY_OWNER_ID)
            }
        }
        if (pending.isEmpty()) return 0
        val vectors = model.embed(pending.map { chunk -> chunk.text })
        val now = System.currentTimeMillis()
        val entities = pending.mapIndexed { index, chunk ->
            chunk.toEntity(
                chunkIndex = index,
                model = model,
                vector = vectors.getOrElse(index) { FloatArray(model.dimension) },
            ).copy(updatedAt = now)
        }
        mRagChunkDao.insertAll(entities)
        return entities.size
    }

    /**
     * 把记忆文件的历史摘要分节写入检索索引。
     *
     * 用于数据库清空后从持久化记忆文件恢复可检索记忆：每个分节作为独立来源写入，
     * 重复恢复时按分节内容重建，不产生重复片段。
     *
     * @param sessionId 会话 ID
     * @param sections 记忆文件分节正文列表
     * @return 本次写入的片段数量
     */
    suspend fun indexMemoryFileSections(sessionId: Long, sections: List<String>): Int {
        val model = mModelProvider.model()
        val pending = mutableListOf<PendingChunk>()
        sections.forEachIndexed { sectionIndex, body ->
            val text = body.trim()
            if (text.isEmpty()) return@forEachIndexed
            RagChunker.chunkPlainText(text).forEach { part ->
                pending += PendingChunk(
                    ownerType = RagChunkOwner.MemoryFile,
                    ownerId = sectionIndex.toLong(),
                    scopeId = sessionId,
                    revision = revisionOf(text),
                    text = part,
                )
            }
        }
        if (pending.isEmpty()) return 0
        // 记忆分节按整组重建：先清空该会话的历史恢复片段，再统一向量化写入。
        val scopeChunks = mRagChunkDao.findChunksByScope(sessionId)
            .filter { chunk -> chunk.ownerType == RagChunkOwner.MemoryFile }
        scopeChunks.forEach { chunk ->
            mRagChunkDao.deleteByOwner(chunk.ownerType, chunk.ownerId)
        }
        val vectors = model.embed(pending.map { chunk -> chunk.text })
        val now = System.currentTimeMillis()
        val entities = pending.mapIndexed { index, chunk ->
            chunk.toEntity(
                chunkIndex = index,
                model = model,
                vector = vectors.getOrElse(index) { FloatArray(model.dimension) },
            ).copy(updatedAt = now)
        }
        mRagChunkDao.insertAll(entities)
        return entities.size
    }

    /**
     * 清除一个范围内的全部索引片段。
     *
     * @param scopeId 会话或世界书范围 ID
     * @return 删除的片段数量
     */
    suspend fun clearScope(scopeId: Long): Int = mRagChunkDao.deleteByScope(scopeId)

    /**
     * 在世界书范围内检索相关条目。
     *
     * @param lorebookIds 当前会话启用的世界书 ID 集合
     * @param query 检索请求
     * @return 按相似度降序排列的命中片段
     */
    suspend fun retrieveWorldBook(
        lorebookIds: Set<Long>,
        query: RagQuery,
    ): List<RagMatch> {
        if (lorebookIds.isEmpty() || query.text.isBlank()) return emptyList()
        pruneForeignChunks(mModelProvider.model())
        val candidates = lorebookIds.flatMap { lorebookId ->
            mRagChunkDao.findWorldBookChunks(lorebookId)
        }
        return rank(candidates, query)
    }

    /**
     * 在会话历史范围内检索相关记忆片段。
     *
     * @param sessionId 会话 ID
     * @param query 检索请求
     * @return 按相似度降序排列的命中片段
     */
    suspend fun retrieveConversation(
        sessionId: Long,
        query: RagQuery,
    ): List<RagMatch> {
        if (query.text.isBlank()) return emptyList()
        pruneForeignChunks(mModelProvider.model())
        val candidates = mRagChunkDao.findConversationChunks(sessionId)
        return rank(candidates, query)
    }

    /** 读取索引统计。 */
    suspend fun stats(): RagIndexStats = mRagChunkDao.readStats()

    /** 清空全部索引。 */
    suspend fun clear(): Int = mRagChunkDao.deleteAll()

    /** 删除其他模型生成的片段，用于切换嵌入模型后重建。 */
    suspend fun dropOtherModels(modelId: String): Int = mRagChunkDao.deleteOtherModels(modelId)

    /** 对候选片段做向量排序并转换回业务匹配结果。 */
    private suspend fun rank(
        candidates: List<RagChunkEntity>,
        query: RagQuery,
    ): List<RagMatch> {
        if (candidates.isEmpty()) return emptyList()
        val model = mModelProvider.model()
        val usable = candidates.filter { chunk -> chunk.modelId == model.id && chunk.dimension == model.dimension }
        if (usable.isEmpty()) return emptyList()
        val queryVector = model.embedOne(query.text)
        val byId = usable.associateBy { chunk -> chunk.id }
        val sourceChunks = usable.map { chunk ->
            RagSourceChunk(
                id = chunk.id,
                ownerType = chunk.ownerType.toRagOwnerType(),
                ownerId = chunk.ownerId,
                text = chunk.text,
                revision = chunk.sourceRevision,
            )
        }
        val ranked = RagRanker.rank(
            query = queryVector,
            candidates = sourceChunks.map { chunk ->
                chunk to VectorMath.fromBytes(byId.getValue(chunk.id).vector)
            },
            topK = query.topK,
            minScore = query.minScore,
        )
        return ranked.mapNotNull { scored ->
            val chunk = byId[scored.id] ?: return@mapNotNull null
            RagMatch(
                ownerType = chunk.ownerType.toRagOwnerType(),
                ownerId = chunk.ownerId,
                text = chunk.text,
                score = scored.score,
            )
        }
    }

    /** 世界书条目参与向量化的正文包含名称，提升人名与地名召回。 */
    private fun buildWorldBookText(entry: LorebookEntry): String {
        val name = entry.name.trim()
        val content = entry.content.trim()
        return when {
            name.isEmpty() -> content
            content.isEmpty() -> name
            else -> "$name\n$content"
        }
    }

    /** 计算内容版本指纹，内容相同即视为同一版本。 */
    private fun revisionOf(text: String): Long {
        var hash = FNV_OFFSET_BASIS
        text.forEach { character ->
            hash = hash xor character.code.toLong()
            hash *= FNV_PRIME
        }
        return hash and Long.MAX_VALUE
    }

    /** 待写入片段在向量化前的中间结构。 */
    private data class PendingChunk(
        val ownerType: RagChunkOwner,
        val ownerId: Long,
        val scopeId: Long,
        val revision: Long,
        val text: String,
    ) {
        /** 转换为可写入数据库的片段实体。 */
        fun toEntity(chunkIndex: Int, model: EmbeddingModel, vector: FloatArray): RagChunkEntity {
            return RagChunkEntity(
                ownerType = ownerType,
                ownerId = ownerId,
                scopeId = scopeId,
                chunkIndex = chunkIndex,
                text = text,
                sourceRevision = revision,
                modelId = model.id,
                dimension = model.dimension,
                vector = VectorMath.toBytes(VectorMath.normalize(vector)),
                updatedAt = System.currentTimeMillis(),
            )
        }
    }

    companion object {
        /** 会话摘要使用固定来源 ID，保证同一会话只有一份摘要索引。 */
        const val SUMMARY_OWNER_ID = -1L

        /** FNV-1a 64 位初始值。 */
        private const val FNV_OFFSET_BASIS = -3750763034362895579L

        /** FNV-1a 64 位质数。 */
        private const val FNV_PRIME = 1099511628211L
    }
}

/** 待索引的会话消息投影，避免索引服务依赖聊天实体。 */
data class RagConversationMessage(
    /** 消息主键，用于增量判断与去重。 */
    val id: Long,
    /** 参与向量化的正文。 */
    val text: String,
)

/** 一次检索命中的片段。 */
data class RagMatch(
    /** 片段来源类型。 */
    val ownerType: RagOwnerType,
    /** 片段来源实体 ID。 */
    val ownerId: Long,
    /** 命中片段正文。 */
    val text: String,
    /** 与查询的余弦相似度。 */
    val score: Float,
)

/** 把索引来源类型转换为 RAG 领域类型。 */
private fun RagChunkOwner.toRagOwnerType(): RagOwnerType = when (this) {
    RagChunkOwner.WorldBookEntry -> RagOwnerType.WorldBookEntry
    RagChunkOwner.ChatMessage -> RagOwnerType.ChatMessage
    RagChunkOwner.ChatSummary -> RagOwnerType.ChatSummary
    RagChunkOwner.MemoryFile -> RagOwnerType.MemoryFile
}
