package me.kafuuneko.rpclient.libs.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RagChunkerTest {
    @Test
    fun splitsSentencesIntoOrderedChunks() {
        val text = "第一句话。第二句话！第三句话？"

        val chunks = RagChunker.chunkPlainText(text, maxChars = 8, overlapChars = 0)

        assertEquals(3, chunks.size)
        assertEquals("第一句话。", chunks[0])
        assertEquals("第二句话！", chunks[1])
        assertEquals("第三句话？", chunks[2])
    }

    @Test
    fun prependsTailOverlapToFollowingChunk() {
        val text = "AAAAAAAAAA。BBBBBBBBBB。CCCCCCCCCC。"

        val chunks = RagChunker.chunkPlainText(text, maxChars = 16, overlapChars = 4)

        assertTrue(chunks.size >= 2)
        assertTrue(chunks[1].startsWith(chunks[0].takeLast(4)))
        assertTrue(chunks.all { it.length <= 16 })
    }

    @Test
    fun hardSplitsOverlongSentence() {
        val text = "abcdefghijklmnopqrstuvwxyz"

        val chunks = RagChunker.chunkPlainText(text, maxChars = 10, overlapChars = 0)

        assertEquals(listOf("abcdefghij", "klmnopqrst", "uvwxyz"), chunks)
        assertEquals(text, chunks.joinToString(""))
    }

    @Test
    fun returnsEmptyForBlankText() {
        assertTrue(RagChunker.chunkPlainText("").isEmpty())
        assertTrue(RagChunker.chunkPlainText("   \n\t  ").isEmpty())
    }

    @Test
    fun neverExceedsLimitForLongChineseText() {
        val text = ("雨夜的小镇很安静。" + "旅店的灯光照在湿漉漉的石板上。").repeat(40)

        val chunks = RagChunker.chunkPlainText(text, maxChars = 64, overlapChars = 8)

        assertTrue(chunks.isNotEmpty())
        assertTrue(chunks.all { it.length <= 64 })
        assertTrue(chunks.last().contains("石板上。"))
    }

    @Test
    fun keepsOverlapNoLargerThanBlockCapacity() {
        val text = "一二三四五六七八九十。"

        val chunks = RagChunker.chunkPlainText(text, maxChars = 5, overlapChars = 100)

        assertTrue(chunks.all { it.length <= 5 })
    }
}
