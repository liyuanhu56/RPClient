package me.kafuuneko.rpclient.libs.llm

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.cache.PromptFingerprint
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationResponse
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderConfig
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.llm.model.LLMStreamEvent
import me.kafuuneko.rpclient.libs.llm.model.LLMUsage
import me.kafuuneko.rpclient.libs.room.entity.LlmCacheEntry
import me.kafuuneko.rpclient.libs.room.entity.LlmCacheKind
import me.kafuuneko.rpclient.libs.room.repository.LlmCacheRepository

/**
 * 带缓存能力的 LLM 客户端装饰器。
 *
 * - 完整响应缓存：请求指纹命中时直接复用本地正文，不再请求服务端。
 * - 稳定前缀记录：统计多轮对话中保持字节一致的 system 前缀，反映缓存复用覆盖面。
 * - 缓存开关、过期时间与前缀统计全部来自应用偏好，用户可以随时关闭。
 */
class CachedLLMClient(
    private val mDelegate: LLMClient,
    private val mProvider: LLMProviderConfig,
    private val mCacheRepository: LlmCacheRepository,
) : LLMClient {

    /**
     * 一次性生成；命中响应缓存时直接返回缓存正文。
     */
    override suspend fun generate(request: LLMGenerationRequest): LLMGenerationResponse {
        trackStablePrefix(request)
        val cached = readCachedResponse(request)
        if (cached != null) {
            return cached.toGenerationResponse(
                providerType = mProvider.providerType,
                fallbackModel = request.model ?: mProvider.model,
            )
        }
        val response = mDelegate.generate(request)
        writeCachedResponse(request, response)
        return response
    }

    /**
     * 流式生成；命中响应缓存时用单个增量事件回放缓存正文。
     */
    override fun streamGenerate(request: LLMGenerationRequest): Flow<LLMStreamEvent> = flow {
        trackStablePrefix(request)
        val cached = readCachedResponse(request)
        if (cached != null) {
            emit(LLMStreamEvent.Connected)
            emit(LLMStreamEvent.Delta(content = cached.content, rawChunk = ""))
            emit(
                LLMStreamEvent.Finished(
                    rawChunk = null,
                    finishReason = cached.finishReason,
                    model = cached.model,
                    usage = cached.usage,
                )
            )
            return@flow
        }
        // 收集完整流式结果，便于写入响应缓存并保留用量信息。
        var content = StringBuilder()
        var reasoning = StringBuilder()
        var finishReason: String? = null
        var usage: LLMUsage? = null
        var model = request.model ?: mProvider.model
        mDelegate.streamGenerate(request).collect { event ->
            when (event) {
                is LLMStreamEvent.Delta -> content.append(event.content)
                is LLMStreamEvent.ReasoningDelta -> reasoning.append(event.content)
                is LLMStreamEvent.Finished -> {
                    finishReason = event.finishReason
                    usage = event.usage
                    model = event.model ?: model
                }

                LLMStreamEvent.Connected -> Unit
            }
            emit(event)
        }
        writeCachedResponse(
            request = request,
            response = LLMGenerationResponse(
                content = content.toString(),
                model = model,
                provider = mProvider.providerType,
                usage = usage,
                reasoningContent = reasoning.toString(),
                finishReason = finishReason,
                rawResponse = "",
            ),
        )
    }

    /** 读取命中缓存的完整响应。 */
    private suspend fun readCachedResponse(request: LLMGenerationRequest): LlmCacheResponse? {
        if (!AppModel.responseCacheEnabled) return null
        val cacheKey = PromptFingerprint.of(request, mProvider)
        val entry = mCacheRepository.findResponse(cacheKey) ?: return null
        val text = entry.responseText ?: return null
        return LlmCacheResponse(
            content = text,
            finishReason = entry.finishReason,
            model = entry.model,
            usage = LlmCacheUsage.restore(entry.promptTokens, entry.completionTokens),
        )
    }

    /** 把本次响应写入缓存表。 */
    private suspend fun writeCachedResponse(
        request: LLMGenerationRequest,
        response: LLMGenerationResponse,
    ) {
        if (!AppModel.responseCacheEnabled) return
        if (response.content.isEmpty()) return
        if (response.content.length > MAX_CACHE_CHARS) return
        val now = System.currentTimeMillis()
        val ttlMillis = AppModel.responseCacheTtlMinutes.coerceAtLeast(1) * 60_000L
        mCacheRepository.storeResponse(
            LlmCacheEntry(
                cacheKey = PromptFingerprint.of(request, mProvider),
                kind = LlmCacheKind.Response,
                providerId = mProvider.providerId,
                providerName = mProvider.name,
                model = response.model,
                prefixHash = PromptFingerprint.stablePrefix(request),
                responseText = response.content,
                reasoningText = response.reasoningContent.takeIf { text -> text.isNotEmpty() },
                finishReason = response.finishReason,
                promptTokens = response.usage?.promptTokens ?: 0,
                completionTokens = response.usage?.completionTokens ?: 0,
                createdAt = now,
                lastHitAt = now,
                expiresAt = now + ttlMillis,
            )
        )
    }

    /** 记录本次请求的稳定前缀命中情况。 */
    private suspend fun trackStablePrefix(request: LLMGenerationRequest) {
        if (!AppModel.promptCacheTracking) return
        val prefixChars = PromptFingerprint.prefixChars(request)
        if (prefixChars <= 0) return
        mCacheRepository.observePrefix(
            providerId = mProvider.providerId,
            providerName = mProvider.name,
            model = request.model ?: mProvider.model,
            prefixHash = PromptFingerprint.stablePrefix(request),
            estimatedTokens = prefixChars / AVERAGE_CHARS_PER_TOKEN,
        )
    }

    /** 缓存命中时恢复的响应内容。 */
    private data class LlmCacheResponse(
        val content: String,
        val finishReason: String?,
        val model: String,
        val usage: LLMUsage?,
    ) {
        /** 还原为业务层使用的完整响应对象。 */
        fun toGenerationResponse(
            providerType: LLMProviderType,
            fallbackModel: String,
        ): LLMGenerationResponse {
            return LLMGenerationResponse(
                content = content,
                model = model.ifBlank { fallbackModel },
                provider = providerType,
                usage = usage,
                finishReason = finishReason,
                rawResponse = "",
            )
        }
    }

    companion object {
        /** 单条缓存正文的长度上限，避免异常长回复占用数据库空间。 */
        private const val MAX_CACHE_CHARS = 200_000

        /** 中英混排文本的平均字符数与 Token 数比值，仅用于本地估算。 */
        private const val AVERAGE_CHARS_PER_TOKEN = 2
    }
}

/**
 * 从缓存条目恢复用量信息。
 *
 * 缓存条目只保存服务端上报的输入与输出 Token，缺失时按 0 处理。
 */
private object LlmCacheUsage {
    /** 构造可回放的用量对象。 */
    fun restore(promptTokens: Int, completionTokens: Int): LLMUsage? {
        if (promptTokens <= 0 && completionTokens <= 0) return null
        return LLMUsage(
            promptTokens = promptTokens,
            completionTokens = completionTokens,
            totalTokens = promptTokens + completionTokens,
        )
    }
}
