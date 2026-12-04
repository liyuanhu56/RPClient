package me.kafuuneko.rpclient.libs.preset

/**
 * SillyTavern 预设中的采样与上下文参数快照。
 *
 * 字段与酒馆预设 JSON 的顶层参数一一对应，解析时允许参数位于 `settings` 子对象中。
 * 缺失或无法解析的字段保持 `null`，交由调用方决定回退值，避免用默认值覆盖用户的模型配置。
 *
 * - [maxTokens] 对应 `openai_max_tokens`，表示单次回复上限。
 * - [maxContext] 对应 `openai_max_context`，表示上下文窗口上限。
 * - [wrapInQuotes] 对应 `wrap_in_quotes`，表示是否把消息包进引号。
 * - [stream] 对应 `stream` 或 `stream_openai`，表示是否流式输出。
 */
data class SillyTavernGenerationSettings(
    val temperature: Float? = null,
    val topP: Float? = null,
    val topK: Int? = null,
    val repetitionPenalty: Float? = null,
    val frequencyPenalty: Float? = null,
    val presencePenalty: Float? = null,
    val maxTokens: Int? = null,
    val maxContext: Int? = null,
    val minP: Float? = null,
    val wrapInQuotes: Boolean? = null,
    val stream: Boolean? = null,
)

/**
 * 预设中的一个提示词块（Prompt Manager 条目）。
 *
 * - [identifier] 是块在 `prompt_order` 中引用的稳定标识，自定义块通常是 UUID。
 * - [systemPrompt] 表示该块按系统提示词处理；[marker] 表示块只是占位标记，正文由其他系统注入。
 * - [injectionPosition]、[injectionDepth]、[injectionOrder] 描述相对聊天历史的注入位置，仅在深度注入时有效。
 * - [forbidOverrides] 表示该块禁止被角色卡或用户设置覆盖。
 */
data class SillyTavernPromptBlock(
    val identifier: String,
    val name: String,
    val role: String,
    val content: String,
    val systemPrompt: Boolean,
    val marker: Boolean,
    val injectionPosition: Int?,
    val injectionDepth: Int?,
    val injectionOrder: Int?,
    val forbidOverrides: Boolean,
    /**
     * 块自身携带的启用开关；官方酒馆预设为 null，由 `prompt_order` 控制启用。
     * agent-tavern-preset 等分支格式没有排序表，逐块记录启用状态。
     */
    val enabled: Boolean? = null,
)

/**
 * 一份 Prompt Manager 的排序表，对应预设 `prompt_order` 数组中的一个元素。
 *
 * 酒馆按 `character_id` 区分不同角色版式（默认版式固定为 100000），本库保留原始标识，
 * 由调用方决定使用哪一份排序表。
 */
data class SillyTavernPromptOrder(
    val characterId: String,
    val entries: List<SillyTavernPromptOrderEntry>,
)

/**
 * 排序表中的单个条目，只承载“哪个块、是否启用”，块正文仍由 [SillyTavernPromptBlock] 提供。
 */
data class SillyTavernPromptOrderEntry(
    val identifier: String,
    val enabled: Boolean,
)

/**
 * 解析后的 SillyTavern 预设。
 *
 * - [name] 仅在导出文件自带名称时存在，酒馆原生预设通常没有该字段。
 * - [generation] 为顶层或 `settings` 中的采样参数。
 * - [prompts] 与 [promptOrder] 已完成类型归一化，便于后续构建提示词顺序。
 * - [regexScripts] 保存预设附带的 Regex 脚本原始 JSON 文本，供正则导入流程自行解析。
 * - [rawJson] 保留原始 JSON，便于无损回写或读取本模型未覆盖的字段。
 */
data class SillyTavernPreset(
    val name: String?,
    val generation: SillyTavernGenerationSettings,
    val prompts: List<SillyTavernPromptBlock>,
    val promptOrder: List<SillyTavernPromptOrder>,
    val regexScripts: List<String> = emptyList(),
    val rawJson: String,
)

/**
 * 从预设整理出的导入草稿，供 UI 与提示词系统映射到应用内部配置。
 *
 * - [displayName] 始终非空，预设缺少名称时使用可读的兜底文案。
 * - [mainPrompt] 由主提示词与相邻系统提示词块按顺序拼接，块之间保留一个空行。
 * - [postHistoryInstructions] 对应历史后置指令（PHI）块。
 * - [jailbreak] 对应越狱提示词块。
 * - [worldInfoFormat] 对应 `wi_format`，用于世界书条目的包装格式。
 * - [customBlocks] 保存无法映射到内置类型的自定义块，调用方可原样展示或继续导入。
 * - [warnings] 记录解析期间被忽略或降级的字段，不包含任何异常抛出。
 */
data class PresetImportDraft(
    val displayName: String,
    val mainPrompt: String?,
    val postHistoryInstructions: String?,
    val jailbreak: String?,
    val worldInfoFormat: String?,
    val generation: SillyTavernGenerationSettings,
    val customBlocks: List<SillyTavernPromptBlock>,
    /** 预设条目快照，保存后供编辑页逐条开关并重算拼接结果。 */
    val entries: List<StPresetEntry> = emptyList(),
    /** 预设附带的 Regex 脚本原始 JSON 列表，交给正则模块按酒馆字段解析。 */
    val regexScripts: List<String> = emptyList(),
    val warnings: List<String>,
)

/**
 * 预设条目的可持久化快照，对应酒馆 prompt 列表的一行。
 *
 * - [identifier] 与 [name] 来自预设块；[marker] 条目只用于定位历史边界。
 * - [enabled] 优先取 `prompt_order` 排序表的开关，未登记的块取自身开关。
 * - [orderIndex] 是条目在最终顺序中的下标，开关重算与编辑展示共用。
 */
data class StPresetEntry(
    val identifier: String,
    val name: String,
    val role: String,
    val content: String,
    val marker: Boolean,
    val enabled: Boolean,
    val orderIndex: Int,
)

/**
 * 条目开关变化后重算出的拼接结果，字段语义与 [PresetImportDraft] 一致。
 */
data class PresetEntryBindings(
    val mainPrompt: String?,
    val postHistoryInstructions: String?,
)
