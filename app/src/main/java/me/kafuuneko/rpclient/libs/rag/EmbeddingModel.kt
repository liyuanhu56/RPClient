package me.kafuuneko.rpclient.libs.rag

/**
 * 文本向量化抽象，屏蔽具体实现（哈希特征、本地 ONNX 模型等）。
 *
 * 约束：
 * - [dimension] 必须在同一索引生命周期内保持稳定，向量入库后不可更换模型或维度。
 * - 实现需要保证相同输入产生相同输出，避免增量索引与全量索引互相不可比较。
 */
interface EmbeddingModel {
    /** 模型标识，用于索引版本校验。 */
    val id: String

    /** 向量维度。 */
    val dimension: Int

    /**
     * 批量向量化。
     *
     * @param texts 待向量化文本，顺序与返回列表一致
     * @return 与输入等长的向量列表，每个向量长度均为 [dimension]
     */
    suspend fun embed(texts: List<String>): List<FloatArray>

    /**
     * 单条文本向量化，默认复用批量接口。
     *
     * @param text 待向量化文本
     * @return 长度为 [dimension] 的向量
     */
    suspend fun embedOne(text: String): FloatArray = embed(listOf(text)).first()
}

/**
 * 纯 Kotlin 的确定性特征哈希向量模型，不依赖任何模型文件。
 *
 * 设计：
 * - 先做小写化与中文标点归一，再按空白边界取字符 1/2/3-gram。
 * - 每个 gram 用 FNV-1a 稳定散列到 [dimension] 范围并累加权重。
 * - 最后做 L2 归一化，使余弦相似度等价于归一化后的点积。
 * - 空文本或纯空白文本返回全零向量，交由检索层按低分过滤。
 */
class HashingEmbeddingModel(override val dimension: Int = 384) : EmbeddingModel {
    override val id: String = "hashing-$dimension"

    init {
        require(dimension > 0) { "dimension must be positive: $dimension" }
    }

    /**
     * 批量向量化，逐条独立计算并保持输入顺序。
     *
     * @param texts 待向量化文本列表
     * @return 与输入等长的归一化向量
     */
    override suspend fun embed(texts: List<String>): List<FloatArray> {
        return texts.map { embedText(it) }
    }

    /** 计算单条文本的特征哈希向量；空白文本返回全零向量。 */
    private fun embedText(text: String): FloatArray {
        val vector = FloatArray(dimension)
        val normalized = RagText.normalize(text)
        if (normalized.isEmpty()) return vector
        // 以空白为边界分段，避免 n-gram 跨词拼接引入无关特征。
        for (segment in normalized.split(' ')) {
            addSegmentFeatures(segment, vector)
        }
        return VectorMath.normalize(vector)
    }

    /** 为单个非空片段累加各阶字符 gram 的哈希权重。 */
    private fun addSegmentFeatures(segment: String, vector: FloatArray) {
        if (segment.isEmpty()) return
        val codePoints = toCodePoints(segment)
        // 一至三阶 gram 兼顾短查询与短语顺序信息。
        for (gramSize in MIN_GRAM_SIZE..MAX_GRAM_SIZE) {
            if (codePoints.size < gramSize) continue
            for (start in 0..(codePoints.size - gramSize)) {
                val hash = fnv1a(codePoints, start, gramSize)
                val index = (hash and Int.MAX_VALUE) % dimension
                vector[index] += 1f
            }
        }
    }
}

/** 将字符串按 Unicode 码点展开，避免代理对被拆成半个字符。 */
private fun toCodePoints(text: String): IntArray {
    val codePoints = IntArray(text.length)
    var count = 0
    var index = 0
    while (index < text.length) {
        val codePoint = text.codePointAt(index)
        codePoints[count] = codePoint
        count++
        index += Character.charCount(codePoint)
    }
    return codePoints.copyOf(count)
}

/** FNV-1a 32 位哈希，逐字节展开码点，结果在不同进程和平台上一致。 */
private fun fnv1a(codePoints: IntArray, start: Int, length: Int): Int {
    var hash = FNV_OFFSET_BASIS
    for (offset in 0 until length) {
        val codePoint = codePoints[start + offset]
        var shift = 0
        while (shift < 32) {
            hash = hash xor ((codePoint ushr shift) and 0xFF)
            hash *= FNV_PRIME
            shift += 8
        }
    }
    return hash
}

private const val MIN_GRAM_SIZE = 1
private const val MAX_GRAM_SIZE = 3
private const val FNV_OFFSET_BASIS = -2128831035
private const val FNV_PRIME = 16777619
