package me.kafuuneko.rpclient.libs.preset

import java.util.Locale

/** 宏的语义分类，供宏面板分组展示与提示词检查时按类别过滤。 */
enum class MacroCategory {
    /** 身份类宏，例如角色名与用户名。 */
    Identity,

    /** 角色卡内容类宏，例如描述、性格、场景与示例对话。 */
    Character,

    /** 用户人设类宏。 */
    Persona,

    /** 时间日期类宏。 */
    Time,

    /** 随机取值类宏。 */
    Random,

    /** 变量读写类宏。 */
    Variable,

    /** 文本处理与其他工具类宏。 */
    Utility,
}

/**
 * 单个宏的声明式描述。
 *
 * - [name] 使用酒馆文档中的写法，匹配时不区分大小写。
 * - [requiresArgument] 表示缺少参数时宏无法求值，调用方应提示用户补全。
 * - [description] 为面向用户的中文说明，可直接用于宏面板。
 */
data class MacroSpec(
    val name: String,
    val category: MacroCategory,
    val requiresArgument: Boolean,
    val description: String,
)

/**
 * 一次宏调用的解析结果。
 *
 * [name] 已转为小写，与酒馆大小写不敏感的匹配规则一致；[arguments] 按书写顺序保留原始空格外的内容。
 */
data class MacroInvocation(
    val name: String,
    val arguments: List<String>,
)

/**
 * 内置宏目录与调用语法解析器。
 *
 * - [all] 提供宏面板、自动补全与文档生成所需的完整清单。
 * - [find] 按名称做大小写不敏感查找。
 * - [parseInvocation] 解析 `{{char}}`、`{{roll:1d6}}`、`{{random::a::b}}` 等写法，供高级替换与导入校验使用。
 *
 * 目录只描述宏的契约，不执行宏求值；实际求值由提示词系统的宏展开器负责。
 */
object MacroCatalog {
    /** 注释宏使用的名称，酒馆写作 `{{// 注释}}`。 */
    const val COMMENT_MACRO_NAME = "//"

    /** 全部内置宏，顺序与宏面板默认展示顺序一致。 */
    val all: List<MacroSpec> = listOf(
        MacroSpec("user", MacroCategory.Identity, false, "当前用户名"),
        MacroSpec("char", MacroCategory.Identity, false, "当前角色名"),
        MacroSpec("description", MacroCategory.Character, false, "角色描述"),
        MacroSpec("personality", MacroCategory.Character, false, "角色性格"),
        MacroSpec("scenario", MacroCategory.Character, false, "角色场景设定"),
        MacroSpec("charPrompt", MacroCategory.Character, false, "角色卡的提示词主段"),
        MacroSpec("charInstruction", MacroCategory.Character, false, "角色卡的指令段"),
        MacroSpec("charJailbreak", MacroCategory.Character, false, "角色卡的越狱提示词"),
        MacroSpec("example_dialogue", MacroCategory.Character, false, "角色卡示例对话"),
        MacroSpec("mesExamples", MacroCategory.Character, false, "当前会话的示例消息"),
        MacroSpec("persona", MacroCategory.Persona, false, "用户人设描述"),
        MacroSpec("time", MacroCategory.Time, false, "当前时间"),
        MacroSpec("date", MacroCategory.Time, false, "当前日期"),
        MacroSpec("weekday", MacroCategory.Time, false, "当前星期"),
        MacroSpec("isotime", MacroCategory.Time, false, "二十四小时制当前时间"),
        MacroSpec("random", MacroCategory.Random, true, "从多个候选中随机选择一项"),
        MacroSpec("pick", MacroCategory.Random, true, "按顺序轮询选择候选"),
        MacroSpec("roll", MacroCategory.Random, true, "掷骰子，支持 1d6 与 2d6+3 等表达式"),
        MacroSpec("getvar", MacroCategory.Variable, true, "读取本地变量"),
        MacroSpec("setvar", MacroCategory.Variable, true, "写入本地变量"),
        MacroSpec("addvar", MacroCategory.Variable, true, "累加本地变量"),
        MacroSpec("incvar", MacroCategory.Variable, true, "本地变量自增"),
        MacroSpec("decvar", MacroCategory.Variable, true, "本地变量自减"),
        MacroSpec("trim", MacroCategory.Utility, false, "移除相邻换行"),
        MacroSpec("newline", MacroCategory.Utility, false, "插入换行符"),
        MacroSpec("space", MacroCategory.Utility, false, "插入空格"),
        MacroSpec("original", MacroCategory.Utility, false, "保留未被替换的原始文本"),
        MacroSpec(COMMENT_MACRO_NAME, MacroCategory.Utility, true, "注释，渲染时移除内容"),
    )

