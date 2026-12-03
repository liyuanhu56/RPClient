package me.kafuuneko.rpclient.libs.rag

import kotlin.math.ln
import kotlin.math.sqrt

/**
 * 纯抽取式摘要器（TextRank 简化版），用于把每轮对话或长消息压缩成记忆摘要。
 *
 * 设计：
 * - 句子级相似度图做 TextRank 迭代，让与上下文关联紧密的句子获得更高权重。
 * - 关键词逆文档频率与开头位置加成共同修正句子得分。
 * - MMR 选择兼顾得分与去冗余，最终按原文顺序拼接并严格限制字符预算。
 */
object ExtractiveSummarizer {
    /**
     * 生成抽取式摘要。
     *
     * @param text 原始文本
     * @param targetChars 摘要最大字符数，非正数时返回空串
     * @return 按原文顺序拼接的摘要；输入为空时返回空串
     */
    fun summarize(text: String, targetChars: Int): String {
        if (targetChars <= 0) return ""
        val sentences = RagSentenceSplitter.split(text)
        if (sentences.isEmpty()) return ""
        val tokenSets = sentences.map { tokenize(it) }
        val ranks = textRank(tokenSets)
        val selected = selectSentences(sentences, tokenSets, ranks, targetChars)
        return joinSentences(selected)
    }

    /**
     * 用 MMR 挑选句子并控制字符预算。
     *
     * 预算按「非首句额外一个换行符」预留，实际拼接时若末字符是句末标点则不加分隔符，
     * 因此输出长度只会小于或等于 [targetChars]。
     */
    private fun selectSentences(
        sentences: List<String>,
        tokenSets: List<Set<String>>,
        ranks: FloatArray,
        targetChars: Int,
    ): List<IndexedValue<String>> {
        val chosen = LinkedHashMap<Int, String>()
        val chosenSets = mutableListOf<Set<String>>()
        var used = 0
        // 每轮选取得分减去与已选句子最大相似度后的最优句，兼顾覆盖与去冗余。
        while (chosen.size < sentences.size) {
            var bestIndex = -1
            var bestScore = Float.NEGATIVE_INFINITY
            for (index in sentences.indices) {
                if (chosen.containsKey(index)) continue
                val redundancy = chosenSets.maxOfOrNull {
                    sentenceSimilarity(tokenSets[index], it)
                } ?: 0f
                val mmr = ranks[index] - MMR_LAMBDA * redundancy
                if (mmr > bestScore) {
                    bestScore = mmr
                    bestIndex = index
                }
            }
            if (bestIndex < 0) break
            val separator = if (used == 0) 0 else 1
            val remaining = targetChars - used - separator
            if (remaining <= 0) break
            // 单句超出剩余预算时截断，仍保证至少保留一个字符。
            val sentence = sentences[bestIndex]
            val piece = if (sentence.length <= remaining) sentence else sentence.take(remaining)
            chosen[bestIndex] = piece
            chosenSets.add(tokenSets[bestIndex])
            used += separator + piece.length
        }
        return chosen.entries.sortedBy { it.key }.map { IndexedValue(it.key, it.value) }
    }

    /** 按原文顺序拼接已选句子；非句末标点结尾的句子之间补换行，避免黏连。 */
    private fun joinSentences(selected: List<IndexedValue<String>>): String {
        val builder = StringBuilder()
        for ((_, sentence) in selected) {
            if (builder.isNotEmpty() && !isSentenceEndChar(builder.last())) builder.append('\n')
            builder.append(sentence)
        }
        return builder.toString()
    }

    /**
     * TextRank 主循环：先构建句子相似度图，再做阻尼迭代并叠加位置与关键词权重。
     */
    private fun textRank(tokenSets: List<Set<String>>): FloatArray {
        val size = tokenSets.size
        if (size == 1) return floatArrayOf(1f)
        val weights = Array(size) { FloatArray(size) }
        for (left in 0 until size) {
            for (right in left + 1 until size) {
                val value = sentenceSimilarity(tokenSets[left], tokenSets[right])
                weights[left][right] = value
                weights[right][left] = value
            }
        }
        // 每行的出边权重和作为投票分摊分母，孤立句至少保留一个极小值避免除零。
        val outgoing = FloatArray(size) { weights[it].sum().coerceAtLeast(MIN_WEIGHT) }
        var ranks = FloatArray(size) { 1f / size }
        repeat(ITERATIONS) {
            val next = FloatArray(size) { 1f - DAMPING }
            for (target in 0 until size) {
                var incoming = 0f
                for (source in 0 until size) {
                    if (source == target) continue
                    incoming += weights[source][target] / outgoing[source] * ranks[source]
                }
                next[target] += DAMPING * incoming
            }
            // 每轮归一化，防止浮点累积漂移影响后续 MMR 选择。
            val total = next.sum().coerceAtLeast(MIN_WEIGHT)
            ranks = FloatArray(size) { next[it] / total }
        }
        val lexical = lexicalScores(tokenSets)
        // 位置加成偏向开头句，关键词得分补足 TextRank 对独立短句的忽略。
        return FloatArray(size) {
            ranks[it] * positionWeight(it, size) + KEYWORD_WEIGHT * lexical[it]
        }
    }

