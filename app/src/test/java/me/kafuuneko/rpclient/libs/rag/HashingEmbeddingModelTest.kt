package me.kafuuneko.rpclient.libs.rag

import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HashingEmbeddingModelTest {
    private val model = HashingEmbeddingModel(dimension = 384)

    @Test
    fun exposesStableIdAndDimension() {
        assertEquals("hashing-384", model.id)
        assertEquals(384, model.dimension)
    }

    @Test
    fun producesIdenticalVectorsForSameInputAcrossInstances() {
        val text = "你好，今天的天气很好"
        val first = runSuspend { model.embedOne(text) }
        val second = runSuspend { HashingEmbeddingModel(dimension = 384).embedOne(text) }

        assertTrue(first.contentEquals(second))
    }

    @Test
    fun l2NormalizesNonEmptyVector() {
        val vector = runSuspend { model.embedOne("你好，世界") }
        var sum = 0.0
        for (value in vector) {
            sum += value.toDouble() * value
        }

        assertEquals(1.0, sqrt(sum), 1e-4)
    }

    @Test
    fun returnsZeroVectorForBlankInput() {
        val blank = runSuspend { model.embedOne("   \n\t ") }
        val empty = runSuspend { model.embedOne("") }

        assertTrue(blank.all { it == 0f })
        assertTrue(empty.all { it == 0f })
    }

    @Test
    fun ranksSimilarChineseSentenceAboveUnrelatedOne() {
        val query = runSuspend { model.embedOne("今天天气很好") }
        val similar = runSuspend { model.embedOne("今天的天气真的很好") }
        val unrelated = runSuspend { model.embedOne("数据库连接失败需要重试") }

        assertTrue(VectorMath.cosine(query, similar) > VectorMath.cosine(query, unrelated))
    }

    @Test
    fun punctuationNormalizationKeepsVectorsIdentical() {
        val halfWidth = runSuspend { model.embedOne("你好,世界!") }
        val fullWidth = runSuspend { model.embedOne("你好，世界！") }

        assertEquals(1f, VectorMath.cosine(halfWidth, fullWidth), 1e-5f)
    }
}

/** 在测试内同步执行不真正挂起的 suspend 代码，不引入协程依赖。 */
private fun <T> runSuspend(block: suspend () -> T): T {
    var outcome: Result<T>? = null
    block.startCoroutine(
        object : Continuation<T> {
            override val context = EmptyCoroutineContext

            override fun resumeWith(result: Result<T>) {
                outcome = result
            }
        },
    )
    return checkNotNull(outcome) { "suspend block did not complete synchronously" }.getOrThrow()
}
