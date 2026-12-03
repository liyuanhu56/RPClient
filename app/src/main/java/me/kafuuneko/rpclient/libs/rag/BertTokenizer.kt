package me.kafuuneko.rpclient.libs.rag

import java.text.Normalizer

/**
 * BERT BasicTokenizer 与 WordPiece 的纯 JVM 实现，兼顾中文角色扮演文本。
 *
 * 处理流程：
 * - 清洗控制字符并统一空白，再按标点与空白切词。
 * - CJK 字符逐字成词，拉丁词按空白与标点成词。
 * - 每个词做小写化与去重音，再执行带 `##` 前缀的最长匹配 WordPiece。
 * - 无法匹配的词整体退化为 `[UNK]`，超长词同样整体退化为 `[UNK]`。
 *
 * 词表缺失 `[UNK]`、`[CLS]`、`[SEP]`、`[PAD]` 时构造即失败，避免运行时静默产出错误向量。
 */
class BertWordPieceTokenizer(
    private val vocab: Map<String, Int>,
    val maxInputCharsPerWord: Int = 100,
) {
    private val unknownTokenId: Int = requireToken(BERT_UNKNOWN_TOKEN)
    private val classTokenId: Int = requireToken(BERT_CLASS_TOKEN)
    private val separatorTokenId: Int = requireToken(BERT_SEPARATOR_TOKEN)
    private val padTokenId: Int = requireToken(BERT_PAD_TOKEN)

    init {
        require(maxInputCharsPerWord > 0) {
            "maxInputCharsPerWord must be positive: $maxInputCharsPerWord"
        }
    }

    /**
     * 将文本编码为 token ID 序列。
     *
     * 截断规则：
     * - 携带特殊符号时，序列首尾固定为 `[CLS]` 与 `[SEP]`，中间内容按 [maxLength] 截断。
     * - 不携带特殊符号时，只输出内容 token，并按 [maxLength] 截断。
     *
     * @param text 待编码文本
     * @param maxLength 序列最大长度
     * @param addSpecialTokens 是否追加 `[CLS]` 与 `[SEP]`
     * @return token ID 序列
     * @throws IllegalArgumentException 长度参数不合法时抛出
     */
    fun encode(text: String, maxLength: Int = 512, addSpecialTokens: Boolean = true): IntArray {
        require(maxLength > 0) { "maxLength must be positive: $maxLength" }
        val content = mutableListOf<Int>()
        for (token in basicTokenize(text)) {
            content.addAll(wordPieceTokenize(token))
        }
        if (!addSpecialTokens) {
            return content.take(maxLength).toIntArray()
        }
        require(maxLength >= 2) {
            "maxLength must be at least 2 when special tokens are enabled: $maxLength"
        }
        // 首尾各占一位，中间内容按剩余预算截断，不足时不补齐。
        val limited = content.take(maxLength - 2)
        val result = IntArray(limited.size + 2)
        result[0] = classTokenId
        for (index in limited.indices) {
            result[index + 1] = limited[index]
        }
        result[limited.size + 1] = separatorTokenId
        return result
    }

    /** 查词表获取必需的 token ID，缺失时给出明确错误。 */
    private fun requireToken(token: String): Int {
        return vocab[token] ?: error("bert vocab is missing required token: $token")
    }

    /**
     * BasicTokenizer：清洗、标点与空白切分、CJK 逐字切分、小写化与去重音。
     *
     * @param text 原始文本
     * @return 归一化后的词列表
     */
    private fun basicTokenize(text: String): List<String> {
        val cleaned = StringBuilder(text.length)
        for (char in text) {
            when {
                char == '\u0000' || char == '\uFFFD' -> Unit
                char.isWhitespace() || Character.isSpaceChar(char) -> cleaned.append(' ')
                isControlChar(char) -> Unit
                else -> cleaned.append(char)
            }
        }
        // CJK 字符两侧补空格，使其成为独立词。
        val spaced = StringBuilder(cleaned.length)
        for (char in cleaned) {
            if (isCjkChar(char)) {
                spaced.append(' ').append(char).append(' ')
            } else {
                spaced.append(char)
            }
        }
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        for (char in spaced) {
            when {
                char == ' ' -> flushCurrent(tokens, current)
                isPunctuationChar(char) -> {
                    flushCurrent(tokens, current)
                    tokens.add(char.toString())
                }
                else -> current.append(char)
            }
        }
        flushCurrent(tokens, current)
        return tokens.map { stripAccents(it.lowercase()) }.filter { it.isNotEmpty() }
    }

    /** 把当前累积的词写入结果列表。 */
    private fun flushCurrent(tokens: MutableList<String>, current: StringBuilder) {
        if (current.isEmpty()) return
        tokens.add(current.toString())
        current.setLength(0)
    }

    /**
     * WordPiece：带 `##` 前缀的最长匹配。
     *
     * @param token 单个词
     * @return token ID 列表；无法完整匹配时只返回 `[UNK]`
     */
    private fun wordPieceTokenize(token: String): List<Int> {
        // 超长词整体退化为 [UNK]，与 BERT 官方实现保持一致。
        if (token.length > maxInputCharsPerWord) return listOf(unknownTokenId)
        val ids = mutableListOf<Int>()
        var start = 0
        while (start < token.length) {
            var end = token.length
            var matched: String? = null
            while (start < end) {
                val piece = token.substring(start, end)
                val candidate = if (start == 0) piece else "##$piece"
                if (vocab.containsKey(candidate)) {
                    matched = candidate
                    break
                }
                end--
            }
            // 任一片段无法匹配时整个词退化为 [UNK]，避免拼出无效子词。
            if (matched == null) return listOf(unknownTokenId)
            ids.add(vocab.getValue(matched))
            start = end
        }
        return ids
    }
}

