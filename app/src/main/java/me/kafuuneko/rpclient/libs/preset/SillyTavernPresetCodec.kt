package me.kafuuneko.rpclient.libs.preset

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.Locale
import kotlin.random.Random

/**
 * SillyTavern / 酒馆预设的容错解析器。
 *
 * 解析目标覆盖官方 Chat Completion 预设、中文整合包以及部分分支导出的变体结构：
 * - 顶层参数缺失时回退到 `settings` 子对象读取，兼容把采样参数整体嵌套导出的文件。
 * - `prompts`、`prompt_order`、`regex_scripts` 同样支持顶层与 `settings` 两种存放位置。
 * - agent-tavern-preset 分支把全部数据嵌套在 `preset` 子对象里，块使用 `id` 字段并逐块
 *   携带 `enabled` 开关，没有 `prompt_order` 排序表。
 * - 字段类型允许字符串形式的数字与布尔值，无法识别的值降级为 `null` 或默认值并记录警告。
 * - [parse] 使用 [Result] 包装，任何输入都不会向调用方抛出异常。
 *
 * 本类只做纯 Kotlin 数据转换，不依赖 Android、Room 或提示词系统，便于单独测试与复用。
 */
object SillyTavernPresetCodec {
    private const val SETTINGS_KEY = "settings"
    private const val PRESET_KEY = "preset"
    private const val CHAT_HISTORY_IDENTIFIER = "chathistory"
    private const val DEFAULT_DISPLAY_NAME = "SillyTavern Preset"
    private const val DEFAULT_CHARACTER_ID = "100000"

    private val mGson = Gson()

    /** `{{random:项,项,...}}` 宏；参数内不允许再嵌套花括号，避免误吞嵌套宏。 */
    private val RANDOM_MACRO_REGEX = Regex(
        pattern = """\{\{\s*random:([^{}]*)\}\}""",
        option = RegexOption.IGNORE_CASE,
    )

    /** 酒馆默认版式中参与主提示词拼接的块标识。 */
    private val MAIN_IDENTIFIERS = setOf("main", "nsfw")

    /** 历史后置指令（PHI）块的常见标识。 */
    private val PHI_IDENTIFIERS = setOf("post_history_instructions", "posthistoryinstructions", "phi")

    /** 已识别的内置块标识；比较前统一小写，避免大小写差异被误判为自定义块。 */
    private val KNOWN_IDENTIFIERS = setOf(
        "main",
        "nsfw",
        "jailbreak",
        "chatHistory",
        "worldInfoBefore",
        "worldInfoAfter",
        "charDescription",
        "charPersonality",
        "scenario",
        "personaDescription",
        "dialogueExamples",
        "enhanceDefinitions",
        "post_history_instructions",
    )
        .map { identifier -> identifier.lowercase(Locale.ROOT) }
        .toSet()

    /**
     * 解析 SillyTavern 预设 JSON。
     *
     * - 字段缺失、类型不符或局部结构异常都会降级处理，不会中断整体解析。
     * - 只有 JSON 语法错误或根节点不是对象时才返回 [Result.failure]。
     *
     * @param json 预设文件原文。
     * @return 成功时返回归一化后的预设模型，失败时返回带英文诊断信息的异常。
     */
    fun parse(json: String): Result<SillyTavernPreset> = runCatching {
        val root = parseRootObject(json)
        parseDocument(root, json).preset
    }

