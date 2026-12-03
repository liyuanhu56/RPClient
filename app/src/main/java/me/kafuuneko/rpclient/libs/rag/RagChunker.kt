package me.kafuuneko.rpclient.libs.rag

/**
 * 纯文本分块工具，用于把世界书条目、聊天消息与摘要切成可索引片段。
 *
 * 设计：
 * - 按句末标点切句后贪心拼块，尽量让一个块包含完整语义。
 * - 单句超过块容量时按字符硬切，避免出现超长块。
 * - 相邻块保留尾部重叠，降低答案恰好落在块边界时的召回损失。
 */
object RagChunker {
    /**
     * 将纯文本切分为带重叠的块列表。
     *
     * 边界规则：
     * - 块顺序与原文一致，纯空白块会被丢弃。
     * - 每块长度不超过 [maxChars]；重叠从上一块尾部截取，不改变本块内容顺序。
     * - [overlapChars] 会被限制在 `0` 到 `maxChars - 1` 之间，防止块容量为零。
     *
     * @param text 原始文本
     * @param maxChars 单块最大字符数
     * @param overlapChars 相邻块之间的重叠字符数
     * @return 分块结果；输入为空或纯空白时返回空列表
     * @throws IllegalArgumentException 块长度非正数时抛出
     */
    fun chunkPlainText(text: String, maxChars: Int = 480, overlapChars: Int = 64): List<String> {
        require(maxChars > 0) { "maxChars must be positive: $maxChars" }
        val sentences = RagSentenceSplitter.split(text)
        if (sentences.isEmpty()) return emptyList()
        val overlap = overlapChars.coerceIn(0, maxChars - 1)
        // 除首块外的块要为重叠区预留空间，保证重叠拼接后仍不超过上限。
        val blockCapacity = maxChars - overlap

        val blocks = mutableListOf<String>()
        val current = StringBuilder()
        for (sentence in sentences) {
            for (piece in hardSplit(sentence, blockCapacity)) {
                if (current.isNotEmpty() && current.length + piece.length > blockCapacity) {
                    flushBlock(blocks, current)
                }
                current.append(piece)
            }
        }
        flushBlock(blocks, current)
        return attachOverlap(blocks, overlap)
    }

    /** 超长句按块容量硬切，保证每段不超过容量。 */
    private fun hardSplit(text: String, maxChars: Int): List<String> {
        if (text.length <= maxChars) return listOf(text)
        val pieces = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            val end = minOf(start + maxChars, text.length)
            pieces.add(text.substring(start, end))
            start = end
        }
        return pieces
    }

    /** 把当前缓冲写入块列表，空白块直接丢弃。 */
    private fun flushBlock(blocks: MutableList<String>, current: StringBuilder) {
        val block = current.toString().trim()
        if (block.isNotEmpty()) blocks.add(block)
        current.setLength(0)
    }

    /** 为除首块外的块补上上一块尾部重叠，保持原文顺序。 */
    private fun attachOverlap(blocks: List<String>, overlap: Int): List<String> {
        if (blocks.size <= 1 || overlap <= 0) return blocks
        val result = ArrayList<String>(blocks.size)
        result.add(blocks[0])
        for (index in 1 until blocks.size) {
            val previous = result[index - 1]
            val tail = previous.takeLast(overlap.coerceAtMost(previous.length))
            result.add(tail + blocks[index])
        }
        return result
    }
}
