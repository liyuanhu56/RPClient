package me.kafuuneko.rpclient.libs.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RagRankerTest {
    private fun chunk(id: Long): RagSourceChunk {
        return RagSourceChunk(
            id = id,
            ownerType = RagOwnerType.ChatMessage,
            ownerId = id,
            text = "chunk-$id",
        )
    }

    private fun unit(x: Float, y: Float): FloatArray {
        return VectorMath.normalize(floatArrayOf(x, y))
    }

    @Test
    fun ordersByCosineSimilarityAndFiltersThreshold() {
        val query = floatArrayOf(1f, 0f)
        val candidates = listOf(
            chunk(1) to unit(0.6f, 0.8f),
            chunk(2) to unit(1f, 0f),
            chunk(3) to unit(0f, 1f),
        )

        val result = RagRanker.rank(query, candidates, topK = 2, minScore = 0.5f)

        assertEquals(listOf(2L, 1L), result.map { it.id })
        assertEquals(1f, result[0].score, 1e-5f)
        assertEquals(0.6f, result[1].score, 1e-5f)
    }

    @Test
    fun breaksScoreTiesByAscendingId() {
        val query = floatArrayOf(1f, 0f)
        val candidates = listOf(
            chunk(5) to unit(1f, 0f),
            chunk(2) to unit(1f, 0f),
        )

        val result = RagRanker.rank(query, candidates, topK = 8, minScore = 0f)

        assertEquals(listOf(2L, 5L), result.map { it.id })
    }

    @Test
    fun keepsOnlyBestScorePerChunkId() {
        val query = floatArrayOf(1f, 0f)
        val candidates = listOf(
            chunk(7) to unit(1f, 1f),
            chunk(7) to unit(1f, 0f),
        )

        val result = RagRanker.rank(query, candidates, topK = 8, minScore = 0f)

        assertEquals(1, result.size)
        assertEquals(7L, result[0].id)
        assertEquals(1f, result[0].score, 1e-5f)
    }

    @Test
    fun returnsEmptyWhenTopKIsNotPositive() {
        val query = floatArrayOf(1f, 0f)

        assertTrue(RagRanker.rank(query, listOf(chunk(1) to unit(1f, 0f)), 0, 0f).isEmpty())
    }

    @Test
    fun filtersCandidatesBelowMinScore() {
        val query = floatArrayOf(1f, 0f)
        val candidates = listOf(chunk(1) to unit(0.6f, 0.8f))

        assertTrue(RagRanker.rank(query, candidates, topK = 8, minScore = 0.7f).isEmpty())
    }
}
