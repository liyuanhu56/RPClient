package me.kafuuneko.rpclient.libs.prompt.macro

import me.kafuuneko.rpclient.libs.macro.MacroScope
import me.kafuuneko.rpclient.libs.macro.MacroValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 酒馆 setvar/getvar 顺序变量与注释、trim 标记的处理测试。 */
class PromptMacroVariablesTest {
    @Test
    fun setvarStoresAndFollowingGetvarReadsAcrossExpansions() {
        val variables = PromptMacroVariables()
        val scope = variables.asScope(MacroScope(emptyMap()))

        // setvar 求值为空串，变量进入状态供后续任意片段读取。
        val setter = promptMacroExpander.expand("{{setvar::wordsCloud::字数要求}}", scope)
        assertEquals("", setter.text)

        val getter = promptMacroExpander.expand("前缀{{getvar::wordsCloud}}", scope)
        assertEquals("前缀字数要求", getter.text)
    }

    @Test
    fun setvarOverwritesAndSameTemplateGetvarReadsLatestValue() {
        // 嵌套花括号超出扁平宏语法，覆盖写语义按酒馆行为验证：后写覆盖先写。
        val variables = PromptMacroVariables()
        val scope = variables.asScope(MacroScope(mapOf("char" to macroLiteral("阿璃"))))

        promptMacroExpander.expand("{{setvar::word::A}}", scope)
        val overwritten = promptMacroExpander.expand("{{setvar::word::B}}{{getvar::word}}", scope)
        assertEquals("B", overwritten.text)
    }

    @Test
    fun unknownVariableExpandsEmptyAndCommentMacroIsDropped() {
        val variables = PromptMacroVariables()
        val scope = variables.asScope(MacroScope(emptyMap()))

        assertEquals("", promptMacroExpander.expand("{{getvar::missing}}", scope).text)
        assertTrue(
            promptMacroExpander
                .expand("A{{//\n内部说明不会发送}}B", scope)
                .text
                .contains("内部说明")
                .not(),
        )
        assertEquals("AB", promptMacroExpander.expand("A{{// 注释}}B", scope).text)
    }

    @Test
    fun addvarConcatenatesTextAndAddsNumbers() {
        val variables = PromptMacroVariables()
        val scope = variables.asScope(MacroScope(emptyMap()))

        // 字符串按原文拼接，分隔符由预设作者写在追加正文里。
        promptMacroExpander.expand("{{addvar::list::a}}{{addvar::list::,b}}{{getvar::list}}", scope)
            .let { result -> assertEquals("a,b", result.text) }
        // 数字相加不产生小数尾巴。
        promptMacroExpander.expand("{{addvar::count::2}}{{addvar::count::3}}{{getvar::count}}", scope)
            .let { result -> assertEquals("5", result.text) }
    }

    @Test
    fun randomPicksOneOfCommaSeparatedOptions() {
        val variables = PromptMacroVariables()
        val scope = variables.asScope(MacroScope(emptyMap()))
        val options = setOf("0", "1", "2")

        // 只断言取值落在选项集合内，不断言分布；空选项保留为空串。
        repeat(12) {
            val result = promptMacroExpander.expand("{{random:0,1,2}}", scope)
            assertTrue("unexpected option: ${result.text}", result.text in options)
        }
        assertEquals("", promptMacroExpander.expand("{{random:}}", scope).text)
    }

    @Test
    fun stripTrimMarkersRemovesMarkerWithSurroundingWhitespace() {
        // 酒馆 trim 语义：连同两侧空白与换行一起移除，相邻行直接拼接。
        val text = "第一行\n {{trim}} \n第二行\n{{TRIM}}\n第三行"
        assertEquals("第一行第二行第三行", PromptMacroVariables.stripTrimMarkers(text))
    }

    private fun macroLiteral(value: String) = MacroValue.Literal(value)
}