    /** 用关键词逆文档频率给句子打分，并按词数开方归一。 */
    private fun lexicalScores(tokenSets: List<Set<String>>): FloatArray {
        val documentFrequency = HashMap<String, Int>()
        for (tokens in tokenSets) {
            for (token in tokens) {
                documentFrequency[token] = (documentFrequency[token] ?: 0) + 1
            }
        }
        val sentenceCount = tokenSets.size
        return FloatArray(sentenceCount) { index ->
            val tokens = tokenSets[index]
            if (tokens.isEmpty()) {
                0f
            } else {
                var score = 0.0
                for (token in tokens) {
                    val frequency = documentFrequency[token] ?: 1
                    score += ln((sentenceCount + 1.0) / (frequency + 0.5))
                }
                (score / sqrt(tokens.size.toDouble())).toFloat()
            }
        }
    }

    /** 两个词集合的余弦相似度，用交集大小近似句子语义重合。 */
    private fun sentenceSimilarity(left: Set<String>, right: Set<String>): Float {
        if (left.isEmpty() || right.isEmpty()) return 0f
        val smaller = if (left.size <= right.size) left else right
        val larger = if (left.size <= right.size) right else left
        var intersection = 0
        for (token in smaller) {
            if (token in larger) intersection++
        }
        return (intersection / sqrt(smaller.size.toDouble() * larger.size)).toFloat()
    }

    /** 越靠前的句子权重越高，用于保留开场设定与话题句。 */
    private fun positionWeight(index: Int, size: Int): Float {
        if (size <= 1) return 1f
        return 1f + POSITION_BONUS * (1f - index.toFloat() / (size - 1))
    }

    /**
     * 句子分词：拉丁字母与数字聚成词，CJK 取单字与相邻双字，过滤常见虚词。
     */
    private fun tokenize(sentence: String): Set<String> {
        val tokens = LinkedHashSet<String>()
        val normalized = RagText.normalize(sentence)
        val latin = StringBuilder()
        var previousCjk: Char? = null

        fun flushLatin() {
            if (latin.isEmpty()) return
            val word = latin.toString()
            if (word.length > 1 && word !in STOP_WORDS) tokens.add(word)
            latin.setLength(0)
        }

        for (char in normalized) {
            when {
                isCjkChar(char) -> {
                    flushLatin()
                    if (char.toString() !in STOP_WORDS) tokens.add(char.toString())
                    // 双字组合补足中文无分词器时的短语信息。
                    val previous = previousCjk
                    if (previous != null) tokens.add("$previous$char")
                    previousCjk = char
                }
                char.isLetterOrDigit() -> {
                    latin.append(char)
                    previousCjk = null
                }
                else -> {
                    flushLatin()
                    previousCjk = null
                }
            }
        }
        flushLatin()
        return tokens
    }

    /** 判断字符是否为句末标点，用于决定拼接分隔符。 */
    private fun isSentenceEndChar(char: Char): Boolean {
        return char in "。！？.!?；;…"
    }

    private const val DAMPING = 0.85f
    private const val ITERATIONS = 20
    private const val MIN_WEIGHT = 1e-6f
    private const val MMR_LAMBDA = 0.7f
    private const val KEYWORD_WEIGHT = 0.2f
    private const val POSITION_BONUS = 0.3f
}

/** 中英文常见虚词，避免高频功能词主导句子打分。 */
private val STOP_WORDS = setOf(
    "的", "了", "是", "在", "和", "也", "就", "都", "而", "及", "与", "着", "或",
    "我", "你", "他", "她", "它", "我们", "你们", "他们", "这", "那", "一个",
    "the", "a", "an", "is", "are", "was", "were", "be", "to", "of", "and", "or",
    "in", "on", "at", "for", "it", "this", "that", "with", "as", "by",
)