    /**
     * 按 `prompt_order` 返回启用且完成排序的提示词块。
     *
     * - 优先使用 `character_id` 为 100000 的排序表，缺失时退回第一份排序表。
     * - 排序表中标记为禁用的块不会出现在结果里，但块本身仍保留在 [SillyTavernPreset.prompts] 中。
     * - 未登记在排序表里的块按原文件顺序追加，避免自定义块或旧版预设块丢失。
     * - 标记块（`marker`）同样返回，由调用方决定如何处理正文占位。
     *
     * @param preset 已解析的预设。
     * @return 排序后的提示词块列表。
     */
    fun resolveOrderedPrompts(preset: SillyTavernPreset): List<SillyTavernPromptBlock> {
        val blocks = preset.prompts
        if (blocks.isEmpty()) return emptyList()
        val order = preset.promptOrder
            .firstOrNull { it.characterId == DEFAULT_CHARACTER_ID }
            ?.entries
            ?: preset.promptOrder.firstOrNull()?.entries
            // 无排序表的分支格式按块自身开关过滤，保持文件顺序输出。
            ?: return blocks.filter { it.enabled != false }
        if (order.isEmpty()) return blocks.filter { it.enabled != false }

        // 同一标识可能出现多个块，用队列按出现顺序消费，保持与酒馆一致的行为。
        val queues = LinkedHashMap<String, ArrayDeque<Int>>()
        blocks.forEachIndexed { index, block ->
            queues.getOrPut(block.identifier) { ArrayDeque() }.addLast(index)
        }

        // 按排序表逐项取块，禁用项直接跳过，已消费的下标不再参与补齐。
        val consumed = BooleanArray(blocks.size)
        val ordered = mutableListOf<SillyTavernPromptBlock>()
        for (entry in order) {
            if (!entry.enabled) continue
            val queue = queues[entry.identifier] ?: continue
            val index = queue.removeFirstOrNull() ?: continue
            consumed[index] = true
            ordered += blocks[index]
        }

        // 排序表之外的块保持原文件顺序追加，避免自定义块因为未登记而丢失。
        blocks.forEachIndexed { index, block ->
            if (!consumed[index]) ordered += block
        }
        return ordered
    }

    /**
     * 输出全部预设条目（含禁用项），供编辑页逐条展示与开关。
     *
     * 顺序与 [resolveOrderedPrompts] 一致：排序表优先，未登记的块按文件顺序补尾；
     * 启用状态优先取排序表条目，未登记的块取自身开关。
     */
    fun toPresetEntries(preset: SillyTavernPreset): List<StPresetEntry> {
        val blocks = preset.prompts
        if (blocks.isEmpty()) return emptyList()
        val order = preset.promptOrder
            .firstOrNull { it.characterId == DEFAULT_CHARACTER_ID }
            ?.entries
            ?: preset.promptOrder.firstOrNull()?.entries
        // 成对输出块下标与启用状态，禁用项同样占位以保持条目顺序稳定。
        val orderedIndexes = mutableListOf<Pair<Int, Boolean>>()
        if (order != null && order.isNotEmpty()) {
            val queues = LinkedHashMap<String, ArrayDeque<Int>>()
            blocks.forEachIndexed { index, block ->
                queues.getOrPut(block.identifier) { ArrayDeque() }.addLast(index)
            }
            val consumed = BooleanArray(blocks.size)
            for (entry in order) {
                val queue = queues[entry.identifier] ?: continue
                val index = queue.removeFirstOrNull() ?: continue
                consumed[index] = true
                orderedIndexes += index to entry.enabled
            }
            blocks.forEachIndexed { index, block ->
                if (!consumed[index]) orderedIndexes += index to (block.enabled != false)
            }
        } else {
            blocks.forEachIndexed { index, block ->
                orderedIndexes += index to (block.enabled != false)
            }
        }
        return orderedIndexes.mapIndexed { orderIndex, (index, enabled) ->
            val block = blocks[index]
            StPresetEntry(
                identifier = block.identifier,
                name = block.name,
                role = block.role,
                content = block.content,
                marker = block.marker,
                enabled = enabled,
                orderIndex = orderIndex,
            )
        }
    }

    /**
     * 条目开关变化后重算主提示词与历史后指令拼接。
     *
     * 分类规则与 [toPromptBindings] 一致：标记块只定位历史边界，`main`/`nsfw`
     * 恒入主提示词，PHI 标识恒入历史后指令，其余按历史边界前后归段。
     */
    fun recomputeBindings(entries: List<StPresetEntry>): PresetEntryBindings {
        val mainParts = mutableListOf<String>()
        val postHistoryParts = mutableListOf<String>()
        var chatHistorySeen = false
        for (entry in entries) {
            if (!entry.enabled || entry.marker) {
                if (entry.marker && entry.identifier.lowercase(Locale.ROOT) == CHAT_HISTORY_IDENTIFIER) {
                    chatHistorySeen = true
                }
                continue
            }
            val content = entry.content.takeIf { it.isNotBlank() } ?: continue
            val identifier = entry.identifier.lowercase(Locale.ROOT)
            when {
                isPostHistoryInstructions(identifier, entry.name) -> postHistoryParts += content
                identifier in MAIN_IDENTIFIERS -> mainParts += content
                chatHistorySeen -> postHistoryParts += content
                else -> mainParts += content
            }
        }
        return PresetEntryBindings(
            mainPrompt = freezeRandomMacros(mainParts.joinToString("\n\n")).takeIf { it.isNotBlank() },
            postHistoryInstructions = postHistoryParts.joinToString("\n\n").takeIf { it.isNotBlank() },
        )
    }

