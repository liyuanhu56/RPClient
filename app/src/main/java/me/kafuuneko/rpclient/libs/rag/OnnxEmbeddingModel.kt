package me.kafuuneko.rpclient.libs.rag

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 基于 ONNX Runtime 的本地 BERT 句向量模型。
 *
 * - 输入为 BERT WordPiece 编码后的 input_ids、attention_mask 与 token_type_ids。
 * - 取 last_hidden_state 做掩码均值池化，再 L2 归一化，得到可直接做余弦检索的向量。
 * - 推理在单例会话上串行执行，避免多线程同时调用同一 session 造成原生崩溃。
 */
class OnnxEmbeddingModel(
    private val mEnvironment: OrtEnvironment,
    private val mSession: OrtSession,
    private val mTokenizer: BertWordPieceTokenizer,
    override val id: String,
    override val dimension: Int,
) : EmbeddingModel {

    /** 原生会话不是线程安全的，所有推理通过同一把锁串行化。 */
    private val mInferenceLock = Any()

    /** 模型实际声明的输入名，用于兼容缺少 token_type_ids 的导出。 */
    private val mInputNames: Set<String> = mSession.inputNames

    /**
     * 批量向量化；文本之间彼此独立，按顺序逐条推理。
     */
    override suspend fun embed(texts: List<String>): List<FloatArray> {
        if (texts.isEmpty()) return emptyList()
        return withContext(Dispatchers.Default) {
            texts.map { text -> embedBlocking(text) }
        }
    }

    /** 单条文本的同步推理入口。 */
    private fun embedBlocking(text: String): FloatArray {
        val ids = mTokenizer.encode(text, maxLength = MAX_SEQUENCE_LENGTH)
        val length = ids.size
        val inputIds = LongArray(length) { index -> ids[index].toLong() }
        val attentionMask = LongArray(length) { 1L }
        val tokenTypeIds = LongArray(length)
        val tensors = mutableMapOf<String, OnnxTensor>()
        try {
            // 只提交模型声明过的输入，兼容省略 token_type_ids 的导出。
            tensors["input_ids"] = OnnxTensor.createTensor(mEnvironment, arrayOf(inputIds))
            tensors["attention_mask"] =
                OnnxTensor.createTensor(mEnvironment, arrayOf(attentionMask))
            if ("token_type_ids" in mInputNames) {
                tensors["token_type_ids"] = OnnxTensor.createTensor(mEnvironment, arrayOf(tokenTypeIds))
            }
            val inputs = tensors.filterKeys { name -> name in mInputNames }
            return synchronized(mInferenceLock) {
                mSession.run(inputs).use { result ->
                    clsPool(result.get(0).value)
                }
            }
        } finally {
            tensors.values.forEach { tensor -> tensor.close() }
        }
    }

    /**
     * 取 [CLS] 位置的隐藏状态并归一化。
     *
     * bge-base-zh-v1.5 沿用小模型的 1_Pooling 配置使用 cls token，均值池化会显著降低召回质量，
     * 因此这里固定取序列首位的向量。
     *
     * @param output 形状为 [1, sequence, hidden] 的浮点输出
     */
    @Suppress("UNCHECKED_CAST")
    private fun clsPool(output: Any): FloatArray {
        val batch = output as Array<Array<FloatArray>>
        val hidden = batch.firstOrNull()?.firstOrNull() ?: return FloatArray(dimension)
        val vector = FloatArray(dimension) { index -> hidden.getOrElse(index) { 0f } }
        return VectorMath.normalize(vector)
    }

    companion object {
        /** 单条文本允许的最大 Token 数，覆盖绝大多数世界书条目。 */
        private const val MAX_SEQUENCE_LENGTH = 256
    }
}
