package me.kafuuneko.rpclient.libs.rag

/**
 * RAG 基础文本工具。
 *
 * 职责：
 * - 提供 embedding 前的确定性归一化，保证同义标点和小写差异不产生额外特征。
 * - 提供按 UTF-16 字符数的安全截断，供提示词预算与查询拼接复用。
 */
object RagText {
    /**
     * 归一化文本：小写化、中文标点折算为 ASCII 标点、连续空白压缩为单个空格。
     *
     * @param text 原始文本
     * @return 去除首尾空白后的归一化文本；输入为空时返回空串
     */
    fun normalize(text: String): String {
        if (text.isEmpty()) return ""
        val builder = StringBuilder(text.length)
        for (char in text) {
            val mapped = normalizeChar(char)
            // 空白只保留一个分隔符，避免排版差异影响哈希特征。
            if (mapped.isWhitespace() || Character.isSpaceChar(mapped)) {
                if (builder.isNotEmpty() && builder.last() != ' ') builder.append(' ')
                continue
            }
            builder.append(mapped)
        }
        return builder.trim().toString()
    }

    /**
     * 按字符数截断文本，不破坏原始内容。
     *
     * @param text 原始文本
     * @param maxChars 允许保留的最大字符数，非正数时返回空串
     * @return 截断后的文本
     */
    fun truncateByChars(text: String, maxChars: Int): String {
        if (maxChars <= 0) return ""
        if (text.length <= maxChars) return text
        return text.substring(0, maxChars)
    }
}

/** 中文标点与全角标点归一化，未命中时只做小写化。 */
private fun normalizeChar(char: Char): Char {
    return when (char) {
        '，' -> ','
        '。' -> '.'
        '！' -> '!'
        '？' -> '?'
        '；' -> ';'
        '：' -> ':'
        '（' -> '('
        '）' -> ')'
        '【' -> '['
        '】' -> ']'
        '《' -> '<'
        '》' -> '>'
        '“', '”' -> '"'
        '‘', '’' -> '\''
        '、' -> ','
        '—', '–' -> '-'
        '…' -> '.'
        else -> char.lowercaseChar()
    }
}

/** 判断是否为 CJK 统一表意文字；补充平面字符不在常见对话文本中，按普通字符处理。 */
internal fun isCjkChar(char: Char): Boolean {
    return char in '\u4E00'..'\u9FFF' ||
        char in '\u3400'..'\u4DBF' ||
        char in '\uF900'..'\uFAFF'
}
