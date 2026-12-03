package me.kafuuneko.rpclient.feature.tokenusage

import me.kafuuneko.rpclient.feature.tokenusage.model.TokenUsageSummaryItem
import org.junit.Assert.assertEquals
import org.junit.Test

/** 消耗统计计费口径计算的行为验证。 */
class TokenUsageBillingTest {

    /** 实际付费输入 = 总输入 - 缓存命中输入。 */
    @Test
    fun billedInputExcludesCachedTokens() {
        val summary = TokenUsageSummaryItem(
            requestCount = 2L,
            inputTokens = 1_000L,
            outputTokens = 300L,
            cachedInputTokens = 700L,
        )

        assertEquals(300L, summary.billedInputTokens)
        assertEquals(0.3f, summary.billedInputRatio, 0.001f)
    }

    /** 缓存命中超过输入时钳制到 0，避免出现负的计费输入。 */
    @Test
    fun billedInputClampsAtZero() {
        val summary = TokenUsageSummaryItem(
            requestCount = 1L,
            inputTokens = 100L,
            outputTokens = 10L,
            cachedInputTokens = 150L,
        )

        assertEquals(0L, summary.billedInputTokens)
    }

    /** 无缓存时计费输入等于总输入，占比为 1。 */
    @Test
    fun billedInputEqualsInputWithoutCache() {
        val summary = TokenUsageSummaryItem(
            requestCount = 1L,
            inputTokens = 500L,
            outputTokens = 500L,
        )

        assertEquals(500L, summary.billedInputTokens)
        assertEquals(1f, summary.billedInputRatio, 0.001f)
        assertEquals(0f, summary.cachedHitRatio, 0.001f)
    }
}