    private val mByLowerName: Map<String, MacroSpec> =
        all.associateBy { it.name.lowercase(Locale.ROOT) }

    /**
     * 按名称查找宏，匹配不区分大小写。
     *
     * @param name 宏名称，允许带外层花括号之外的空白。
     * @return 命中的宏声明，未知宏返回 null。
     */
    fun find(name: String): MacroSpec? =
        mByLowerName[name.trim().lowercase(Locale.ROOT)]

    /**
     * 解析一段宏调用文本。
     *
     * 支持的写法：
     * - 无参数：`{{char}}`。
     * - 双冒号参数：`{{random::红::蓝}}`。
     * - 单冒号旧语法：`{{roll:1d6}}`。
     * - 空格单参数：`{{getvar mood}}`。
     * - 注释：`{{// 说明文字}}`，名称解析为 `//`。
     *
     * 文本不是完整宏、或宏名称为空时返回 null，不抛异常。
     *
     * @param raw 原始宏文本，允许前后有空白。
     * @return 归一化后的调用信息，非宏文本返回 null。
     */
    fun parseInvocation(raw: String): MacroInvocation? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("{{") || !trimmed.endsWith("}}")) return null
        val body = trimmed.substring(2, trimmed.length - 2).trim()
        if (body.isEmpty()) return null

        // 注释宏名称以双斜线开头，正文整体作为注释内容，不参与冒号拆分。
        if (body.startsWith(COMMENT_MACRO_NAME)) {
            val comment = body.removePrefix(COMMENT_MACRO_NAME).trim()
            return MacroInvocation(
                name = COMMENT_MACRO_NAME,
                arguments = if (comment.isEmpty()) emptyList() else listOf(comment),
            )
        }

        // 先匹配双冒号，再退回单冒号旧语法，最后才按空格拆出单个参数。
        val separator = when {
            body.contains("::") -> "::"
            body.contains(":") -> ":"
            else -> null
        }
        return if (separator == null) {
            parseSpaceInvocation(body)
        } else {
            parseSeparatedInvocation(body, separator)
        }
    }

    /** 解析没有冒号分隔的调用，支持 `{{name}}` 与 `{{name argument}}`。 */
    private fun parseSpaceInvocation(body: String): MacroInvocation? {
        val spaceIndex = body.indexOfFirst { it.isWhitespace() }
        val name = if (spaceIndex < 0) body else body.substring(0, spaceIndex)
        if (name.isBlank()) return null
        val argument = if (spaceIndex < 0) "" else body.substring(spaceIndex + 1).trim()
        return MacroInvocation(
            name = name.lowercase(Locale.ROOT),
            arguments = if (argument.isEmpty()) emptyList() else listOf(argument),
        )
    }

    /** 解析冒号或双冒号分隔的调用，空参数会被丢弃。 */
    private fun parseSeparatedInvocation(body: String, separator: String): MacroInvocation? {
        val parts = body.split(separator)
        val name = parts.first().trim()
        if (name.isBlank()) return null
        val arguments = parts.drop(1).map { it.trim() }.filter { it.isNotEmpty() }
        return MacroInvocation(name.lowercase(Locale.ROOT), arguments)
    }
}