    /**
     * 冻结历史前正文中的 `{{random:...}}` 为一次随机取值。
     *
     * 主提示词位于前缀缓存区，每轮重摇会整段打碎缓存；酒馆客户端（如 cica）
     * 把历史前整段冻结，随机结果只在导入或开关变化时确定一次。
     * 历史后指令不在前缀区，随机宏保持每轮生效。
     */
    private fun freezeRandomMacros(text: String): String =
        RANDOM_MACRO_REGEX.replace(text) { match ->
            pickRandomOption(match.groupValues[1]) ?: match.value
        }

    /** 从 `{{random:项,项,...}}` 的参数里随机取一项；空列表返回 null 表示保留原文。 */
    private fun pickRandomOption(argument: String): String? {
        val options = argument.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        return if (options.isEmpty()) null else options[Random.nextInt(options.size)]
    }

    /**
     * 把预设整理为导入草稿，供 UI 采纳并由提示词系统映射到内部配置。
     *
     * 处理规则：
     * - 主提示词取 `main`、`nsfw` 等系统提示词块，按顺序以空行拼接。
     * - 越狱块与历史后置指令块按标识或名称识别，单独输出。
     * - 无法映射的内置类型或 UUID 自定义块进入 [PresetImportDraft.customBlocks]。
     * - 原始 JSON 会重新读取一次以恢复解析警告与世界书格式，预设对象本身仍以入参为准。
     *
     * @param preset 已解析的预设。
     * @return 包含提示词草稿、生成参数与警告的导入结果。
     */
    fun toPromptBindings(preset: SillyTavernPreset): PresetImportDraft {
        val root = runCatching { parseRootObject(preset.rawJson) }.getOrNull()
        val parsedDocument = root?.let { runCatching { parseDocument(it, preset.rawJson) }.getOrNull() }
        val warnings = parsedDocument?.warnings?.toMutableList() ?: mutableListOf()
        if (parsedDocument == null) {
            warnings += "Preset raw JSON could not be re-read; parse warnings are unavailable"
        }

        val ordered = resolveOrderedPrompts(preset)
        val mainParts = mutableListOf<String>()
        val postHistoryParts = mutableListOf<String>()
        val phiParts = mutableListOf<String>()
        val customBlocks = mutableListOf<SillyTavernPromptBlock>()
        var jailbreak: String? = null
        var chatHistorySeen = false

        // 以 Chat History 标记为界，把启用块按位置切成历史前主提示词与历史后指令两段，
        // 保证 setvar 等顺序宏在拼接结果中仍按原文件先后求值。
        for (block in ordered) {
            val identifier = block.identifier.lowercase(Locale.ROOT)
            // 标记块只用于定位历史边界，不产生正文。
            if (block.marker) {
                if (identifier == CHAT_HISTORY_IDENTIFIER) chatHistorySeen = true
                continue
            }
            val content = block.content.takeIf { it.isNotBlank() } ?: continue
            // 越狱块同时保留专用字段与位置拼接：部分分支预设把最早的变量设置块标识为 jailbreak。
            if (jailbreak == null && isJailbreak(identifier, block)) jailbreak = content
            when {
                isPostHistoryInstructions(identifier, block) -> phiParts += content
                // main 与 nsfw 是酒馆固定槽位，无论排在历史前后都归入主提示词。
                identifier in MAIN_IDENTIFIERS -> mainParts += content
                chatHistorySeen -> postHistoryParts += content
                else -> mainParts += content
            }

            // 无法映射为内置槽位的自定义块单独记录，便于诊断导入覆盖情况。
            if (identifier !in KNOWN_IDENTIFIERS) customBlocks += block
        }

        // 世界书格式位于预设顶层、settings 或 preset 内，只作为草稿参考，不改动原 JSON。
        val worldInfoFormat = root?.let {
            readNullableString(
                findInScopes(scopesOf(it), "wi_format", "worldInfoFormat", "wi"),
                "wi_format",
                warnings,
            )
        }
        if (mainParts.isEmpty() && phiParts.isEmpty() && postHistoryParts.isEmpty()) {
            warnings += "No prompt block was mapped to the main prompt or post-history instructions"
        }

        return PresetImportDraft(
            displayName = preset.name?.takeIf { it.isNotBlank() } ?: DEFAULT_DISPLAY_NAME,
            mainPrompt = freezeRandomMacros(mainParts.joinToString("\n\n")).takeIf { it.isNotBlank() },
            // 历史后内容按原顺序合并专用 PHI 块与按位置收集的块。
            postHistoryInstructions = (phiParts + postHistoryParts)
                .joinToString("\n\n")
                .takeIf { it.isNotBlank() },
            jailbreak = jailbreak,
            worldInfoFormat = worldInfoFormat,
            generation = preset.generation,
            customBlocks = customBlocks,
            entries = toPresetEntries(preset),
            regexScripts = preset.regexScripts,
            warnings = warnings,
        )
    }

