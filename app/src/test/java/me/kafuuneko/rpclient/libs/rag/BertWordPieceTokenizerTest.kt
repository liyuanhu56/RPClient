package me.kafuuneko.rpclient.libs.rag

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BertWordPieceTokenizerTest {
    private val baseVocab = mapOf(
        "[PAD]" to 0,
        "[UNK]" to 1,
        "[CLS]" to 2,
        "[SEP]" to 3,
        "hello" to 4,
        "world" to 5,
        "你" to 6,
        "好" to 7,
    )

    @Test
    fun encodesEnglishSentenceWithSpecialTokens() {
        val tokenizer = BertWordPieceTokenizer(baseVocab)

        assertArrayEquals(intArrayOf(2, 4, 5, 3), tokenizer.encode("Hello world"))
    }

    @Test
    fun encodesChineseCharactersOneByOne() {
        val tokenizer = BertWordPieceTokenizer(baseVocab)

        assertArrayEquals(intArrayOf(2, 6, 7, 3), tokenizer.encode("你好"))
    }

    @Test
    fun fallsBackToUnknownTokenForUnknownLatinCharacter() {
        val tokenizer = BertWordPieceTokenizer(baseVocab)

        assertArrayEquals(intArrayOf(2, 6, 7, 1, 3), tokenizer.encode("你好x"))
    }

    @Test
    fun fallsBackToUnknownTokenForUnknownChineseCharacter() {
        val tokenizer = BertWordPieceTokenizer(baseVocab)

        assertArrayEquals(intArrayOf(2, 6, 7, 1, 3), tokenizer.encode("你好吗"))
    }

    @Test
    fun truncatesContentButKeepsSpecialTokens() {
        val tokenizer = BertWordPieceTokenizer(baseVocab)

        assertArrayEquals(
            intArrayOf(2, 4, 4, 3),
            tokenizer.encode("hello hello hello world", maxLength = 4),
        )
    }

    @Test
    fun omitsSpecialTokensWhenDisabled() {
        val tokenizer = BertWordPieceTokenizer(baseVocab)

        assertArrayEquals(intArrayOf(6, 7), tokenizer.encode("你好", addSpecialTokens = false))
        assertArrayEquals(
            intArrayOf(4),
            tokenizer.encode("hello world", maxLength = 1, addSpecialTokens = false),
        )
    }

    @Test
    fun lowercasesAndStripsAccents() {
        val tokenizer = BertWordPieceTokenizer(baseVocab)

        assertArrayEquals(intArrayOf(2, 4, 3), tokenizer.encode("HÉLLO"))
    }

    @Test
    fun treatsOverlongWordAsSingleUnknownToken() {
        val tokenizer = BertWordPieceTokenizer(baseVocab, maxInputCharsPerWord = 3)

        assertArrayEquals(intArrayOf(2, 1, 3), tokenizer.encode("hello"))
    }

    @Test
    fun prefersLongestWordPieceMatch() {
        // 词表故意不包含完整 hello，迫使切分在 he 与 hel 之间选择更长的匹配。
        val vocab = baseVocab - "hello" + mapOf("he" to 8, "hel" to 10, "##lo" to 9)
        val tokenizer = BertWordPieceTokenizer(vocab)

        assertArrayEquals(intArrayOf(2, 10, 9, 3), tokenizer.encode("hello"))
    }

    @Test
    fun failsFastWhenSpecialTokenIsMissing() {
        assertThrows(IllegalStateException::class.java) {
            BertWordPieceTokenizer(mapOf("[PAD]" to 0, "[UNK]" to 1, "[CLS]" to 2))
        }
    }

    @Test
    fun parsesVocabSkippingBlankLines() {
        val vocab = BertTokenizerLoader.parseVocab(
            "[PAD] 0\r\n\n[UNK] 1  \nhello 4\n",
        )

        assertEquals(3, vocab.size)
        assertEquals(0, vocab["[PAD]"])
        assertEquals(1, vocab["[UNK]"])
        assertEquals(4, vocab["hello"])
    }

    @Test
    fun rejectsMalformedVocabLine() {
        assertThrows(IllegalStateException::class.java) {
            BertTokenizerLoader.parseVocab("hello4")
        }
        assertThrows(IllegalStateException::class.java) {
            BertTokenizerLoader.parseVocab("hello notANumber")
        }
    }
}
