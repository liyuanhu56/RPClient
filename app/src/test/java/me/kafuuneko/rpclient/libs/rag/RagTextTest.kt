package me.kafuuneko.rpclient.libs.rag

import org.junit.Assert.assertEquals
import org.junit.Test

class RagTextTest {
    @Test
    fun normalizesFullWidthPunctuationAndWhitespace() {
        assertEquals("你好, 世界!", RagText.normalize("  你好，  世界！ "))
        assertEquals("a-b", RagText.normalize("A—B"))
    }

    @Test
    fun truncateByCharsKeepsPrefixAndHandlesEdgeValues() {
        assertEquals("abc", RagText.truncateByChars("abcdef", 3))
        assertEquals("abcdef", RagText.truncateByChars("abcdef", 10))
        assertEquals("", RagText.truncateByChars("abcdef", 0))
        assertEquals("", RagText.normalize("   \n  "))
    }
}
