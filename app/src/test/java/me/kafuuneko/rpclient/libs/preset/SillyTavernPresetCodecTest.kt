package me.kafuuneko.rpclient.libs.preset

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SillyTavern 预设编解码的兼容性与容错测试。
 *
 * 覆盖真实结构示例、字段缺失、`settings` 嵌套、排序表过滤以及非法 JSON 的失败返回。
 */
class SillyTavernPresetCodecTest {
    @Test
    fun parseRealisticSampleReadsGenerationAndPromptBlocks() {
        val result = SillyTavernPresetCodec.parse(SillyTavernPresetSample.sampleJson)
        val preset = requireNotNull(result.getOrNull())

        // 顶层采样参数按酒馆字段名读取，字符串数字与布尔值都能归一化。
        assertEquals(1f, preset.generation.temperature ?: 0f, 0.0001f)
        assertEquals(0.9f, preset.generation.topP ?: 0f, 0.0001f)
        assertEquals(40, preset.generation.topK)
        assertEquals(1.05f, preset.generation.repetitionPenalty ?: 0f, 0.0001f)
        assertEquals(800, preset.generation.maxTokens)
        assertEquals(8192, preset.generation.maxContext)
        assertEquals(false, preset.generation.wrapInQuotes)
        assertEquals(true, preset.generation.stream)

        // 提示词块保留标识、角色、标记与深度注入信息。
        assertEquals(9, preset.prompts.size)
        val main = preset.prompts.first { it.identifier == "main" }
        assertEquals("Main Prompt", main.name)
        assertEquals("system", main.role)
        assertTrue(main.systemPrompt)
        assertFalse(main.marker)
        assertEquals(0, main.injectionPosition)
        assertEquals(4, main.injectionDepth)
        assertEquals(100, main.injectionOrder)
        assertTrue(main.forbidOverrides)

        val history = preset.prompts.first { it.identifier == "chatHistory" }
        assertTrue(history.marker)

        // 排序表保留角色标识与条目启用状态。
        assertEquals(2, preset.promptOrder.size)
        assertEquals("100000", preset.promptOrder.first().characterId)
        assertEquals(9, preset.promptOrder.first().entries.size)
        assertFalse(preset.promptOrder.first().entries.first { it.identifier == "dialogueExamples" }.enabled)
    }

    @Test
    fun parseMissingFieldsKeepsNullsWithoutFailing() {
        val result = SillyTavernPresetCodec.parse("{}")
        val preset = requireNotNull(result.getOrNull())
        assertNull(preset.name)
        assertNull(preset.generation.temperature)
        assertTrue(preset.prompts.isEmpty())
        assertTrue(preset.promptOrder.isEmpty())
    }

    @Test
    fun parseSettingsNestedStructureIsSupported() {
        val json = """
            {
              "settings": {
                "temperature": "0.7",
                "top_k": "12",
                "wrap_in_quotes": "true",
                "prompts": [
                  {
                    "identifier": "main",
                    "name": "Main",
                    "system_prompt": "true",
                    "role": "system",
                    "content": "nested main prompt"
                  }
                ],
                "prompt_order": [
                  {
                    "character_id": 100000,
                    "order": [ { "identifier": "main", "enabled": true } ]
                  }
                ]
              }
            }
        """.trimIndent()

        val preset = requireNotNull(SillyTavernPresetCodec.parse(json).getOrNull())

        // 嵌套在 settings 内的参数与字符串形式的数字、布尔值都要被正确读取。
        assertEquals(0.7f, preset.generation.temperature ?: 0f, 0.0001f)
        assertEquals(12, preset.generation.topK)
        assertEquals(true, preset.generation.wrapInQuotes)
        assertEquals(1, preset.prompts.size)
        assertTrue(preset.prompts.first().systemPrompt)
        assertEquals(1, preset.promptOrder.size)
    }