    /** 解析根节点并校验必须是 JSON 对象。 */
    private fun parseRootObject(json: String): JsonObject {
        val root = JsonParser.parseString(json)
        require(root.isJsonObject) { "Preset JSON root must be an object" }
        return root.asJsonObject
    }

    /** 同时读取顶层、`settings`、`preset` 与 `preset.params` 作用域，保证各种导出结构都能命中字段。 */
    private fun scopesOf(root: JsonObject): List<JsonObject> {
        val settings = root.get(SETTINGS_KEY)?.takeIf { it.isJsonObject }?.asJsonObject
        val preset = root.get(PRESET_KEY)?.takeIf { it.isJsonObject }?.asJsonObject
        // agent-tavern-preset 把采样参数单独嵌套在 preset.params 内，需再下探一层。
        val presetParams = preset?.get("params")?.takeIf { it.isJsonObject }?.asJsonObject
        return listOfNotNull(root, settings, preset, presetParams)
    }

    /** 依次在多个作用域和候选键中查找第一个非空字段。 */
    private fun findInScopes(scopes: List<JsonObject>, vararg keys: String): JsonElement? {
        for (scope in scopes) {
            for (key in keys) {
                val element = scope.get(key)
                if (element != null && !element.isJsonNull) return element
            }
        }
        return null
    }

    /** 一次性把根节点转换为模型，同时收集全部解析警告。 */
    private fun parseDocument(root: JsonObject, rawJson: String): ParsedDocument {
        val warnings = mutableListOf<String>()
        // 顶层与 settings 同时参与查找，同名键以顶层优先。
        val scopes = scopesOf(root)
        if (root.has(SETTINGS_KEY) && scopes.size == 1) {
            warnings += "Field 'settings' is not an object"
        }
        val preset = SillyTavernPreset(
            name = readNullableString(
                findInScopes(scopes, "name", "preset_name", "presetName"),
                "name",
                warnings,
            ),
            generation = parseGeneration(scopes, warnings),
            prompts = parsePrompts(scopes, warnings),
            promptOrder = parsePromptOrder(scopes, warnings),
            regexScripts = parseRegexScripts(scopes, warnings),
            rawJson = rawJson,
        )
        return ParsedDocument(preset, warnings)
    }

    /** 解析采样参数，缺失字段保持 null，非法值记录警告后同样保持 null。 */
    private fun parseGeneration(
        scopes: List<JsonObject>,
        warnings: MutableList<String>,
    ): SillyTavernGenerationSettings = SillyTavernGenerationSettings(
        // 采样参数统一按酒馆字段名读取，字符串数字由读取器归一化。
        temperature = readFloat(findInScopes(scopes, "temperature"), "temperature", warnings),
        topP = readFloat(findInScopes(scopes, "top_p", "topP"), "top_p", warnings),
        topK = readInt(findInScopes(scopes, "top_k", "topK"), "top_k", warnings),
        repetitionPenalty = readFloat(
            findInScopes(scopes, "repetition_penalty"),
            "repetition_penalty",
            warnings,
        ),
        frequencyPenalty = readFloat(
            findInScopes(scopes, "frequency_penalty"),
            "frequency_penalty",
            warnings,
        ),
        presencePenalty = readFloat(
            findInScopes(scopes, "presence_penalty"),
            "presence_penalty",
            warnings,
        ),
        // 令牌预算兼容多种常见命名，maxTokens 与 maxContext 是 agent-tavern-preset 的驼峰简写。
        maxTokens = readInt(
            findInScopes(scopes, "openai_max_tokens", "max_tokens", "maxTokens"),
            "openai_max_tokens",
            warnings,
        ),
        maxContext = readInt(
            findInScopes(scopes, "openai_max_context", "max_context", "maxContext"),
            "openai_max_context",
            warnings,
        ),
        minP = readFloat(findInScopes(scopes, "min_p", "minP"), "min_p", warnings),
        // 开关类参数用可空读取，缺失表示预设未配置，不能被默认值覆盖。
        wrapInQuotes = readOptionalBoolean(
            findInScopes(scopes, "wrap_in_quotes"),
            "wrap_in_quotes",
            warnings,
        ),
        stream = readOptionalBoolean(
            findInScopes(scopes, "stream", "stream_openai"),
            "stream",
            warnings,
        ),
    )

