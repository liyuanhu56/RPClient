package me.kafuuneko.rpclient.libs.rag

import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VectorMathTest {
    @Test
    fun normalizesVectorToUnitLength() {
        val result = VectorMath.normalize(floatArrayOf(3f, 4f))

        assertEquals(0.6f, result[0], 1e-6f)
        assertEquals(0.8f, result[1], 1e-6f)
    }

    @Test
    fun keepsZeroVectorUntouched() {
        val result = VectorMath.normalize(floatArrayOf(0f, 0f))

        assertEquals(0f, result[0], 0f)
        assertEquals(0f, result[1], 0f)
    }

    @Test
    fun computesCosineSimilarity() {
        val left = floatArrayOf(1f, 0f)
        val right = floatArrayOf(0f, 1f)

        assertEquals(1f, VectorMath.cosine(left, left), 1e-6f)
        assertEquals(0f, VectorMath.cosine(left, right), 1e-6f)
    }

    @Test
    fun returnsZeroCosineForDifferentLengths() {
        val result = VectorMath.cosine(floatArrayOf(1f, 0f), floatArrayOf(1f, 0f, 0f))

        assertEquals(0f, result, 0f)
    }

    @Test
    fun serializesFloatsAsLittleEndian() {
        val bytes = VectorMath.toBytes(floatArrayOf(1f))

        assertEquals(4, bytes.size)
        assertEquals(0x00.toByte(), bytes[0])
        assertEquals(0x00.toByte(), bytes[1])
        assertEquals(0x80.toByte(), bytes[2])
        assertEquals(0x3F.toByte(), bytes[3])
    }

    @Test
    fun restoresVectorFromBytes() {
        val source = floatArrayOf(0.5f, -1.25f, 8f)
        val restored = VectorMath.fromBytes(VectorMath.toBytes(source))

        assertEquals(source.size, restored.size)
        for (index in source.indices) {
            assertEquals(source[index], restored[index], 0f)
        }
    }

    @Test
    fun rejectsByteLengthThatIsNotMultipleOfFour() {
        assertThrows(IllegalArgumentException::class.java) {
            VectorMath.fromBytes(byteArrayOf(1, 2, 3))
        }
    }

    @Test
    fun normalizesVectorsProducedByHashingModel() {
        val vector = VectorMath.normalize(floatArrayOf(1f, 1f, 1f))
        var sum = 0.0
        for (value in vector) {
            sum += value.toDouble() * value
        }

        assertTrue(sqrt(sum) > 0.999)
    }
}
