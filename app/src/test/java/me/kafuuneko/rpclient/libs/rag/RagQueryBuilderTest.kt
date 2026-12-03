package me.kafuuneko.rpclient.libs.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RagQueryBuilderTest {
    @Test
    fun truncatesToBudgetKeepingUserPrefix() {
        val result = RagQueryBuilder.build(
            userMessage = "一二三四五六七八九十",
            recentMessages = emptyList(),
            summary = null,
            maxChars = 4,
        )

        assertEquals("一二三四", result)
    }

    @Test
    fun keepsUserMessageBeforeRecentAndSummary() {
        val result = RagQueryBuilder.build(
            userMessage = "当前问题",
            recentMessages = listOf("旧消息", "最近的回复"),
            summary = "很久以前的摘要",
            maxChars = 512,
        )

        assertTrue(result.startsWith("当前问题"))
        assertTrue(result.contains("最近的回复"))
        assertTrue(result.contains("很久以前的摘要"))
    }

    @Test
    fun usesOnlyLastThreeRecentMessages() {
        val result = RagQueryBuilder.build(
            userMessage = null,
            recentMessages = listOf("m1", "m2", "m3", "m4", "m5"),
            summary = null,
            maxChars = 512,
        )

        assertFalse(result.contains("m1"))
        assertFalse(result.contains("m2"))
        assertTrue(result.contains("m3"))
        assertTrue(result.contains("m5"))
    }

    @Test
    fun keepsSummaryTailWhenBudgetIsTight() {
        val result = RagQueryBuilder.build(
            userMessage = null,
            recentMessages = emptyList(),
            summary = "0123456789",
            maxChars = 5,
        )

        assertEquals("56789", result)
    }

    @Test
    fun neverExceedsMaxChars() {
        val result = RagQueryBuilder.build(
            userMessage = "问题".repeat(100),
            recentMessages = listOf("回复".repeat(100)),
            summary = "摘要".repeat(100),
            maxChars = 50,
        )

        assertEquals(50, result.length)
    }

    @Test
    fun returnsEmptyForBlankInputs() {
        assertEquals(
            "",
            RagQueryBuilder.build(null, listOf("", "  "), null),
        )
        assertEquals(
            "",
            RagQueryBuilder.build("   ", emptyList(), "  "),
        )
    }
}
