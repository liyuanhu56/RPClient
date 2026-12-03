package me.kafuuneko.rpclient.libs.cache

import java.security.MessageDigest
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMMessage
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderConfig

/**
 * 提示词指纹工具。
 *
 * 指纹只覆盖影响模型输出的字段，不包含 API Key、请求时间或路由随机量，
 * 因此同一段对话在配置不变时会得到稳定值。
 */
object PromptFingerprint {
    /** 连接多段正文的分隔符，避免拼接产生歧义。 */
    private const val FIELD_SEPARATOR = "\u0001"

    /** 计算一次完整生成请求的内容指纹。 */
    fun of(request: LLMGenerationRequest, provider: LLMProviderConfig): String {
        val builder = StringBuilder()
        builder.append("model=").append(request.model ?: provider.model).append(FIELD_SEPARATOR)
        builder.append("system=").append(provider.systemPrompt).append(FIELD_SEPARATOR)
        val options = request.options
        builder.append("temperature=").append(options.temperature).append(FIELD_SEPARATOR)
        builder.append("topP=").append(options.topP).append(FIELD_SEPARATOR)
        builder.append("maxTokens=").append(options.maxTokens).append(FIELD_SEPARATOR)
        builder.append("stop=").append(options.stop.joinToString(FIELD_SEPARATOR))
        builder.append(FIELD_SEPARATOR)
        request.messages.forEach { message ->
            appendMessage(builder, message)
        }
        return sha256(builder.toString())
    }

    /**
     * 计算稳定提示词前缀指纹。
     *
     * 前缀只取请求开头连续的 system 消息；聊天历史一旦变化不会影响该值，
     * 因此可以用于统计多轮对话中真正被复用的静态上下文。
     */
    fun stablePrefix(request: LLMGenerationRequest): String {
        val messages = request.messages
        val prefix = messages.takeWhile { message -> message.role == LLMMessageRole.System }
        if (prefix.isEmpty()) return sha256("")
        val builder = StringBuilder()
        prefix.forEach { message ->
            builder.append(message.content).append(FIELD_SEPARATOR)
        }
        return sha256(builder.toString())
    }

    /** 计算前缀正文的字符长度，作为 Token 估算输入。 */
    fun prefixChars(request: LLMGenerationRequest): Int {
        return request.messages
            .takeWhile { message -> message.role == LLMMessageRole.System }
            .sumOf { message -> message.content.length }
    }

    /** 使用 SHA-256 生成十六进制摘要。 */
    fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val builder = StringBuilder(digest.size * 2)
        digest.forEach { byte ->
            builder.append(HEX_DIGITS[(byte.toInt() shr 4) and 0x0F])
            builder.append(HEX_DIGITS[byte.toInt() and 0x0F])
        }
        return builder.toString()
    }

    /** 按角色、正文与多模态块顺序写入一条消息。 */
    private fun appendMessage(builder: StringBuilder, message: LLMMessage) {
        builder.append(message.role.name).append('=').append(message.content)
        message.blocks.forEach { block ->
            builder.append(FIELD_SEPARATOR).append(block.toString())
        }
        builder.append(FIELD_SEPARATOR)
    }

    /** 十六进制字符表，避免每次使用格式化函数分配字符串。 */
    private val HEX_DIGITS = "0123456789abcdef".toCharArray()
}
