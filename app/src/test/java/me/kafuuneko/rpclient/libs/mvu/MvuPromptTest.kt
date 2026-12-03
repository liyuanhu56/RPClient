package me.kafuuneko.rpclient.libs.mvu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** MVU 提示词片段构建测试。 */
class MvuPromptTest {
    /** 空标题或空变量时不应注入任何内容。 */
    @Test
    fun buildInjection_returnsEmptyForBlankInput() {
        assertEquals("", MvuPrompt.buildInjection("""{"好感度":1}""", "   "))
        assertEquals("", MvuPrompt.buildInjection("{}", "当前变量"))
        assertEquals("", MvuPrompt.buildInjection("不是 JSON", "当前变量"))
    }

    /** 有变量时输出标题加 YAML 风格清单，并遵守字符预算。 */
    @Test
    fun buildInjection_rendersHeaderAndListing() {
        val injection = MvuPrompt.buildInjection("""{"好感度":30}""", "当前变量", 200)

        assertTrue(injection.startsWith("当前变量"))
        assertTrue(injection.contains("好感度: 30"))
        assertTrue(injection.length <= 200)
    }

    /** 规则说明必须包含可直接照抄的更新块协议。 */
    @Test
    fun rulesText_containsUpdateProtocol() {
        val rules = MvuPrompt.rulesText()

        assertTrue(rules.contains("<UpdateVariable>"))
        assertTrue(rules.contains("<JSONPatch>"))
        assertTrue(rules.contains("\"op\""))
        assertTrue(rules.contains("replace"))
        assertTrue(rules.contains("remove"))
    }
}
