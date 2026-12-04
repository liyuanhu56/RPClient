package me.kafuuneko.rpclient.libs.rag

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.AppModel

/**
 * 本地嵌入模型提供者。
 *
 * - 支持按偏好在两档量化 ONNX 模型间切换：增强档 bge-large（1024 维）与标准档 bge-base（768 维）。
 * - 加载失败时自动降级为纯 Kotlin 哈希向量；失败原因保留在状态里供设置页展示。
 * - 档位变化后下次访问自动重载，旧模型缓存文件随载随清。
 */
class LocalEmbeddingModelProvider(
    private val mContext: Context
) {
    /** 保证模型并发初始化只有一个执行者。 */
    private val mLoadMutex = Mutex()

    /** 已装载的模型实例。 */
    @Volatile
    private var mModel: EmbeddingModel? = null

    /** 当前装载实例对应的档位键；与偏好不一致时触发重载。 */
    @Volatile
    private var mLoadedModelKey: String? = null

    /** 最近一次加载失败的原因；成功时为空。 */
    @Volatile
    private var mLastError: String? = null

    /** 是否正在加载模型。 */
    @Volatile
    private var mLoading = false

    /**
     * 获取嵌入模型，必要时完成首次加载或在档位切换后重载。
     */
    suspend fun model(): EmbeddingModel {
        val key = AppModel.ragEmbeddingModel
        mModel?.let { loaded -> if (mLoadedModelKey == key) return loaded }
        return mLoadMutex.withLock {
            val currentKey = AppModel.ragEmbeddingModel
            val loaded = mModel
            if (loaded != null && mLoadedModelKey == currentKey) {
                loaded
            } else {
                loadModel(currentKey).also { loadedModel ->
                    mModel = loadedModel
                    mLoadedModelKey = currentKey
                }
            }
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

    /** 清空缓存状态，用于档位切换或用户手动重试加载。 */
    suspend fun reset() {
        mLoadMutex.withLock {
            mModel = null
            mLoadedModelKey = null
            mLastError = null
        }
    }

    /** 实际装载指定档位的模型并返回可用实例。 */
    private suspend fun loadModel(modelKey: String): EmbeddingModel {
        mLoading = true
        return try {
            withContext(Dispatchers.IO) { loadOnnxModel(specFor(modelKey)) }
        } catch (error: Throwable) {
            mLastError = error.message ?: error.javaClass.simpleName
            HashingEmbeddingModel()
        } finally {
            mLoading = false
        }
    }

    /** 从 assets 拷贝指定档位的模型与词表，并创建 ONNX 会话。 */
    private fun loadOnnxModel(spec: EmbeddingModelSpec): EmbeddingModel {
        val assets = mContext.assets
        val targetDir = File(mContext.filesDir, MODEL_DIRECTORY).apply { mkdirs() }
        val modelFile = File(targetDir, spec.fileName)
        // 版本或大小变化时重新拷贝，避免使用旧模型残留文件。
        if (!modelFile.exists() || modelFile.length() != spec.assetBytes) {
            assets.open(spec.assetPath).use { input ->
                modelFile.outputStream().use { output -> input.copyTo(output) }
            }
        }
        // 清理其他档位留下的模型缓存文件，避免私有目录体积翻倍。
        spec.allFileNames
            .filter { name -> name != spec.fileName }
            .forEach { name -> File(targetDir, name).delete() }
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
            id = spec.id,
            dimension = spec.dimension,
        )
    }

    /** 按偏好键解析模型规格；未知键回退到增强档。 */
    private fun specFor(modelKey: String): EmbeddingModelSpec {
        return if (modelKey == AppModel.RAG_EMBEDDING_MODEL_STANDARD) STANDARD_SPEC else ENHANCED_SPEC
    }

    /** 单个嵌入模型档位的静态描述。 */
    private data class EmbeddingModelSpec(
        val id: String,
        val dimension: Int,
        val fileName: String,
        val assetPath: String,
        val assetBytes: Long,
    ) {
        /** 全部档位的文件名集合，用于清理旧档缓存。 */
        val allFileNames: List<String>
            get() = listOf(ENHANCED_SPEC.fileName, STANDARD_SPEC.fileName)
    }

    companion object {
        /** 未加载时展示的占位模型标识。 */
        private const val PENDING_MODEL_ID = "pending"

        /** 增强档：bge-large-zh-v1.5 量化模型，1024 维，检索质量更高。 */
        private val ENHANCED_SPEC = EmbeddingModelSpec(
            id = "bge-large-zh-v1.5-int8",
            dimension = 1024,
            fileName = "bge-large-zh-v1.5-int8.onnx",
            assetPath = "rag/bge-large-zh-v1.5-int8.onnx",
            assetBytes = 327_363_707L,
        )

        /** 标准档：bge-base-zh-v1.5 量化模型，768 维，速度与体积更友好。 */
        private val STANDARD_SPEC = EmbeddingModelSpec(
            id = "bge-base-zh-v1.5-int8",
            dimension = 768,
            fileName = "bge-base-zh-v1.5-int8.onnx",
            assetPath = "rag/bge-base-zh-v1.5-int8.onnx",
            assetBytes = 102_868_746L,
        )

        /** 模型文件在应用私有目录中的子目录。 */
        private const val MODEL_DIRECTORY = "rag"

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
