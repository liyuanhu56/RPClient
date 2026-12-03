package me.kafuuneko.rpclient.libs.rag

/**
 * RAG 查询文本构建器，把当前输入与上下文压缩成一次 embedding 的输入。
 *
 * 优先级：
 * - 当前用户输入最重要，始终放在最前面，超长时截断但仍保留前缀。
 * - 最近若干条消息提供指代与话题上下文，只取最后几条。
 * - 摘要作为背景补充，空间不足时保留尾部（更接近当前时间）。
 */
object RagQueryBuilder {
    /**
     * 构建查询文本。
     *
     * @param userMessage 当前用户输入，可为空
     * @param recentMessages 按时间正序排列的最近消息
     * @param summary 对话摘要，可为空
     * @param maxChars 查询文本最大字符数
     * @return 以换行分隔的查询文本；全部输入为空时返回空串
     * @throws IllegalArgumentException 长度上限非正数时抛出
     */
    fun build(
        userMessage: String?,
        recentMessages: List<String>,
        summary: String?,
        maxChars: Int = 512,
    ): String {
        require(maxChars > 0) { "maxChars must be positive: $maxChars" }
        val builder = StringBuilder()

        // 用户输入优先占用预算，超长时先保住前缀语义。
        appendWithin(builder, userMessage?.trim().orEmpty(), maxChars, fromTail = false)
        if (builder.length >= maxChars) return builder.toString().trim()

        val recent = recentMessages
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .takeLast(RECENT_MESSAGE_LIMIT)
        for (message in recent) {
            appendWithin(builder, message, maxChars, fromTail = false)
            if (builder.length >= maxChars) return builder.toString().trim()
        }

        // 摘要只在还有剩余预算时补充，且保留结尾部分以贴近当前剧情。
        appendWithin(builder, summary?.trim().orEmpty(), maxChars, fromTail = true)
        return builder.toString().trim()
    }

    /** 按剩余预算追加一段文本，必要时按方向截断。 */
    private fun appendWithin(
        builder: StringBuilder,
        text: String,
        maxChars: Int,
        fromTail: Boolean,
    ) {
        if (text.isEmpty()) return
        val separator = if (builder.isEmpty()) 0 else 1
        val remaining = maxChars - builder.length - separator
        if (remaining <= 0) return
        val piece = when {
            text.length <= remaining -> text
            fromTail -> text.takeLast(remaining)
            else -> text.take(remaining)
        }
        if (builder.isNotEmpty() && builder.last() != '\n') builder.append('\n')
        builder.append(piece)
    }

    private const val RECENT_MESSAGE_LIMIT = 3
}
