package me.kafuuneko.rpclient.libs.prompt.macro

import kotlin.random.Random
import me.kafuuneko.rpclient.libs.macro.MacroReference
import me.kafuuneko.rpclient.libs.macro.MacroScope
import me.kafuuneko.rpclient.libs.macro.MacroValue

/**
 * 单次 Prompt 构建内的顺序变量状态，承载酒馆 `setvar` / `getvar` 宏。
 *
 * - 变量按求值顺序写入，后写的值覆盖先写的值，跨消息片段持续生效。
 * - `getvar` 返回模板值，存储正文中的嵌套宏会在求值位置继续展开。
 * - 作用域以子作用域形式包裹构建主作用域，主作用域的同名绑定优先级不变。
 */
class PromptMacroVariables {
    private val mValues = LinkedHashMap<String, String>()

    /** 以当前状态为解析回调创建子作用域；主作用域作为父级保持原有绑定。 */
    fun asScope(parent: MacroScope): MacroScope = MacroScope(emptyMap(), parent, ::resolve)

    /** 解析变量类宏；未识别的引用返回 null，交由父级作用域与原文保留逻辑处理。 */
    private fun resolve(reference: MacroReference): MacroValue? = when {
        reference.name == "setvar" -> {
            store(reference.argument)
            MacroValue.Literal("")
        }

        reference.name == "getvar" -> MacroValue.Template(mValues[reference.argument?.trim().orEmpty()].orEmpty())
        reference.name == "addvar" -> {
            addToVar(reference.argument)
            MacroValue.Literal("")
        }
        // `{{random:a,b,c}}` 是单冒号语法，标识里带着参数，按前缀识别。
        reference.name.startsWith(RANDOM_PREFIX) -> MacroValue.Literal(
            pickRandom(reference.name.removePrefix(RANDOM_PREFIX)),
        )
        // 注释宏的正文可能很长，标识按前缀匹配而不是全等比较。
        else -> if (reference.name.startsWith("//")) MacroValue.Literal("") else null
    }

    /** 按首个 `::` 拆出变量名与正文；缺省正文按空串覆盖。 */
    private fun store(argument: String?) {
        val text = argument ?: return
        val separator = text.indexOf("::")
        val name = (if (separator < 0) text else text.substring(0, separator)).trim()
        if (name.isEmpty()) return
        mValues[name] = if (separator < 0) "" else text.substring(separator + 2)
    }

    /** 酒馆 `{{addvar::名称::内容}}`：两侧均为数字时相加，否则直接拼接在当前值末尾。 */
    private fun addToVar(argument: String?) {
        val text = argument ?: return
        val separator = text.indexOf("::")
        if (separator < 0) return
        val name = text.substring(0, separator).trim()
        if (name.isEmpty()) return
        val addition = text.substring(separator + 2)
        val current = mValues[name].orEmpty()
        val base = current.toDoubleOrNull()
        val delta = addition.toDoubleOrNull()
        mValues[name] = if (base != null && delta != null && current.isNotBlank() && addition.isNotBlank()) {
            formatNumber(base + delta)
        } else {
            current + addition
        }
    }

    /** 酒馆 `{{random:项,项,...}}`：按逗号拆分后随机取一项，空列表返回空串。 */
    private fun pickRandom(argument: String): String {
        val options = argument.split(',').map { option -> option.trim() }.filter { it.isNotEmpty() }
        if (options.isEmpty()) return ""
        return options[Random.nextInt(options.size)]
    }

    /** 整数相加不产生小数尾巴，小数保留原精度。 */
    private fun formatNumber(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

    companion object {
        /** `{{random:...}}` 的标识前缀；单冒号语法使参数留在标识内。 */
        private const val RANDOM_PREFIX = "random:"

        /** 酒馆 `{{trim}}` 语义：连同两侧空白（含换行）一起移除。 */
        private val TRIM_REGEX = Regex("\\s*\\{\\{\\s*trim\\s*\\}\\}\\s*", RegexOption.IGNORE_CASE)

        /** 移除展开结果中残留的 `{{trim}}` 标记及其两侧空白。 */
        fun stripTrimMarkers(text: String): String = TRIM_REGEX.replace(text, "")
    }
}
