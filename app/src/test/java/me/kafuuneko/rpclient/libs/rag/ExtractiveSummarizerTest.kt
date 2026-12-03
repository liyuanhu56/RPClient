package me.kafuuneko.rpclient.libs.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtractiveSummarizerTest {
    @Test
    fun returnsEmptyForBlankText() {
        assertEquals("", ExtractiveSummarizer.summarize("", 100))
        assertEquals("", ExtractiveSummarizer.summarize("  \n\t ", 100))
    }

    @Test
    fun neverExceedsTargetChars() {
        val text = "第一句介绍角色背景。" +
            "第二句描述当前场景与天气。" +
            "第三句记录刚刚发生的冲突。" +
            "第四句补充角色的内心想法。"

        val summary = ExtractiveSummarizer.summarize(text, 12)

        assertTrue(summary.isNotEmpty())
        assertTrue(summary.length <= 12)
    }

    @Test
    fun keepsOriginalSentenceOrderWhenBudgetIsEnough() {
        val sentences = listOf(
            "角色是一名流浪剑客。",
            "他在雨夜抵达小镇。",
            "镇口的旅店灯火通明。",
            "他决定先住一晚。",
        )
        val text = sentences.joinToString("")

        val summary = ExtractiveSummarizer.summarize(text, 1024)

        assertEquals(text, summary)
        var lastIndex = -1
        for (sentence in sentences) {
            val index = summary.indexOf(sentence)
            assertTrue(index > lastIndex)
            lastIndex = index
        }
    }

    @Test
    fun truncatesSingleLongSentenceToBudget() {
        val summary = ExtractiveSummarizer.summarize("很".repeat(100), 10)

        assertEquals(10, summary.length)
    }

    @Test
    fun alwaysReturnsSomethingForNonPositiveBudget() {
        assertEquals("", ExtractiveSummarizer.summarize("有内容的一段话。", 0))
        assertEquals("", ExtractiveSummarizer.summarize("有内容的一段话。", -1))
    }
}
