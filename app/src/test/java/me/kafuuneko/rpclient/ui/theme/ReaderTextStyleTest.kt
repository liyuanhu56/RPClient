package me.kafuuneko.rpclient.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 阅读正文字号换算与边界钳制的行为验证。 */
class ReaderTextStyleTest {

    /** [readerTextStyle] 按设置字号生成 fontSize，行高取 1.55 倍。 */
    @Test
    fun buildsStyleWithConfiguredSizeAndLineHeight() {
        val style = readerTextStyle(24)
        assertEquals(24f, style.fontSize.value, 0.01f)
        assertEquals(24f * 1.55f, style.lineHeight.value, 0.01f)
    }

    /** 低于下限时钳制到 12sp，避免过小不可读。 */
    @Test
    fun clampsBelowMinimum() {
        val style = readerTextStyle(5)
        assertEquals(12f, style.fontSize.value, 0.01f)
        assertTrue(style.lineHeight.value > style.fontSize.value)
    }

    /** 高于上限时钳制到 32sp，避免撑破气泡布局。 */
    @Test
    fun clampsAboveMaximum() {
        val style = readerTextStyle(99)
        assertEquals(32f, style.fontSize.value, 0.01f)
    }

    /** 边界值 12 与 32 原样接受，用于设置页档位。 */
    @Test
    fun acceptsBoundaryValues() {
        assertEquals(12f, readerTextStyle(12).fontSize.value, 0.01f)
        assertEquals(32f, readerTextStyle(32).fontSize.value, 0.01f)
    }
}
