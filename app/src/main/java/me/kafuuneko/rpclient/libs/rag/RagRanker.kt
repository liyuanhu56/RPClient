package me.kafuuneko.rpclient.libs.rag

/**
 * 检索结果排序器。
 *
 * 职责：
 * - 用余弦相似度对候选片段打分，并按阈值过滤低相关片段。
 * - 同一片段 ID 出现多次时只保留最高分，避免重复注入提示词。
 * - 使用稳定排序（分数降序、ID 升序），保证相同输入得到相同注入顺序。
 */
object RagRanker {
    /**
     * 对候选片段排序并截取前 [topK] 条。
     *
     * @param query 查询向量
     * @param candidates 候选片段的正文向量对
     * @param topK 最多返回条数，非正数时返回空列表
     * @param minScore 余弦相似度下限，严格小于该值的候选被过滤
     * @return 按分数降序排列的命中列表
     */
    fun rank(
        query: FloatArray,
        candidates: List<Pair<RagSourceChunk, FloatArray>>,
        topK: Int,
        minScore: Float,
    ): List<RagScoredChunk> {
        if (topK <= 0) return emptyList()
        // 同一 ID 可能对应多个 revision 的向量，只保留得分最高的一条。
        val bestScores = LinkedHashMap<Long, Float>()
        for ((chunk, vector) in candidates) {
            val score = VectorMath.cosine(query, vector)
            if (!score.isFinite() || score < minScore) continue
            val previous = bestScores[chunk.id]
            if (previous == null || score > previous) bestScores[chunk.id] = score
        }
        // 同分时按 ID 升序，避免 HashMap 迭代顺序导致结果抖动。
        return bestScores.entries
            .sortedWith(
                compareByDescending<Map.Entry<Long, Float>> { it.value }
                    .thenBy { it.key },
            )
            .take(topK)
            .map { RagScoredChunk(id = it.key, score = it.value) }
    }
}