    /** 解析提示词块数组，单项结构异常只跳过该项并记录警告。 */
    private fun parsePrompts(
        scopes: List<JsonObject>,
        warnings: MutableList<String>,
    ): List<SillyTavernPromptBlock> {
        val element = findInScopes(scopes, "prompts") ?: run {
            warnings += "Preset has no 'prompts' array"
            return emptyList()
        }
        if (!element.isJsonArray) {
            warnings += "Field 'prompts' is not an array"
            return emptyList()
        }
        val blocks = mutableListOf<SillyTavernPromptBlock>()
        // 逐项解析，单项结构异常只丢弃该项，不影响其余提示词块。
        element.asJsonArray.forEachIndexed { index, item ->
            if (!item.isJsonObject) {
                warnings += "prompts[$index] is not an object"
                return@forEachIndexed
            }
            blocks += parsePromptBlock(item.asJsonObject, index, warnings)
        }
        return blocks
    }

    /** 解析单个提示词块，名称缺失时用标识兜底，保证模型字段始终非空。 */
    private fun parsePromptBlock(
        block: JsonObject,
        index: Int,
        warnings: MutableList<String>,
    ): SillyTavernPromptBlock {
        val name = readString(block.get("name"), "", "prompts[$index].name", warnings)
        // 官方字段名为 identifier，agent-tavern-preset 分支使用 id，两者互相兜底。
        val identifier = readString(
            block.get("identifier") ?: block.get("id"),
            name,
            "prompts[$index].identifier",
            warnings,
        )
        if (identifier.isBlank()) {
            warnings += "prompts[$index] has no identifier"
        }
        return SillyTavernPromptBlock(
            // 标识与名称允许互相兜底，保证后续排序和展示都有可用文本。
            identifier = identifier,
            name = name.ifBlank { identifier },
            role = readString(block.get("role"), "system", "prompts[$index].role", warnings),
            content = readString(block.get("content"), "", "prompts[$index].content", warnings),
            // 角色与开关缺失时按酒馆默认语义处理：系统角色、非标记、不禁止覆盖。
            systemPrompt = readBoolean(
                block.get("system_prompt"),
                false,
                "prompts[$index].system_prompt",
                warnings,
            ),
            marker = readBoolean(block.get("marker"), false, "prompts[$index].marker", warnings),
            // 深度注入相关字段允许缺失，只有实际使用深度注入时才需要。
            injectionPosition = readInt(
                block.get("injection_position"),
                "prompts[$index].injection_position",
                warnings,
            ),
            injectionDepth = readInt(
                block.get("injection_depth"),
                "prompts[$index].injection_depth",
                warnings,
            ),
            injectionOrder = readInt(
                block.get("injection_order"),
                "prompts[$index].injection_order",
                warnings,
            ),
            forbidOverrides = readBoolean(
                block.get("forbid_overrides"),
                false,
                "prompts[$index].forbid_overrides",
                warnings,
            ),
            // 分支格式在块内自带启用开关；官方预设没有该字段，保持 null 交给排序表决定。
            enabled = readOptionalBoolean(
                block.get("enabled"),
                "prompts[$index].enabled",
                warnings,
            ),
        )
    }

