package me.kafuuneko.rpclient.libs.prompt.macro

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
    private fun resolve(reference: MacroReference): MacroValue? = when (reference.name) {
        "setvar" -> {
            store(reference.argument)
            MacroValue.Literal("")
        }

        "getvar" -> MacroValue.Template(mValues[reference.argument?.trim().orEmpty()].orEmpty())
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

    companion object {
        /** 酒馆 `{{trim}}` 语义：连同两侧空白（含换行）一起移除。 */
        private val TRIM_REGEX = Regex("\\s*\\{\\{\\s*trim\\s*\\}\\}\\s*", RegexOption.IGNORE_CASE)

        /** 移除展开结果中残留的 `{{trim}}` 标记及其两侧空白。 */
        fun stripTrimMarkers(text: String): String = TRIM_REGEX.replace(text, "")
    }
}