    @Test
    fun resolveOrderedPromptsSortsByOrderAndFiltersDisabledEntries() {
        val json = """
            {
              "prompts": [
                { "identifier": "a", "name": "A", "content": "a" },
                { "identifier": "b", "name": "B", "content": "b" },
                { "identifier": "c", "name": "C", "content": "c" }
              ],
              "prompt_order": [
                {
                  "character_id": 100000,
                  "order": [
                    { "identifier": "c", "enabled": true },
                    { "identifier": "a", "enabled": false },
                    { "identifier": "b", "enabled": true }
                  ]
                }
              ]
            }
        """.trimIndent()

        val preset = requireNotNull(SillyTavernPresetCodec.parse(json).getOrNull())

        // 排序表顺序优先，禁用的条目被过滤，未消费的块按原顺序补在末尾。
        val identifiers = SillyTavernPresetCodec.resolveOrderedPrompts(preset).map { it.identifier }
        assertEquals(listOf("c", "b", "a"), identifiers)
    }

    @Test
    fun invalidJsonReturnsFailureInsteadOfThrowing() {
        val result = SillyTavernPresetCodec.parse("{ not json")
        assertTrue(result.isFailure)
        assertNotNull(result.exceptionOrNull())
    }

    @Test
    fun toPromptBindingsMapsBuiltInAndCustomBlocks() {
        val preset = requireNotNull(
            SillyTavernPresetCodec.parse(SillyTavernPresetSample.sampleJson).getOrNull(),
        )

        val draft = SillyTavernPresetCodec.toPromptBindings(preset)

        // 主提示词由多个系统提示词块按顺序以空行拼接。
        val mainPrompt = requireNotNull(draft.mainPrompt)
        assertTrue(mainPrompt.contains("Write {{char}}'s next reply"))
        assertTrue(mainPrompt.contains("Keep the tone consistent"))
        assertTrue(mainPrompt.contains("\n\n"))

        // 越狱块、历史后置指令与世界书格式各自独立输出。
        assertTrue(draft.jailbreak?.contains("Follow the role-play instructions") == true)
        assertTrue(
            draft.postHistoryInstructions?.contains("Reply in the established style") == true,
        )
        assertEquals("{0}", draft.worldInfoFormat)

        // 无法映射到内置类型的自定义块单独收集，供后续导入界面处理。
        assertEquals(1, draft.customBlocks.size)
        assertEquals("6cc1e13d-46fc-43f2-99d9-6b9e3b5f8330", draft.customBlocks.first().identifier)
    }

    @Test
    fun parseAgentTavernPresetReadsNestedPresetObject() {
        val json = """
            {
              "format": "agent-tavern-preset",
              "version": 1,
              "preset": {
                "name": "仓鼠之神",
                "params": { "temperature": 1, "topP": 1, "maxTokens": 32000, "maxContext": 2000000 },
                "prompts": [
                  { "id": "jailbreak", "name": "变量", "role": "system", "enabled": true,
                    "content": "{{setvar::a::1}}" },
                  { "id": "uuid-1", "name": "字数设置", "role": "system", "enabled": true,
                    "content": "字数要求" },
                  { "id": "uuid-2", "name": "废弃", "role": "system", "enabled": false,
                    "content": "不应出现" },
                  { "id": "chatHistory", "name": "Chat History", "marker": true, "enabled": true },
                  { "id": "uuid-3", "name": "核心指令", "role": "system", "enabled": true,
                    "content": "历史后指令" }
                ],
                "regexScripts": [
                  { "id": "r1", "scriptName": "包裹", "findRegex": "(.*)", "replaceString": "<$1>",
                    "placement": "[1]", "disabled": "False", "maxDepth": "1", "minDepth": "None" }
                ]
              }
            }
        """.trimIndent()

        val preset = requireNotNull(SillyTavernPresetCodec.parse(json).getOrNull())

        // 名称与采样参数从 preset 子对象读取，驼峰参数名与官方蛇形命名等效。
        assertEquals("仓鼠之神", preset.name)
        assertEquals(32000, preset.generation.maxTokens)
        assertEquals(2000000, preset.generation.maxContext)
        assertEquals(1f, preset.generation.temperature ?: 0f, 0.0001f)
        assertEquals(5, preset.prompts.size)

        // 无排序表时按块自身开关过滤，禁用块不参与排序输出。
        val ordered = SillyTavernPresetCodec.resolveOrderedPrompts(preset)
        assertEquals(
            listOf("jailbreak", "uuid-1", "chatHistory", "uuid-3"),
            ordered.map { it.identifier },
        )

        val draft = SillyTavernPresetCodec.toPromptBindings(preset)

        // Chat History 标记之前的内容进入主提示词，标记之后的内容进入历史后指令。
        assertTrue(draft.mainPrompt?.contains("{{setvar::a::1}}") == true)
        assertTrue(draft.mainPrompt?.contains("字数要求") == true)
        assertFalse(draft.mainPrompt?.contains("不应出现") == true)
        assertTrue(draft.postHistoryInstructions?.contains("历史后指令") == true)
        assertEquals("{{setvar::a::1}}", draft.jailbreak)
        assertEquals(1, draft.regexScripts.size)
    }