    /** 解析 Prompt Manager 排序表，保留 character_id 与条目的启用状态。 */
    private fun parsePromptOrder(
        scopes: List<JsonObject>,
        warnings: MutableList<String>,
    ): List<SillyTavernPromptOrder> {
        val element = findInScopes(scopes, "prompt_order", "promptOrder") ?: run {
            warnings += "Preset has no 'prompt_order' array"
            return emptyList()
        }
        if (!element.isJsonArray) {
            warnings += "Field 'prompt_order' is not an array"
            return emptyList()
        }
        val orders = mutableListOf<SillyTavernPromptOrder>()
        // 一个预设可能包含多份角色版式，全部保留，由调用方挑选。
        element.asJsonArray.forEachIndexed { index, item ->
            if (!item.isJsonObject) {
                warnings += "prompt_order[$index] is not an object"
                return@forEachIndexed
            }
            orders += parsePromptOrderItem(item.asJsonObject, index, warnings)
        }
        return orders
    }

    /** 解析单份排序表，`order` 缺失时仍保留角色标识以提示调用方。 */
    private fun parsePromptOrderItem(
        item: JsonObject,
        index: Int,
        warnings: MutableList<String>,
    ): SillyTavernPromptOrder {
        val characterId = readString(
            item.get("character_id"),
            "",
            "prompt_order[$index].character_id",
            warnings,
        )
        val orderElement = item.get("order")
        if (orderElement == null || !orderElement.isJsonArray) {
            warnings += "prompt_order[$index].order is not an array"
            return SillyTavernPromptOrder(characterId, emptyList())
        }
        val entries = orderElement.asJsonArray.mapIndexedNotNull { entryIndex, entry ->
            if (!entry.isJsonObject) {
                warnings += "prompt_order[$index].order[$entryIndex] is not an object"
                return@mapIndexedNotNull null
            }
            val entryObject = entry.asJsonObject
            val identifier = readString(
                entryObject.get("identifier"),
                "",
                "prompt_order[$index].order[$entryIndex].identifier",
                warnings,
            )
            if (identifier.isBlank()) {
                warnings += "prompt_order[$index].order[$entryIndex] has no identifier"
                return@mapIndexedNotNull null
            }
            SillyTavernPromptOrderEntry(
                identifier = identifier,
                enabled = readBoolean(
                    entryObject.get("enabled"),
                    true,
                    "prompt_order[$index].order[$entryIndex].enabled",
                    warnings,
                ),
            )
        }
        return SillyTavernPromptOrder(characterId, entries)
    }

    /** 解析预设附带的 Regex 脚本，对象形态保留原始 JSON 文本交给正则模块处理。 */
    private fun parseRegexScripts(
        scopes: List<JsonObject>,
        warnings: MutableList<String>,
    ): List<String> {
        val element = findInScopes(scopes, "regex_scripts", "regexScripts") ?: return emptyList()
        if (!element.isJsonArray) {
            warnings += "Field 'regex_scripts' is not an array"
            return emptyList()
        }
        return element.asJsonArray.mapNotNull { script ->
            when {
                script.isJsonNull -> null
                script.isJsonPrimitive && script.asJsonPrimitive.isString -> script.asString
                else -> mGson.toJson(script)
            }
        }
    }

    /** 判断块是否为越狱提示词，标识与名称都参与匹配。 */
    private fun isJailbreak(identifier: String, block: SillyTavernPromptBlock): Boolean =
        identifier == "jailbreak" || block.name.contains("jailbreak", ignoreCase = true)

    /** 判断块是否为历史后置指令，兼容 PHI 缩写与中文整合包的英文块名。 */
    private fun isPostHistoryInstructions(
        identifier: String,
        block: SillyTavernPromptBlock,
    ): Boolean = isPostHistoryInstructions(identifier, block.name)

    /** 名称重载供条目快照复用；条目只携带名称，没有完整块对象。 */
    private fun isPostHistoryInstructions(
        identifier: String,
        name: String,
    ): Boolean =
        identifier in PHI_IDENTIFIERS ||
            name.contains("post history", ignoreCase = true) ||
            name.contains("post-history", ignoreCase = true)

    /** 读取可空字符串，缺失、空白或类型不符时返回 null。 */
    private fun readNullableString(
        element: JsonElement?,
        label: String,
        warnings: MutableList<String>,
    ): String? = readString(element, "", label, warnings).takeIf { it.isNotBlank() }

    /** 读取字符串，数字与布尔值按原文转换，其他类型记录警告后使用默认值。 */
    private fun readString(
        element: JsonElement?,
        fallback: String,
        label: String,
        warnings: MutableList<String>,
    ): String {
        val primitive = element?.takeIf { !it.isJsonNull } ?: return fallback
        if (!primitive.isJsonPrimitive) {
            warnings += "Field '$label' is not a string"
            return fallback
        }
        val jsonPrimitive = primitive.asJsonPrimitive
        return when {
            jsonPrimitive.isString || jsonPrimitive.isNumber || jsonPrimitive.isBoolean ->
                jsonPrimitive.asString

            else -> {
                warnings += "Field '$label' is not a string"
                fallback
            }
        }
    }

