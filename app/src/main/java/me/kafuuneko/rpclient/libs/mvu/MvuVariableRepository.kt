package me.kafuuneko.rpclient.libs.mvu

import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.ChatVariableState

/**
 * MVU 会话变量仓库。
 *
 * - 负责变量快照的读取与保存，变量 JSON 以会话为粒度持久化。
 * - 负责首次进入会话时从世界书 `[InitVar]` 条目初始化变量。
 * - 负责把变量清单与更新规则渲染为可注入提示词的段落。
 */
class MvuVariableRepository(
    private val mAppDatabase: AppDatabase
) {
    /** 变量表访问入口，仅在仓库内暴露。 */
    private val mDao = mAppDatabase.getChatVariableDao()

    /**
     * 读取会话变量 JSON。
     *
     * @param sessionId 会话 ID
     * @return 变量 JSON 文本；尚未初始化时返回空对象
     */
    suspend fun getVariablesJson(sessionId: Long): String {
        return mDao.find(sessionId)?.variablesJson?.takeIf { json -> json.isNotBlank() } ?: "{}"
    }

    /**
     * 保存会话变量快照。
     *
     * @param sessionId 会话 ID
     * @param variablesJson 变量 JSON 文本
     */
    suspend fun saveVariables(sessionId: Long, variablesJson: String) {
        mDao.upsert(
            ChatVariableState(
                sessionId = sessionId,
                variablesJson = variablesJson,
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    /**
     * 在变量尚未初始化时，使用 `[InitVar]` 文本建立初始变量。
     *
     * @param sessionId 会话 ID
     * @param initSources 世界书中 `[InitVar]` 条目的正文列表
     * @return 是否执行了初始化
     */
    suspend fun initializeIfNeeded(sessionId: Long, initSources: List<String>): Boolean {
        if (initSources.isEmpty()) return false
        val existing = mDao.find(sessionId)
        if (existing != null && existing.variablesJson.trim() !in setOf("", "{}", "null")) return false
        val initVariables = initSources.flatMap { text -> MvuParser.parseInitVariables(text) }
        if (initVariables.isEmpty()) return false
        saveVariables(sessionId, MvuStore.initialize(initVariables))
        return true
    }

    /**
     * 应用 AI 回复中的变量更新。
     *
     * @param sessionId 会话 ID
     * @param updates 解析出的变量更新
     * @return 更新后的变量 JSON
     */
    suspend fun applyUpdates(sessionId: Long, updates: List<MvuUpdate>): String {
        val current = getVariablesJson(sessionId)
        val next = MvuStore.apply(current, updates)
        if (next != current) saveVariables(sessionId, next)
        return next
    }

    /**
     * 构建注入提示词的变量段落。
     *
     * 变量为空时返回空串，避免给模型注入无意义内容；否则追加固定更新规则，
     * 让模型在回复末尾按 MVU 约定输出 `<UpdateVariable>` 块。
     *
     * @param sessionId 会话 ID
     * @param maxChars 变量清单的最大字符数
     * @return 可直接插入 Prompt 的段落
     */
    suspend fun buildPromptBlock(sessionId: Long, maxChars: Int = MAX_BLOCK_CHARS): String {
        val json = getVariablesJson(sessionId)
        if (MvuStore.listPaths(json).isEmpty()) return ""
        val injection = MvuPrompt.buildInjection(
            variablesJson = json,
            header = VARIABLE_HEADER,
            maxChars = maxChars,
        )
        if (injection.isBlank()) return ""
        return injection + "\n\n" + MvuPrompt.rulesText()
    }

    /**
     * 读取会话变量的可读清单，供变量面板展示。
     *
     * @param sessionId 会话 ID
     * @return 叶子路径列表
     */
    suspend fun listVariables(sessionId: Long): List<String> {
        return MvuStore.listPaths(getVariablesJson(sessionId))
    }

    companion object {
        /** 变量段落的最大字符数，避免占满上下文预算。 */
        private const val MAX_BLOCK_CHARS = 4_000

        /** 变量清单的固定中文标题，模型可见。 */
        private const val VARIABLE_HEADER = "当前剧情变量（MVU）"
    }
}
