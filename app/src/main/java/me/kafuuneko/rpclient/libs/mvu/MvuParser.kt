package me.kafuuneko.rpclient.libs.mvu

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive

/**
 * 把 JSON Pointer 片段中的 "~" 与 "/" 转义为 "~0" 与 "~1"，保证路径可无歧义还原。
 *
 * @param segment 原始键名或数组下标
 * @return 转义后的路径片段
 */
internal fun escapeJsonPointerSegment(segment: String): String =
    segment.replace("~", "~0").replace("/", "~1")

/**
 * 还原 JSON Pointer 片段中的 "~0" 与 "~1" 转义。
 *
 * @param segment 已转义的路径片段
 * @return 原始键名或数组下标
 */
internal fun decodeJsonPointerSegment(segment: String): String =
    segment.replace("~1", "/").replace("~0", "~")

/**
 * MVU 变量框架的消息解析器。
 *
 * - 负责把 AI 回复里的变量更新块、JSON Patch、YAML 简写拆成结构化指令；
 * - 负责解析角色卡与预设中的 initvar / new_variable 初始变量；
 * - 只做文本到模型对象的转换，不读写数据库、不构建提示词；
 * - 全部入口容错，无法识别的内容记录到 errors 而不抛异常，避免脏输出打断聊天主流程。
 */