    /** 读取可空单精度数字，字符串数字同样接受。 */
    private fun readFloat(
        element: JsonElement?,
        label: String,
        warnings: MutableList<String>,
    ): Float? {
        val primitive = element?.takeIf { !it.isJsonNull } ?: return null
        if (!primitive.isJsonPrimitive) {
            warnings += "Field '$label' is not a number"
            return null
        }
        val jsonPrimitive = primitive.asJsonPrimitive
        return when {
            jsonPrimitive.isNumber -> jsonPrimitive.asFloat
            jsonPrimitive.isString -> jsonPrimitive.asString.trim().toFloatOrNull() ?: run {
                warnings += "Field '$label' is not a valid number"
                null
            }

            else -> {
                warnings += "Field '$label' is not a number"
                null
            }
        }
    }

    /** 读取可空整数，字符串整数与带小数点的数值都尽量归一化。 */
    private fun readInt(
        element: JsonElement?,
        label: String,
        warnings: MutableList<String>,
    ): Int? {
        val primitive = element?.takeIf { !it.isJsonNull } ?: return null
        if (!primitive.isJsonPrimitive) {
            warnings += "Field '$label' is not a number"
            return null
        }
        val jsonPrimitive = primitive.asJsonPrimitive
        return when {
            jsonPrimitive.isNumber -> jsonPrimitive.asInt
            jsonPrimitive.isString -> jsonPrimitive.asString.trim().toIntOrNull() ?: run {
                warnings += "Field '$label' is not a valid integer"
                null
            }

            else -> {
                warnings += "Field '$label' is not a number"
                null
            }
        }
    }

    /** 读取布尔值，字符串形式的 true/false 与 0/1 也接受。 */
    private fun readBoolean(
        element: JsonElement?,
        fallback: Boolean,
        label: String,
        warnings: MutableList<String>,
    ): Boolean {
        val primitive = element?.takeIf { !it.isJsonNull } ?: return fallback
        if (!primitive.isJsonPrimitive) {
            warnings += "Field '$label' is not a boolean"
            return fallback
        }
        val jsonPrimitive = primitive.asJsonPrimitive
        return when {
            jsonPrimitive.isBoolean -> jsonPrimitive.asBoolean
            jsonPrimitive.isString -> parseBooleanText(jsonPrimitive.asString)
                ?: run {
                    warnings += "Field '$label' is not a boolean"
                    fallback
                }

            jsonPrimitive.isNumber -> jsonPrimitive.asInt != 0
            else -> {
                warnings += "Field '$label' is not a boolean"
                fallback
            }
        }
    }

    /** 读取可空布尔值，字段缺失时保持 null 以区分“未配置”和“显式关闭”。 */
    private fun readOptionalBoolean(
        element: JsonElement?,
        label: String,
        warnings: MutableList<String>,
    ): Boolean? {
        if (element == null || element.isJsonNull) return null
        if (!element.isJsonPrimitive) {
            warnings += "Field '$label' is not a boolean"
            return null
        }
        val jsonPrimitive = element.asJsonPrimitive
        return when {
            jsonPrimitive.isBoolean -> jsonPrimitive.asBoolean
            jsonPrimitive.isString -> parseBooleanText(jsonPrimitive.asString)
                ?: run {
                    warnings += "Field '$label' is not a boolean"
                    null
                }

            jsonPrimitive.isNumber -> jsonPrimitive.asInt != 0
            else -> {
                warnings += "Field '$label' is not a boolean"
                null
            }
        }
    }

    /** 把各种常见布尔写法归一化，兼容中文整合包导出的字符串开关。 */
    private fun parseBooleanText(text: String): Boolean? =
        when (text.trim().lowercase(Locale.ROOT)) {
            "true", "1", "yes", "on" -> true
            "false", "0", "no", "off" -> false
            else -> null
        }
}

/** 解析结果与解析警告的内部载体，不对包外暴露。 */
private data class ParsedDocument(
    val preset: SillyTavernPreset,
    val warnings: List<String>,
)
