package me.kafuuneko.rpclient.libs.preset

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 宏目录、宏调用解析与宏包编解码测试。
 *
 * 覆盖大小写不敏感查找、多种参数写法、非宏文本拒绝以及宏包 JSON 的解析与回写。
 */
class MacroCatalogTest {
    @Test
    fun findMatchesMacroNamesCaseInsensitively() {
        val spec = requireNotNull(MacroCatalog.find("charPrompt"))
        assertEquals(MacroCategory.Character, spec.category)
        assertFalse(spec.requiresArgument)

        // 酒馆宏名大小写不敏感，User 与 user 应命中同一条声明。
        assertEquals(MacroCatalog.find("user"), MacroCatalog.find("USER"))
        assertNull(MacroCatalog.find("notARealMacro"))
    }

    @Test
    fun allMacrosCoverDocumentedCategories() {
        val categories = MacroCatalog.all.map { it.category }.toSet()
        assertEquals(MacroCategory.entries.toSet(), categories)
        assertTrue(MacroCatalog.all.all { it.description.isNotBlank() })
    }

    @Test
    fun parseInvocationHandlesArgumentForms() {
        assertEquals(
            MacroInvocation("char", emptyList()),
            MacroCatalog.parseInvocation("{{char}}"),
        )
        assertEquals(
            MacroInvocation("random", listOf("red", "green", "blue")),
            MacroCatalog.parseInvocation("{{random::red::green::blue}}"),
        )
        assertEquals(
            MacroInvocation("roll", listOf("1d6")),
            MacroCatalog.parseInvocation("{{roll:1d6}}"),
        )
        assertEquals(
            MacroInvocation("getvar", listOf("mood")),
            MacroCatalog.parseInvocation("{{getvar mood}}"),
        )
        assertEquals(
            MacroInvocation("setvar", listOf("x", "hello world")),
            MacroCatalog.parseInvocation("  {{ setvar :: x :: hello world }}  "),
        )

        // 注释宏名称固定为双斜线，正文作为唯一参数保留。
        assertEquals(
            MacroInvocation(MacroCatalog.COMMENT_MACRO_NAME, listOf("说明")),
            MacroCatalog.parseInvocation("{{// 说明}}"),
        )
    }

    @Test
    fun parseInvocationRejectsNonMacroText() {
        assertNull(MacroCatalog.parseInvocation("char"))
        assertNull(MacroCatalog.parseInvocation("{{}}"))
        assertNull(MacroCatalog.parseInvocation("{{ }}"))
    }

    @Test
    fun macroPackParsesStandardMappingAndRoundTrips() {
        val result = MacroPackCodec.parse(
            """{"name":"测试包","macros":{"greeting":"Hello {{user}}","tone":"warm"}}""",
        )
        val pack = requireNotNull(result.getOrNull())
        assertEquals("测试包", pack.name)
        assertEquals("Hello {{user}}", pack.macros["greeting"])
        assertEquals(2, pack.macros.size)

        // 回写后再解析，名称与宏表应保持一致。
        val reparsed = requireNotNull(MacroPackCodec.parse(MacroPackCodec.toJson(pack)).getOrNull())
        assertEquals(pack, reparsed)
    }

    @Test
    fun macroPackParsesTemplateArrayAndRootFallback() {
        val arrayPack = requireNotNull(
            MacroPackCodec.parse(
                """{"name":"数组包","macros":[{"name":"a","content":"A"},{"identifier":"b","value":"B"}]}""",
            ).getOrNull(),
        )
        assertEquals(mapOf("a" to "A", "b" to "B"), arrayPack.macros)

        // 没有标准容器时，根节点的字符串字段被视为宏，元信息字段被忽略。
        val rootPack = requireNotNull(
            MacroPackCodec.parse("""{"name":"根包","one":"1","two":"2"}""").getOrNull(),
        )
        assertEquals(mapOf("one" to "1", "two" to "2"), rootPack.macros)
    }

    @Test
    fun macroPackRejectsInvalidJson() {
        assertTrue(MacroPackCodec.parse("{ broken").isFailure)
    }
}
