package me.kafuuneko.rpclient.libs.rag

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 本地嵌入模型提供者。
 *
 * - 优先加载随 APK 打包的量化 ONNX 模型，失败时自动降级为纯 Kotlin 哈希向量。
 * - 模型只初始化一次；加载失败的原因保留在状态里供设置页展示。
 * - 所有文件拷贝与模型装载都在 IO 线程执行，避免阻塞界面。
 */
class LocalEmbeddingModelProvider(
    private val mContext: Context
) {
    /** 保证模型并发初始化只有一个执行者。 */
    private val mLoadMutex = Mutex()

    /** 已装载的模型实例。 */
    @Volatile
    private var mModel: EmbeddingModel? = null

    /** 最近一次加载失败的原因；成功时为空。 */
    @Volatile
    private var mLastError: String? = null

    /** 是否正在加载模型。 */
    @Volatile
    private var mLoading = false

    /**
     * 获取嵌入模型，必要时完成首次加载。
     */
    suspend fun model(): EmbeddingModel {
        mModel?.let { loaded -> return loaded }
        return mLoadMutex.withLock {
            mModel ?: loadModel().also { loaded -> mModel = loaded }
        }
    }

    /** 读取当前模型状态，不触发加载。 */
    fun status(): RagModelStatus {
        val model = mModel
        return RagModelStatus(
            modelId = model?.id ?: PENDING_MODEL_ID,
            dimension = model?.dimension ?: 0,
            onnxAvailable = model is OnnxEmbeddingModel,
            loading = mLoading,
            lastError = mLastError,
        )
    }

    /** 清空缓存状态，用于用户手动重试加载。 */
    suspend fun reset() {
        mLoadMutex.withLock {
            mModel = null
            mLastError = null
        }
    }

    /** 实际装载模型并返回可用实例。 */
    private suspend fun loadModel(): EmbeddingModel {
        mLoading = true
        return try {
            withContext(Dispatchers.IO) { loadOnnxModel() }
        } catch (error: Throwable) {
            mLastError = error.message ?: error.javaClass.simpleName
            HashingEmbeddingModel()
        } finally {
            mLoading = false
        }
    }

    /** 从 assets 拷贝模型与词表，并创建 ONNX 会话。 */
    private fun loadOnnxModel(): EmbeddingModel {
        val assets = mContext.assets
        val targetDir = File(mContext.filesDir, MODEL_DIRECTORY).apply { mkdirs() }
        val modelFile = File(targetDir, MODEL_FILE_NAME)
        // 版本或大小变化时重新拷贝，避免使用旧模型残留文件。
        if (!modelFile.exists() || modelFile.length() != MODEL_ASSET_BYTES) {
            assets.open(MODEL_ASSET_PATH).use { input ->
                modelFile.outputStream().use { output -> input.copyTo(output) }
            }
        }
        val vocabText = assets.open(VOCAB_ASSET_PATH).bufferedReader().use { reader ->
            reader.readText()
        }
        val vocab = BertTokenizerLoader.parseVocab(vocabText)
        val tokenizer = BertWordPieceTokenizer(vocab)
        val environment = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        val session = environment.createSession(modelFile.absolutePath, options)
        return OnnxEmbeddingModel(
            mEnvironment = environment,
            mSession = session,
            mTokenizer = tokenizer,
            id = MODEL_ID,
            dimension = MODEL_DIMENSION,
        )
    }

    companion object {
        /** 未加载时展示的占位模型标识。 */
        private const val PENDING_MODEL_ID = "pending"

        /** 本地模型标识，随模型文件版本变化。 */
        private const val MODEL_ID = "bge-small-zh-v1.5-int8"

        /** bge-small-zh-v1.5 的隐藏层维度。 */
        private const val MODEL_DIMENSION = 512

        /** 模型文件在应用私有目录中的子目录。 */
        private const val MODEL_DIRECTORY = "rag"

        /** 拷贝后的模型文件名。 */
        private const val MODEL_FILE_NAME = "bge-small-zh-v1.5-int8.onnx"

        /** APK 内模型资源路径。 */
        private const val MODEL_ASSET_PATH = "rag/bge-small-zh-v1.5-int8.onnx"

        /** 量化模型文件字节数，用于判断私有目录中的副本是否完整。 */
        private const val MODEL_ASSET_BYTES = 24_010_842L

        /** APK 内 BERT 词表资源路径。 */
        private const val VOCAB_ASSET_PATH = "rag/vocab.txt"
    }
}

/** 本地嵌入模型的运行状态，用于设置页展示。 */
data class RagModelStatus(
    /** 当前生效的模型标识。 */
    val modelId: String,
    /** 向量维度；尚未加载时为 0。 */
    val dimension: Int,
    /** 是否成功使用 ONNX 模型；false 表示已降级为哈希向量。 */
    val onnxAvailable: Boolean,
    /** 是否正在加载。 */
    val loading: Boolean,
    /** 最近一次加载失败的原因。 */
    val lastError: String?,
)