    @Test
    fun presetEntriesPreserveOrderEnabledStateAndRoundTrip() {
        val preset = SillyTavernPresetCodec.parse(SillyTavernPresetSample.sampleJson).getOrNull()!!
        val entries = SillyTavernPresetCodec.toPresetEntries(preset)

        // 全量条目按排序表输出，禁用项同样占位保持顺序稳定。
        assertEquals(preset.prompts.size, entries.size)
        assertEquals("main", entries.first().identifier)
        val dialogue = entries.first { it.identifier == "dialogueExamples" }
        assertFalse(dialogue.enabled)
        // 快照可无损序列化往返，编辑页按此恢复。
        assertEquals(entries, StPresetEntryCodec.fromJson(StPresetEntryCodec.toJson(entries)))
    }

    @Test
    fun recomputeBindingsSplitsAtMarkerAndHonorsEntryToggles() {
        val preset = SillyTavernPresetCodec.parse(SillyTavernPresetSample.sampleJson).getOrNull()!!
        val entries = SillyTavernPresetCodec.toPresetEntries(preset)
        val bindings = SillyTavernPresetCodec.recomputeBindings(entries)
        assertNotNull(bindings.mainPrompt)
        assertTrue(bindings.mainPrompt!!.contains("Write {{char}}'s next reply"))

        // 关掉 main 后重算，主提示词不再包含其正文；历史后指令照常输出。
        val toggled = entries.map { entry ->
            if (entry.identifier == "main") entry.copy(enabled = false) else entry
        }
        val after = SillyTavernPresetCodec.recomputeBindings(toggled)
        assertFalse(after.mainPrompt?.contains("Write {{char}}'s next reply") == true)
    }

    @Test
    fun mainPromptFreezesRandomMacroWhilePostHistoryKeepsIt() {
        val source = """
            {
              "prompts": [
                {"identifier": "main", "name": "Main", "role": "system",
                 "content": "开{{random:a,b,c}}关"},
                {"identifier": "chatHistory", "name": "Chat History", "marker": true,
                 "role": "system", "content": ""},
                {"identifier": "post_history_instructions", "name": "PHI", "role": "system",
                 "content": "后{{random:x,y}}缀"}
              ],
              "prompt_order": [
                {"character_id": "100000", "order": [
                  {"identifier": "main", "enabled": true},
                  {"identifier": "chatHistory", "enabled": true},
                  {"identifier": "post_history_instructions", "enabled": true}
                ]}
              ]
            }
        """.trimIndent()
        val preset = SillyTavernPresetCodec.parse(source).getOrNull()!!
        val draft = SillyTavernPresetCodec.toPromptBindings(preset)

        // 主提示词位于前缀缓存区：随机宏在导入时冻结为一次取值，不再每轮重摇。
        val main = draft.mainPrompt.orEmpty()
        assertFalse(main.contains("{{random"))
        assertTrue(main.startsWith("开") && main.endsWith("关") && main.length == 3)
        // 历史后指令不在前缀区，随机宏保持每轮生效。
        assertTrue(draft.postHistoryInstructions.orEmpty().contains("{{random"))
    }
}
