package me.kafuuneko.rpclient.libs.rag

/**
 * 句级切分工具，供分块与抽取式摘要共享同一套边界规则。
 *
 * 规则：
 * - 句末标点包含中英文句号、问号、叹号、分号、换行与省略号。
 * - 连续的句末标点及其后的右引号、右括号归属同一句，避免产生只有引号的碎片。
 * - 返回结果已去除首尾空白，纯空白句子会被丢弃。
 */
internal object RagSentenceSplitter {
    /**
     * 按句末标点切分文本。
     *
     * @param text 原始文本
     * @return 保持原文顺序的句子列表
     */
    fun split(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val sentences = mutableListOf<String>()
        val current = StringBuilder()
        var index = 0
        while (index < text.length) {
            val char = text[index]
            current.append(char)
            index++
            if (!isSentenceEnd(char)) continue
            // 连续句末标点与紧随的右引号一并收进当前句。
            while (index < text.length && isSentenceEnd(text[index])) {
                current.append(text[index])
                index++
            }
            while (index < text.length && isClosingPunctuation(text[index])) {
                current.append(text[index])
                index++
            }
            appendSentence(sentences, current)
        }
        appendSentence(sentences, current)
        return sentences
    }

    /** 判断是否为句末标点。 */
    private fun isSentenceEnd(char: Char): Boolean {
        return char in SENTENCE_END_CHARS
    }

    /** 判断是否属于句末收尾的右引号与右括号。 */
    private fun isClosingPunctuation(char: Char): Boolean {
        return char in CLOSING_CHARS
    }

    /** 追加非空句子并清空缓冲。 */
    private fun appendSentence(sentences: MutableList<String>, current: StringBuilder) {
        val sentence = current.toString().trim()
        if (sentence.isNotEmpty()) sentences.add(sentence)
        current.setLength(0)
    }

    private const val SENTENCE_END_CHARS = "。！？.!?；;\n\r…"
    private const val CLOSING_CHARS = "”’）)】]》>」』\""
}