/**
 * 词表文本解析器，兼容常见的 `token<空格>id` 每行格式。
 */
object BertTokenizerLoader {
    /**
     * 解析词表文本。
     *
     * 规则：
     * - 每行格式为 `token<空格>id`，按第一个空格分隔，token 本身不允许包含空格。
     * - 空行直接跳过，重复 token 以最后一次出现为准。
     *
     * @param vocabText 词表全文
     * @return token 到 ID 的映射，保持文件顺序
     * @throws IllegalStateException 行格式非法或 ID 不是整数时抛出
     */
    fun parseVocab(vocabText: String): Map<String, Int> {
        val vocab = LinkedHashMap<String, Int>()
        vocabText.lineSequence().forEachIndexed { index, rawLine ->
            val line = rawLine.trimEnd('\r')
            if (line.isBlank()) return@forEachIndexed
            val separator = line.indexOf(' ')
            if (separator <= 0) {
                error("invalid vocab line ${index + 1}: expected '<token> <id>'")
            }
            val token = line.substring(0, separator)
            val idText = line.substring(separator + 1).trim()
            val id = idText.toIntOrNull()
                ?: error("invalid vocab id at line ${index + 1}: $idText")
            vocab[token] = id
        }
        return vocab
    }
}

/** 去除组合附加符号，实现拉丁字母去重音。 */
private fun stripAccents(text: String): String {
    val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
    val builder = StringBuilder(decomposed.length)
    for (char in decomposed) {
        if (Character.getType(char) == Character.NON_SPACING_MARK.toInt()) continue
        builder.append(char)
    }
    return builder.toString()
}

/** 判断是否为控制类字符。 */
private fun isControlChar(char: Char): Boolean {
    val type = Character.getType(char)
    return type == Character.CONTROL.toInt() ||
        type == Character.FORMAT.toInt() ||
        type == Character.SURROGATE.toInt() ||
        type == Character.PRIVATE_USE.toInt() ||
        type == Character.UNASSIGNED.toInt()
}

/** 判断是否为标点字符，覆盖 ASCII 标点与通用类别标点。 */
private fun isPunctuationChar(char: Char): Boolean {
    return Character.getType(char) in punctuationCategories
}

/** Unicode 标点类别集合，取自 Java 字符类型常量。 */
private val punctuationCategories: Set<Int> = setOf(
    Character.CONNECTOR_PUNCTUATION.toInt(),
    Character.DASH_PUNCTUATION.toInt(),
    Character.START_PUNCTUATION.toInt(),
    Character.END_PUNCTUATION.toInt(),
    Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
    Character.FINAL_QUOTE_PUNCTUATION.toInt(),
    Character.OTHER_PUNCTUATION.toInt(),
)

private const val BERT_UNKNOWN_TOKEN = "[UNK]"
private const val BERT_CLASS_TOKEN = "[CLS]"
private const val BERT_SEPARATOR_TOKEN = "[SEP]"
private const val BERT_PAD_TOKEN = "[PAD]"