object MvuParser {
    /** 变量更新块，内部可能包含 Analysis、JSONPatch、initvar 与 YAML 简写。 */
    private val UPDATE_VARIABLE_REGEX = Regex(
        pattern = "<updatevariable\\b[^>]*>(.*?)</updatevariable\\s*>",
        options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    /** 初始化变量块，等价于 initvar 的另一种写法。 */
    private val NEW_VARIABLE_REGEX = Regex(
        pattern = "<new_variable\\b[^>]*>(.*?)</new_variable\\s*>",
        options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    /** 初始化变量块，角色卡与预设里的常见写法。 */
    private val INIT_VARIABLE_REGEX = Regex(
        pattern = "<initvar\\b[^>]*>(.*?)</initvar\\s*>",
        options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    /** 仅用于说明推理过程的块，解析补丁前先剔除。 */
    private val ANALYSIS_REGEX = Regex(
        pattern = "<analysis\\b[^>]*>.*?</analysis\\s*>",
        options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    /** 起始标签统计，用于识别未闭合的变量块。 */
    private val OPEN_UPDATE_TAG_REGEX = Regex(
        pattern = "<updatevariable\\b",
        option = RegexOption.IGNORE_CASE
    )

    /**
     * 思考块，聊天兼容合并格式：以 <think> 开头，贪婪匹配到消息里最后一个行首收尾标签；
     * 找不到闭合时兜底匹配到消息结尾。思考里出现的变量标签只是模型在推演输出结构，
     * 不是真实更新，不能参与解析，更不能据此把正文当成"未闭合块"整段切除。
     * `AINS` 为历史合并格式的兼容备选。
     */
    private val THINKING_BLOCK_REGEX = Regex(
        pattern = "<think>[\\s\\S]*\\n</think>|<think>[\\s\\S]*\\z|AINS\\n[\\s\\S]*\\n\\}|AINS\\n[\\s\\S]*\\z",
        options = setOf(RegexOption.IGNORE_CASE)
    )

    /** 显式包裹 JSON Patch 的标签。 */
    private val JSON_PATCH_REGEX = Regex(
        pattern = "<jsonpatch\\b[^>]*>(.*?)</jsonpatch\\s*>",
        options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    /** 围栏代码块，语言标记可能为空。 */
    private val FENCE_REGEX = Regex(
        pattern = "```([A-Za-z0-9_+-]*)[^\\n]*\\n(.*?)```",
        option = RegexOption.DOT_MATCHES_ALL
    )

    /** 思考区掩码字符，替换后正则不会再匹配到思考内的任何标签。 */
    private const val THINKING_MASK_CHAR = '\u0000'

    /** 孤儿 JSONPatch 块后面紧跟的 UpdateVariable 收尾标签，随孤儿块一并移除。 */
    private val TRAILING_ORPHAN_CLOSE_REGEX = Regex(
        pattern = "\\s*</updatevariable\\s*>",
        option = RegexOption.IGNORE_CASE
    )

    /** 整数与浮点字面量，用于把 YAML 标量还原成 JSON 数字。 */
    private val INTEGER_REGEX = Regex("-?\\d+")
    private val DECIMAL_REGEX = Regex("-?\\d+\\.\\d+([eE][+-]?\\d+)?")

    /** 空白行压缩，变量块被移走后避免正文出现大段空行。 */
    private val BLANK_BODY_REGEX = Regex("(?m)^[ \\t]+$")
    private val BLANK_RUN_REGEX = Regex("\\n{3,}")

    /**
     * 解析一条 AI 回复中的全部变量更新内容。
     *
     * 处理顺序与规则：
     * - 先整体抽取 UpdateVariable 块，块内按 initvar、new_variable、Analysis、JSONPatch 顺序解析；
     * - 再消费正文中独立的 new_variable / initvar 块，其内容按 YAML 子集解析成初始变量；
     * - 最后识别围栏代码块，只有确认是变量块或补丁块时才从正文移除，普通代码块原样保留；
     * - 未闭合的 UpdateVariable 标签记录原因，并从正文切除到消息结尾，避免回显原始 JSON；
     * - 思考块（think 合并块，兼容历史 AINS 写法）先整体掩码再扫描：思考里的变量标签视为排练草稿，
     *   原样保留在思考文本中，不参与解析、不移除，也不会与正文的收尾标签跨块配对；
     * - 正文里漏写开标签的孤儿 JSONPatch 块按补丁消费并连同收尾标签一并移除；
     * - cleanedText 在未消费任何块时与原文完全一致，避免影响聊天渲染。
     *
     * @param message AI 回复原文
     * @return 更新指令、初始变量、错误说明与清理后的正文
     */
    fun parseAssistantMessage(message: String): MvuParseResult {
        val updates = mutableListOf<MvuUpdate>()
        val initVariables = mutableListOf<MvuInitVariable>()
        val errors = mutableListOf<String>()
        // 思考区先用等长掩码屏蔽再扫描：思考里的变量标签只是排练草稿，
        // 既不解析也不移除，正文侧的块扫描也不会与思考内容跨块配对
        val thinkingMatch = THINKING_BLOCK_REGEX.find(message)
        val masked = if (thinkingMatch != null) {
            val chars = message.toCharArray()
            for (index in thinkingMatch.range) chars[index] = THINKING_MASK_CHAR
            chars.concatToString()
        } else {
            message
        }
        // 待移除区间：统一按原文坐标收集，再从后往前切除，避免前序删除使后序区间失效
        var removals = mutableListOf<IntRange>()
        fun covered(start: Int, end: Int): Boolean =
            removals.any { range -> range.first <= start && end <= range.last }

        // UpdateVariable 块（掩码后只可能命中正文侧的真实块）
        UPDATE_VARIABLE_REGEX.findAll(masked).forEach { match ->
            removals += match.range
            collectFromUpdateBlock(match.groupValues[1], updates, initVariables, errors)
        }

        // 孤儿 JSONPatch 块（模型漏写 UpdateVariable 开标签时），
        // 连同紧随的收尾标签一并按补丁消费，避免原始 JSON 留在正文里
        JSON_PATCH_REGEX.findAll(masked)
            .filter { match -> !covered(match.range.first, match.range.last) && looksLikePatchJson(match.groupValues[1]) }
            .forEach { match ->
                val tail = TRAILING_ORPHAN_CLOSE_REGEX.find(message, match.range.last + 1)
                removals += if (tail != null && message.subSequence(match.range.last + 1, tail.range.first).isBlank()) {
                    match.range.first..tail.range.last
                } else {
                    match.range
                }
                consumePatchText(match.groupValues[1], updates, errors)
            }

        // new_variable 与 initvar 属于初始化内容，不作为聊天正文展示
        listOf(NEW_VARIABLE_REGEX, INIT_VARIABLE_REGEX).forEach { regex ->
            regex.findAll(masked)
                .filter { match -> !covered(match.range.first, match.range.last) }
                .forEach { match ->
                    removals += match.range
                    initVariables += parseInitVariables(match.groupValues[1])
                }
        }

        // 代码块按语言分流，确认是变量或补丁的才移除，普通代码块保持原样
        FENCE_REGEX.findAll(masked)
            .filter { match -> !covered(match.range.first, match.range.last) }
            .forEach { match ->
                val language = match.groupValues[1].lowercase()
                val body = match.groupValues[2]
                val consumed = when (language) {
                    "yaml", "yml" -> consumeYamlBlock(body, updates, errors)
                    "json" -> consumeJsonBlock(body, updates, errors)
                    else -> false
                }
                if (consumed) removals += match.range
            }

        // 起始标签多于完整块时说明存在未闭合块；从第一个未闭合标签切除到消息结尾，
        // 避免原始 JSON 暴露在正文中（思考内的排练标签已被掩码屏蔽）
        val unclosedStart = OPEN_UPDATE_TAG_REGEX.findAll(masked)
            .map { match -> match.range.first }
            .firstOrNull { start -> !covered(start, start) }
        if (unclosedStart != null) {
            errors += "UpdateVariable block is not closed."
            removals = removals.filter { range -> range.last < unclosedStart }.toMutableList()
            removals += unclosedStart..message.lastIndex
        }

        var cleaned = message
        for (range in removals.sortedByDescending { range -> range.first }) {
            cleaned = cleaned.removeRange(range)
        }
        val body = if (cleaned == message) message else tidyText(cleaned)
        return MvuParseResult(updates, initVariables, errors, body)
    }

    /**
     * 解析 initvar / new_variable 中的 YAML 初始变量。
     *
     * - 优先解析标签包裹的内容；没有标签时把整段文本当作 YAML 子集；
     * - 嵌套 map 展平成 "/a/b" 路径，列表收敛为同一路径下的 JSON 数组；
     * - 同行 `# 注释` 作为变量说明保留，无效行直接跳过。
     *
     * @param text 含 initvar 标签或纯 YAML 的文本
     * @return 展平后的初始变量，路径已按 JSON Pointer 转义
     */
    fun parseInitVariables(text: String): List<MvuInitVariable> {
        if (text.isBlank()) return emptyList()
        // 带标签时只解析标签内部，避免把外层说明文字当成 YAML
        val taggedBlocks = INIT_VARIABLE_REGEX.findAll(text)
            .map { match -> match.groupValues[1] }
            .plus(NEW_VARIABLE_REGEX.findAll(text).map { match -> match.groupValues[1] })
            .toList()
        val sources = if (taggedBlocks.isNotEmpty()) taggedBlocks else listOf(removeFences(text))
        return sources
            .flatMap { source -> flattenYaml(tokenizeYaml(source)) }
            .map { variable ->
                MvuInitVariable(
                    path = variable.path,
                    value = variable.value.toString(),
                    description = variable.description
                )
            }
    }

    /**
     * 解析 RFC 6902 JSON Patch 文本为更新指令。
     *
     * - 兼容数组与单个操作对象，允许前后存在说明文字或代码围栏；
     * - 路径按 JSON Pointer 规范化，支持根路径 "/"、数字下标与 "~0"、"~1" 转义；
     * - 无法解析时返回空列表，由 [parseAssistantMessage] 汇总错误说明。
     *
     * @param json JSON Patch 文本
     * @return 按出现顺序排列的更新指令
     */
    fun parseJsonPatch(json: String): List<MvuUpdate> = parseJsonPatchDetailed(json).first

    /**
     * 解析 UpdateVariable 块内部内容。
     *
     * @param block 标签内部文本
     * @param updates 更新指令收集器
     * @param initVariables 初始变量收集器
     * @param errors 错误说明收集器
     */
    private fun collectFromUpdateBlock(
        block: String,
        updates: MutableList<MvuUpdate>,
        initVariables: MutableList<MvuInitVariable>,
        errors: MutableList<String>,
    ) {
        // 先摘掉初始化内容，避免其中的 YAML 行被误判成补丁
        var rest = block
        rest = stripBlocks(rest, NEW_VARIABLE_REGEX) { inner ->
            initVariables += parseInitVariables(inner)
        }
        rest = stripBlocks(rest, INIT_VARIABLE_REGEX) { inner ->
            initVariables += parseInitVariables(inner)
        }
        // Analysis 只是模型自述，不参与变量解析
        rest = ANALYSIS_REGEX.replace(rest, "")
        // 显式 JSONPatch 标签优先，允许一个块里出现多段
        val patchBlocks = JSON_PATCH_REGEX.findAll(rest).toList()
        if (patchBlocks.isNotEmpty()) {
            patchBlocks.forEach { match -> consumePatchText(match.groupValues[1], updates, errors) }
            return
        }
        // 兼容省略标签时直接写补丁数组，或直接写 YAML 变量行的简写
        if (looksLikePatchJson(rest)) {
            val (parsedUpdates, parsedErrors) = parseJsonPatchDetailed(rest)
            errors += parsedErrors
            if (parsedUpdates.isNotEmpty()) {
                updates += parsedUpdates
                return
            }
        }
        val variables = flattenYaml(tokenizeYaml(removeFences(rest)))
        if (variables.isNotEmpty()) {
            updates += variables.map { variable -> variable.toUpdate() }
            return
        }
        if (rest.isNotBlank()) {
            errors += "UpdateVariable block contained no recognizable variable update."
        }
    }

    /**
     * 解析一段补丁文本并写入收集器。
     *
     * @param text 补丁文本
     * @param updates 更新指令收集器
     * @param errors 错误说明收集器
     */
    private fun consumePatchText(
        text: String,
        updates: MutableList<MvuUpdate>,
        errors: MutableList<String>,
    ) {
        val (parsedUpdates, parsedErrors) = parseJsonPatchDetailed(text)
        updates += parsedUpdates
        // 部分条目失败时仍要上报原因，不能因其余条目成功就丢掉诊断信息
        if (parsedErrors.isNotEmpty()) {
            errors += parsedErrors
        } else if (parsedUpdates.isEmpty() && text.isNotBlank()) {
            errors += "JSON patch block did not contain any operation."
        }
    }

    /**
     * 尝试把 YAML 代码块当作变量更新块消费。
     *
     * @param body 代码块内容
     * @param updates 更新指令收集器
     * @param errors 错误说明收集器
     * @return 确认是变量块并成功解析时返回 true，调用方据此决定是否从正文移除
     */
    private fun consumeYamlBlock(
        body: String,
        updates: MutableList<MvuUpdate>,
        errors: MutableList<String>,
    ): Boolean {
        if (!looksLikeVariableYaml(body)) return false
        val variables = flattenYaml(tokenizeYaml(body))
        // 判定像变量块但解析不出内容时保留原文，宁可多显示也不误删
        if (variables.isEmpty()) {
            errors += "YAML variable block could not be parsed."
            return false
        }
        updates += variables.map { variable -> variable.toUpdate() }
        return true
    }

    /**
     * 尝试把 JSON 代码块当作 JSON Patch 消费。
     *
     * @param body 代码块内容
     * @param updates 更新指令收集器
     * @param errors 错误说明收集器
     * @return 确认是补丁块并成功解析时返回 true
     */
    private fun consumeJsonBlock(
        body: String,
        updates: MutableList<MvuUpdate>,
        errors: MutableList<String>,
    ): Boolean {
        if (!looksLikePatchJson(body)) return false
        val (parsedUpdates, parsedErrors) = parseJsonPatchDetailed(body)
        if (parsedUpdates.isEmpty()) {
            val reason = parsedErrors.ifEmpty { listOf("JSON patch block contained no operation.") }
            errors += reason
            return false
        }
        updates += parsedUpdates
        return true
    }

    /**
     * 解析补丁文本，同时返回结构化的失败原因。
     *
     * @param json 补丁文本
     * @return 更新指令与错误说明
     */
    private fun parseJsonPatchDetailed(json: String): Pair<List<MvuUpdate>, List<String>> {
        val payload = extractJsonPayload(removeFences(json))
            ?: return emptyList<MvuUpdate>() to emptyList()
        val root = try {
            JsonParser.parseString(payload)
        } catch (exception: JsonParseException) {
            return emptyList<MvuUpdate>() to listOf("JSON patch payload is not valid JSON.")
        } catch (exception: IllegalStateException) {
            return emptyList<MvuUpdate>() to listOf("JSON patch payload is not valid JSON.")
        }
        // 允许单个操作对象，也允许标准数组
        val operations = when {
            root.isJsonArray -> root.asJsonArray.toList()
            root.isJsonObject -> listOf(root)
            else -> emptyList()
        }
        val updates = mutableListOf<MvuUpdate>()
        val errors = mutableListOf<String>()
        // 逐条转换，坏条目只记录原因不中断其余补丁
        operations.forEach { element ->
            if (element == null || !element.isJsonObject) {
                errors += "JSON patch entry is not an object."
                return@forEach
            }
            val converted = convertJsonPatchEntry(element.asJsonObject)
            if (converted.first == null && converted.second == null) {
                errors += "JSON patch entry is missing both op and path."
                return@forEach
            }
            converted.first?.let { update -> updates += update }
            converted.second?.let { message -> errors += message }
        }
        if (updates.isEmpty() && errors.isEmpty() && operations.isEmpty()) {
            errors += "JSON patch payload is neither an array nor an object."
        }
        return updates to errors
    }

    /**
     * 把单个 JSON Patch 操作对象转换成更新指令。
     *
     * @param entry 操作对象
     * @return 更新指令与可选错误说明；两者都为 null 表示缺少 op 与 path
     */
    private fun convertJsonPatchEntry(entry: JsonObject): Pair<MvuUpdate?, String?> {
        val rawOp = readPrimitive(entry, "op") ?: readPrimitive(entry, "operation")
        val rawPath = readPrimitive(entry, "path") ?: readPrimitive(entry, "pointer")
        if (rawOp == null && rawPath == null) return null to null
        if (rawPath == null) {
            return null to "JSON patch entry is missing path."
        }
        // 先按 JSON Pointer 规范化路径，再从最后一段剥掉 MVU 的数值运算符
        val (pathOperator, path) = splitPathOperator(normalizePatchPath(rawPath))
        val opKind = kindOfJsonOp(rawOp)
        val resolvedKind = opKind ?: pathOperator ?: MvuUpdateKind.Set
        val rawValue = entry.get("value")?.toString()
        val update = MvuUpdate(
            kind = resolvedKind,
            path = path,
            value = if (resolvedKind == MvuUpdateKind.Remove) null else rawValue,
            rawOp = rawOp ?: pathOperator?.name
        )
        val error = if (opKind == null && rawOp != null) {
            "Unknown JSON patch op \"$rawOp\", treated as replace."
        } else {
            null
        }
        return update to error
    }

    /**
     * 把 JSON Patch 的 op 文本映射成操作类型。
     *
     * @param rawOp 原始 op 文本
     * @return 可识别的操作类型，未知操作返回 null
     */
    private fun kindOfJsonOp(rawOp: String?): MvuUpdateKind? {
        val op = rawOp?.trim()?.lowercase()
        return when (op) {
            null, "" -> null
            "replace", "set", "add" -> MvuUpdateKind.Set
            "insert" -> MvuUpdateKind.Add
            "remove", "del", "delete" -> MvuUpdateKind.Remove
            "inc", "increment", "+", "increase" -> MvuUpdateKind.Increment
            "dec", "decrement", "-", "decrease" -> MvuUpdateKind.Decrement
            "mul", "multiply", "*", "*=" -> MvuUpdateKind.Multiply
            "push", "append" -> MvuUpdateKind.Append
            "unshift", "prepend" -> MvuUpdateKind.Prepend
            else -> null
        }
    }

    /**
     * 从路径最后一段剥离 MVU 的 "+"、"-"、"*" 前缀或后缀运算符。
     *
     * @param path 已规范化的路径
     * @return 运算符类型与剥离后的路径
     */
    private fun splitPathOperator(path: String): Pair<MvuUpdateKind?, String> {
        if (path == "/" || path.isEmpty()) return null to path
        val segments = path.split('/')
        val last = segments.last()
        val operator = last.firstOrNull()?.takeIf { it == '+' || it == '-' || it == '*' }
            ?: last.lastOrNull()?.takeIf { it == '+' || it == '-' || it == '*' }
            ?: return null to path
        if (last.length <= 1) return null to path
        // 前缀与后缀只剥一个字符，键名本身允许包含连字符
        val stripped = if (last.first() == operator) last.drop(1) else last.dropLast(1)
        if (stripped.isEmpty()) return null to path
        val rebuilt = segments.dropLast(1).plus(stripped).joinToString("/")
        return kindOfFlatOperator(operator) to rebuilt
    }

    /**
     * 规范化 JSON Pointer 路径。
     *
     * @param rawPath 原始路径文本，允许缺少前导斜杠
     * @return 以 "/" 开头的规范化路径，根路径返回 "/"
     */
    private fun normalizePatchPath(rawPath: String): String {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty() || trimmed == "/") return "/"
        val segments = trimmed.split('/')
            .filter { segment -> segment.isNotEmpty() }
            .map { segment -> decodeJsonPointerSegment(segment) }
        if (segments.isEmpty()) return "/"
        return segments.joinToString(separator = "") { segment ->
            "/" + escapeJsonPointerSegment(segment)
        }
    }

    /**
     * 判断文本是否像 JSON Patch 内容。
     *
     * @param text 待判断文本
     * @return 命中补丁结构时返回 true
     */
    private fun looksLikePatchJson(text: String): Boolean {
        val payload = extractJsonPayload(removeFences(text)) ?: return false
        val root = try {
            JsonParser.parseString(payload)
        } catch (exception: JsonParseException) {
            return false
        } catch (exception: IllegalStateException) {
            return false
        }
        return when {
            // 数组形式要求每个元素都是带 op 或 path 的操作对象
            root.isJsonArray -> root.asJsonArray.size() > 0 &&
                root.asJsonArray.all { element ->
                    element.isJsonObject && hasPatchField(element.asJsonObject)
                }
            // 单个对象形式只要求自身带操作字段
            root.isJsonObject -> hasPatchField(root.asJsonObject)
            else -> false
        }
    }

    /**
     * 判断对象是否带有 JSON Patch 的关键字段。
     *
     * @param entry 待判断对象
     * @return 含 op、operation、path 或 pointer 之一时返回 true
     */
    private fun hasPatchField(entry: JsonObject): Boolean =
        entry.has("op") || entry.has("operation") || entry.has("path") || entry.has("pointer")

    /**
     * 判断 YAML 文本是否像 MVU 变量更新块。
     *
     * 只有所有内容都是赋值行或从属列表项时才判定为变量块，普通文档类代码块保持原样。
     *
     * @param body 代码块内容
     * @return 判定为变量块时返回 true
     */
    private fun looksLikeVariableYaml(body: String): Boolean {
        val entries = tokenizeYaml(body)
        if (entries.isEmpty()) return false
        val minIndent = entries.minOf { entry -> entry.indent }
        // 顶层就是列表时更可能是普通数据块，不当作变量块消费
        if (entries.any { entry -> entry.isSequenceItem && entry.indent == minIndent }) return false
        return entries.any { entry -> !entry.isSequenceItem && entry.key != null }
    }

    /**
     * 摘除代码围栏标记但保留内部文本。
     *
     * @param text 含围栏的文本
     * @return 仅保留各代码块正文的文本
     */
    private fun removeFences(text: String): String =
        FENCE_REGEX.replace(text) { match -> match.groupValues[2] }

    /**
     * 从文本中截取第一段 JSON 载荷，允许前后存在说明文字。
     *
     * @param text 待截取文本
     * @return 从首个 "[" 或 "{" 到最后一个对应闭合符号的内容，未找到时返回 null
     */
    private fun extractJsonPayload(text: String): String? {
        val start = text.indexOfFirst { char -> char == '[' || char == '{' }
        if (start < 0) return null
        val close = if (text[start] == '[') ']' else '}'
        val end = text.lastIndexOf(close)
        if (end <= start) return null
        return text.substring(start, end + 1)
    }

    /**
     * 读取对象中的字符串字段。
     *
     * @param entry 对象
     * @param name 字段名
     * @return 字段的字符串值，字段缺失或不是标量时返回 null
     */
    private fun readPrimitive(entry: JsonObject, name: String): String? {
        val element = entry.get(name) ?: return null
        if (!element.isJsonPrimitive) return null
        return element.asString
    }

    /**
     * 用正则消费块并把块内文本交给回调。
     *
     * @param source 原始文本
     * @param regex 目标块正则，第一捕获组为块内文本
     * @param onBlock 块内文本回调
     * @return 移除块后的文本
     */
    private fun stripBlocks(source: String, regex: Regex, onBlock: (String) -> Unit): String =
        regex.replace(source) { match ->
            onBlock(match.groupValues[1])
            ""
        }

    /**
     * 规整变量块移除后的正文空白。
     *
     * @param text 清理后的正文
     * @return 行尾空白去掉、连续空行压缩为一个的正文
     */
    private fun tidyText(text: String): String =
        text.replace(BLANK_BODY_REGEX, "")
            .replace(BLANK_RUN_REGEX, "\n\n")
            .trim()

    /**
     * 把 YAML 文本切分成带缩进的行模型。
     *
     * @param source YAML 子集文本
     * @return 行模型列表，跳过空行、注释与文档分隔符
     */
    private fun tokenizeYaml(source: String): List<MvuYamlEntry> {
        val entries = mutableListOf<MvuYamlEntry>()
        // 逐行计算缩进并区分赋值行与列表项
        source.lineSequence().forEach { line ->
            val (indent, content) = splitIndent(line)
            if (content.isEmpty()) return@forEach
            if (content.startsWith("#")) return@forEach
            if (content == "---" || content == "...") return@forEach
            if (content == "-" || content.startsWith("- ")) {
                val itemText = content.removePrefix("-").trim()
                val (valueText, comment) = splitInlineComment(itemText)
                entries += MvuYamlEntry(indent, null, null, valueText, comment, true)
                return@forEach
            }
            val assignment = splitAssignment(content) ?: return@forEach
            entries += MvuYamlEntry(
                indent = indent,
                key = assignment.key,
                operator = assignment.operator,
                rawValue = assignment.value,
                description = assignment.description,
                isSequenceItem = false
            )
        }
        return entries
    }

    /**
     * 分离一行文本的缩进与内容，制表符按四个空格计算。
     *
     * @param line 原始行
     * @return 缩进宽度与去掉缩进后的内容
     */
    private fun splitIndent(line: String): Pair<Int, String> {
        val trimmed = line.trimEnd()
        var indent = 0
        var index = 0
        while (index < trimmed.length && (trimmed[index] == ' ' || trimmed[index] == '\t')) {
            indent += if (trimmed[index] == '\t') 4 else 1
            index++
        }
        return indent to trimmed.substring(index)
    }

    /**
     * 拆分 `key: value` 与 `key+::value` 形式的一行。
     *
     * 冒号前的最后一个 "+"、"-"、"*" 视为 MVU 简化运算符。
     *
     * @param content 去掉缩进的单行内容
     * @return 键名、运算符、值文本与说明；不是赋值行时返回 null
     */
    private fun splitAssignment(content: String): MvuYamlAssignment? {
        val delimiter = findAssignmentDelimiter(content) ?: return null
        var rawKey = content.substring(0, delimiter.start).trim()
        if (rawKey.isEmpty()) return null
        val operator = rawKey.lastOrNull()?.takeIf { char ->
            char == '+' || char == '-' || char == '*'
        }
        if (operator != null) rawKey = rawKey.dropLast(1).trim()
        if (rawKey.isEmpty()) return null
        val (valueText, comment) = splitInlineComment(content.substring(delimiter.end))
        return MvuYamlAssignment(unwrapKey(rawKey), operator, valueText, comment)
    }

    /**
     * 找到赋值分隔符的位置，支持单冒号与双冒号两种写法。
     *
     * @param content 去掉缩进的单行内容
     * @return 分隔符起止下标；没有分隔符时返回 null
     */
    private fun findAssignmentDelimiter(content: String): MvuYamlDelimiter? {
        var quote: Char? = null
        // 引号内的冒号不作为分隔符
        content.forEachIndexed { index, char ->
            if (quote != null) {
                if (char == quote) quote = null
                return@forEachIndexed
            }
            when (char) {
                '"', '\'' -> quote = char
                '#' -> return null
                ':' -> {
                    val isDoubleColon = index + 1 < content.length && content[index + 1] == ':'
                    val end = if (isDoubleColon) index + 2 else index + 1
                    return MvuYamlDelimiter(index, end)
                }
            }
        }
        return null
    }

    /**
     * 去掉键名两侧的引号。
     *
     * @param key 原始键名
     * @return 可用的键名
     */
    private fun unwrapKey(key: String): String {
        if (!isQuoted(key)) return key
        return unquote(key)
    }

    /**
     * 拆分行内注释。
     *
     * @param text 值文本
     * @return 值文本与注释内容，注释为空时返回 null
     */
    private fun splitInlineComment(text: String): Pair<String, String?> {
        var quote: Char? = null
        // 只有引号外且前面是空白的 "#" 才算注释，避免截断 URL 锚点
        text.forEachIndexed { index, char ->
            if (quote != null) {
                if (char == quote) quote = null
                return@forEachIndexed
            }
            when {
                char == '"' || char == '\'' -> quote = char
                char == '#' && (index == 0 || text[index - 1].isWhitespace()) -> {
                    val valueText = text.substring(0, index).trim()
                    val comment = text.substring(index + 1).trim().ifEmpty { null }
                    return valueText to comment
                }
            }
        }
        return text.trim() to null
    }

    /**
     * 把 YAML 行模型展平成带完整路径的变量列表。
     *
     * 容器行本身不产出变量，只有叶子行（标量或列表）才产出，保证路径始终可写入。
     *
     * @param entries 行模型列表
     * @return 展平后的变量列表
     */
    private fun flattenYaml(entries: List<MvuYamlEntry>): List<MvuFlatVariable> {
        val result = mutableListOf<MvuFlatVariable>()
        // 用缩进栈维护祖先键名，栈顶始终是当前行的父级
        val parents = ArrayDeque<Pair<Int, String>>()
        var index = 0
        while (index < entries.size) {
            val entry = entries[index]
            // 游离的列表项没有可依附的键，直接跳过
            if (entry.isSequenceItem) {
                index++
                continue
            }
            // 弹掉缩进不小于当前行的父级，回到同级上下文
            while (parents.isNotEmpty() && parents.last().first >= entry.indent) {
                parents.removeLast()
            }
            index++
            val key = entry.key ?: continue
            val path = buildPath(parents.map { parent -> parent.second }, key)
            val hasChild = index < entries.size && entries[index].indent > entry.indent
            if (entry.rawValue.isEmpty() && hasChild) {
                if (entries[index].isSequenceItem) {
                    // 键下是列表，把同一层级的所有列表项收成一个 JSON 数组
                    index = collectSequence(entries, index, entry, path, result)
                } else {
                    parents.addLast(entry.indent to key)
                }
                continue
            }
            val value = buildScalar(entry.rawValue)
            result += MvuFlatVariable(path, value, entry.description, entry.operator)
        }
        return result
    }

    /**
     * 收集某个键下的同级列表项并写入结果。
     *
     * @param entries 行模型列表
     * @param start 首个列表项下标
     * @param owner 列表所属的键行
     * @param path 该键的完整路径
     * @param result 展平结果收集器
     * @return 列表项之后的行下标
     */
    private fun collectSequence(
        entries: List<MvuYamlEntry>,
        start: Int,
        owner: MvuYamlEntry,
        path: String,
        result: MutableList<MvuFlatVariable>,
    ): Int {
        val childIndent = entries[start].indent
        val array = JsonArray()
        var index = start
        // 只收同一缩进层级的列表项，更深层级的内容按子集规则忽略
        while (index < entries.size && entries[index].indent >= childIndent) {
            val item = entries[index]
            if (item.isSequenceItem && item.indent == childIndent) {
                array.add(buildScalar(item.rawValue))
            }
            index++
        }
        result += MvuFlatVariable(path, array, owner.description, owner.operator)
        return index
    }

    /**
     * 拼接 JSON Pointer 风格的完整路径。
     *
     * @param ancestors 祖先键名，按层级顺序排列
     * @param key 当前键名
     * @return 以 "/" 开头的路径
     */
    private fun buildPath(ancestors: List<String>, key: String): String {
        val builder = StringBuilder()
        ancestors.forEach { ancestor ->
            builder.append('/').append(escapeJsonPointerSegment(ancestor))
        }
        builder.append('/').append(escapeJsonPointerSegment(key))
        return builder.toString()
    }

    /**
     * 把 YAML 标量文本转换成 JSON 值。
     *
     * 支持字符串、数字、布尔与 null，带引号的内容强制按字符串处理。
     *
     * @param rawValue 原始值文本
     * @return 对应的 JSON 值
     */
    private fun buildScalar(rawValue: String): JsonElement {
        val text = rawValue.trim()
        if (text.isEmpty()) return JsonNull.INSTANCE
        if (isQuoted(text)) return JsonPrimitive(unquote(text))
        return when {
            text == "~" || text.equals("null", ignoreCase = true) -> JsonNull.INSTANCE
            text.equals("true", ignoreCase = true) -> JsonPrimitive(true)
            text.equals("false", ignoreCase = true) -> JsonPrimitive(false)
            INTEGER_REGEX.matches(text) -> buildNumber(text, isInteger = true)
            DECIMAL_REGEX.matches(text) -> buildNumber(text, isInteger = false)
            else -> JsonPrimitive(text)
        }
    }

    /**
     * 按字面量类型构造 JSON 数字，无法转换时退化为字符串。
     *
     * @param text 数字文本
     * @param isInteger 是否按整数解析
     * @return 数字或字符串值
     */
    private fun buildNumber(text: String, isInteger: Boolean): JsonElement {
        val number = if (isInteger) text.toLongOrNull() else text.toDoubleOrNull()
        return if (number != null) JsonPrimitive(number) else JsonPrimitive(text)
    }

    /**
     * 判断文本是否被引号整体包裹。
     *
     * @param text 待判断文本
     * @return 首尾为同类引号且长度不小于二时返回 true
     */
    private fun isQuoted(text: String): Boolean {
        if (text.length < 2) return false
        val first = text.first()
        if (first != '"' && first != '\'') return false
        return text.last() == first
    }

    /**
     * 去掉引号并还原常见转义。
     *
     * @param text 带引号的文本
     * @return 去引号后的内容
     */
    private fun unquote(text: String): String {
        val body = text.substring(1, text.length - 1)
        if (text.first() == '\'') return body.replace("''", "'")
        return body.replace("\\\"", "\"")
            .replace("\\n", "\n")
            .replace("\\t", "\t")
            .replace("\\r", "\r")
            .replace("\\\\", "\\")
    }
}

/** YAML 子集中的一行。 */
private class MvuYamlEntry(
    val indent: Int,
    val key: String?,
    val operator: Char?,
    val rawValue: String,
    val description: String?,
    val isSequenceItem: Boolean,
)

/** 一行赋值拆分后的结果。 */
private class MvuYamlAssignment(
    val key: String,
    val operator: Char?,
    val value: String,
    val description: String?,
)

/** 赋值分隔符的起止下标。 */
private class MvuYamlDelimiter(val start: Int, val end: Int)

/** YAML 子集展平后的一个变量。 */
private class MvuFlatVariable(
    val path: String,
    val value: JsonElement,
    val description: String?,
    val operator: Char?,
)

/** 把简化运算符映射成操作类型，null 表示普通赋值。 */
private fun kindOfFlatOperator(operator: Char?): MvuUpdateKind = when (operator) {
    '+' -> MvuUpdateKind.Increment
    '-' -> MvuUpdateKind.Decrement
    '*' -> MvuUpdateKind.Multiply
    else -> MvuUpdateKind.Set
}

/** 把展平变量转换成更新指令，运算符决定操作类型。 */
private fun MvuFlatVariable.toUpdate(): MvuUpdate = MvuUpdate(
    kind = kindOfFlatOperator(operator),
    path = path,
    value = value.toString(),
    rawOp = operator?.let { char -> "$char::" } ?: ":"
)
