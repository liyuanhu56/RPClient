package me.kafuuneko.rpclient.libs.mvu

/**
 * MVU 变量框架的提示词构建工具。
 *
 * - 把当前变量清单拼成可注入 system prompt 的一段文本，并复用 [MvuStore.render] 的裁剪规则；
 * - 提供固定的英文规则说明，约束模型在回复末尾用 JSON Patch 更新变量；
 * - 不读取任何配置，调用方决定 header 文案、注入位置与字符预算。
 */
object MvuPrompt {
    /**
     * 构建注入提示词的变量段落。
     *
     * - header 为空或变量清单为空时返回空串，避免注入空段落浪费预算；
     * - header 自带占位符时按占位符替换，否则把清单追加到 header 之后；
     * - 结果字符数受 [maxChars] 限制，超出时追加英文裁剪标记。
     *
     * @param variablesJson 当前变量快照的 JSON 对象文本
     * @param header 变量段落标题或说明
     * @param maxChars 结果字符上限，不大于零表示不限制
     * @return 可直接拼进 system prompt 的文本
     */
    fun buildInjection(variablesJson: String, header: String, maxChars: Int = 6000): String {
        if (header.isBlank()) return ""
        if (MvuStore.listPaths(variablesJson).isEmpty()) return ""
        val template = if (header.contains(MVU_VARIABLES_PLACEHOLDER)) {
            header
        } else {
            header.trimEnd() + "\n" + MVU_VARIABLES_PLACEHOLDER
        }
        return MvuStore.render(variablesJson, template, maxChars)
    }

    /**
     * 返回固定的英文变量更新规则说明。
     *
     * 规则要求模型只在变量真的变化时，于回复末尾输出 UpdateVariable 包裹的 JSON Patch，
     * 便于直接拼进 system prompt 而无需在调用处硬编码文案。
     *
     * @return 规则说明文本
     */
    fun rulesText(): String = """
        ## Variable State

        The variable state provided with this conversation is the authoritative record of
        tracked values, such as affection, statistics, inventory, time and relationship status.
        Read it before writing and keep every value consistent with it.

        Only when at least one value changes, append a single update block at the very end of
        your reply:

        <UpdateVariable>
        <JSONPatch>
        [{"op": "replace", "path": "/affection", "value": 42}]
        </JSONPatch>
        </UpdateVariable>

        Rules:
        - Omit the block entirely when nothing changes; never send an empty patch.
        - The patch body is an RFC 6902 JSON Patch array, and every path is a JSON Pointer
          starting with "/" (a "/" inside a key is escaped as "~1").
        - Use "replace" to overwrite an existing value, "add" to create or overwrite a path,
          and "remove" to delete a path.
        - Numbers may also be adjusted with "increment", "decrement" or "multiply", whose
          value is a single number.
        - Never restate unchanged variables, never wrap the block in a code fence, and never
          explain the patch in the reply body.
    """.trimIndent()
}
