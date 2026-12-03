package me.kafuuneko.rpclient.libs.rag

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * 向量基础运算工具。
 *
 * 职责：
 * - 提供 L2 归一化与余弦相似度，保证不同来源向量可比。
 * - 提供 IEEE754 float32 小端序列化，供 Room 或文件索引持久化向量。
 */
object VectorMath {
    /**
     * L2 归一化向量。
     *
     * @param v 原始向量
     * @return 单位向量；零向量或非法范数时返回同长度的副本
     */
    fun normalize(v: FloatArray): FloatArray {
        var sum = 0.0
        for (value in v) {
            sum += value.toDouble() * value.toDouble()
        }
        val norm = sqrt(sum)
        if (norm <= 0.0 || !norm.isFinite()) return v.copyOf()
        return FloatArray(v.size) { (v[it] / norm).toFloat() }
    }

    /**
     * 计算余弦相似度。
     *
     * @param a 向量甲
     * @param b 向量乙
     * @return 相似度；长度不一致或存在零向量时返回 0
     */
    fun cosine(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return 0f
        // 累加使用双精度，避免长向量点积在 Float 下丢精度。
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (index in a.indices) {
            val left = a[index].toDouble()
            val right = b[index].toDouble()
            dot += left * right
            normA += left * left
            normB += right * right
        }
        val denominator = sqrt(normA) * sqrt(normB)
        if (denominator <= 0.0 || !denominator.isFinite()) return 0f
        return (dot / denominator).toFloat()
    }

    /**
     * 以 IEEE754 float32 小端格式序列化向量。
     *
     * @param v 待序列化向量
     * @return 长度为向量长度乘 4 的字节数组
     */
    fun toBytes(v: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(v.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buffer.asFloatBuffer().put(v)
        return buffer.array()
    }

    /**
     * 读取 IEEE754 float32 小端格式的向量。
     *
     * @param bytes 字节数组，长度必须是 4 的整数倍
     * @return 还原后的向量
     * @throws IllegalArgumentException 字节长度不合法时抛出
     */
    fun fromBytes(bytes: ByteArray): FloatArray {
        require(bytes.size % Float.SIZE_BYTES == 0) {
            "byte length must be a multiple of 4: ${bytes.size}"
        }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val values = FloatArray(bytes.size / Float.SIZE_BYTES)
        buffer.asFloatBuffer().get(values)
        return values
    }
}
