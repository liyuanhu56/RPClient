package me.kafuuneko.rpclient.libs.mvu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** MVU 消息解析器的协议兼容与容错测试。 */
class MvuParserTest {
    /** UpdateVariable 里的 JSON Patch 必须解析成有序指令，并清理掉整段标签。 */
    @Test
    fun parseAssistantMessage_parsesJsonPatchAndCleansBlock() {
        val message = """
            她微笑着点了点头。

            <UpdateVariable>
            <Analysis>好感度上升</Analysis>
            <JSONPatch>
            [{"op": "replace", "path": "/人物/好感度", "value": 30},
             {"op": "replace", "path": "/背包/1", "value": "盾牌"},
             {"op": "remove", "path": "/状态"}]
            </JSONPatch>
            </UpdateVariable>
        """.trimIndent()

        val result = MvuParser.parseAssistantMessage(message)

        assertEquals(3, result.updates.size)
        assertEquals(MvuUpdateKind.Set, result.updates[0].kind)
        assertEquals("/人物/好感度", result.updates[0].path)
        assertEquals("30", result.updates[0].value)
        assertEquals(MvuUpdateKind.Set, result.updates[1].kind)
        assertEquals("/背包/1", result.updates[1].path)
        assertEquals("\"盾牌\"", result.updates[1].value)
        assertEquals(MvuUpdateKind.Remove, result.updates[2].kind)
        assertEquals("/状态", result.updates[2].path)
        assertNull(result.updates[2].value)
        assertTrue(result.errors.isEmpty())
        assertEquals("她微笑着点了点头。", result.cleanedText.trim())
    }

    /** 路径转义与根路径必须被规范化，坏数据只影响自身。 */
    @Test
    fun parseJsonPatch_normalizesEscapedAndRootPaths() {
        val payload = """[{"op":"replace","path":"/a~1b","value":1},
            {"op":"replace","path":"/","value":{"x":1}}]""".trimIndent()

        val updates = MvuParser.parseJsonPatch(payload)

        assertEquals(2, updates.size)
        assertEquals("/a~1b", updates[0].path)
        assertEquals("/", updates[1].path)
    }

    /** YAML 变量块要支持嵌套、列表与注释，行尾注释只作为说明保留。 */
    @Test
    fun parseAssistantMessage_parsesNestedYamlBlock() {
        val message = """
            ```yaml
            角色:
              姓名: 小明
              年龄: 18
            背包:
              - 剑
              - 盾
            ```
        """.trimIndent()

        val result = MvuParser.parseAssistantMessage(message)

        assertEquals(3, result.updates.size)
        assertEquals("/角色/姓名", result.updates[0].path)
        assertEquals("\"小明\"", result.updates[0].value)
        assertEquals("/角色/年龄", result.updates[1].path)
        assertEquals("18", result.updates[1].value)
        assertEquals("/背包", result.updates[2].path)
        assertEquals("[\"剑\",\"盾\"]", result.updates[2].value)
        assertTrue(result.cleanedText.isBlank())
    }

    /** YAML 简化运算符要映射成数值运算，未知写法退化为赋值。 */
    @Test
    fun parseAssistantMessage_mapsYamlOperators() {
        val message = """
            ```yaml
            好感度+::5
            理智-::3
            倍率*::2
            姓名: 小明
            ```
        """.trimIndent()

        val result = MvuParser.parseAssistantMessage(message)

        assertEquals(4, result.updates.size)
        assertEquals(MvuUpdateKind.Increment, result.updates[0].kind)
        assertEquals("/好感度", result.updates[0].path)
        assertEquals("5", result.updates[0].value)
        assertEquals(MvuUpdateKind.Decrement, result.updates[1].kind)
        assertEquals("3", result.updates[1].value)
        assertEquals(MvuUpdateKind.Multiply, result.updates[2].kind)
        assertEquals("2", result.updates[2].value)
        assertEquals(MvuUpdateKind.Set, result.updates[3].kind)
        assertEquals("\"小明\"", result.updates[3].value)
    }

    /** initvar 要展平成路径并保留同行注释说明。 */
    @Test
    fun parseInitVariables_flattensNestedYamlWithDescription() {
        val text = """
            <initvar>
            角色:
              姓名: 小明  # 角色姓名
              年龄: 18
            好感度: 0
            背包:
              - 剑
            </initvar>
        """.trimIndent()

        val variables = MvuParser.parseInitVariables(text)

        assertEquals(4, variables.size)
        assertEquals("/角色/姓名", variables[0].path)
        assertEquals("\"小明\"", variables[0].value)
        assertEquals("角色姓名", variables[0].description)
        assertEquals("/角色/年龄", variables[1].path)
        assertEquals("18", variables[1].value)
        assertNull(variables[1].description)
        assertEquals("/好感度", variables[2].path)
        assertEquals("0", variables[2].value)
        assertEquals("/背包", variables[3].path)
        assertEquals("[\"剑\"]", variables[3].value)
    }

    /** 没有标签的纯 YAML 也要能解析成初始变量。 */
    @Test
    fun parseInitVariables_acceptsPlainYaml() {
        val variables = MvuParser.parseInitVariables("好感度: 10\n人物:\n  姓名: 小明")

        assertEquals(2, variables.size)
        assertEquals("/好感度", variables[0].path)
        assertEquals("/人物/姓名", variables[1].path)
    }

    /** 普通正文与普通代码块不能被误删。 */
    @Test
    fun parseAssistantMessage_keepsOrdinaryContent() {
        val message = """
            她递过来一张纸条，上面只写着“记得赴约”。

            ```kotlin
            val affection = 30
            ```

            谢谢。
        """.trimIndent()

        val result = MvuParser.parseAssistantMessage(message)

        assertEquals(message, result.cleanedText)
        assertTrue(result.updates.isEmpty())
    }

    /** JSON 代码块里的补丁要被消费，普通 JSON 数据块保留。 */
    @Test
    fun parseAssistantMessage_consumesPatchJsonFenceOnly() {
        val patchMessage = """
            ```json
            [{"op": "replace", "path": "/好感度", "value": 5}]
            ```
        """.trimIndent()
        val plainMessage = """
            ```json
            {"title": "普通数据"}
            ```
        """.trimIndent()

        val patchResult = MvuParser.parseAssistantMessage(patchMessage)
        val plainResult = MvuParser.parseAssistantMessage(plainMessage)

        assertEquals(1, patchResult.updates.size)
        assertEquals("/好感度", patchResult.updates[0].path)
        assertTrue(patchResult.cleanedText.isBlank())
        assertTrue(plainResult.updates.isEmpty())
        assertTrue(plainResult.cleanedText.contains("普通数据"))
    }

    /** 补丁文本前后允许有说明文字，无法解析时返回空列表而不是抛异常。 */
    @Test
    fun parseJsonPatch_toleratesSurroundingText() {
        val text = """说明：[{"op":"replace","path":"/a","value":1}] 完毕"""

        val updates = MvuParser.parseJsonPatch(text)

        assertEquals(1, updates.size)
        assertEquals("/a", updates[0].path)
        assertTrue(MvuParser.parseJsonPatch("这里没有任何补丁").isEmpty())
        assertTrue(MvuParser.parseJsonPatch("[{\"op\":\"replace\"").isEmpty())
    }

    /** 未知操作符退化为赋值并记录原因，不能让整条消息失败。 */
    @Test
    fun parseAssistantMessage_reportsUnknownOp() {
        val message = "<UpdateVariable><JSONPatch>" +
            """[{"op":"frobnicate","path":"/a","value":1}]""" +
            "</JSONPatch></UpdateVariable>"

        val result = MvuParser.parseAssistantMessage(message)

        assertEquals(1, result.updates.size)
        assertEquals(MvuUpdateKind.Set, result.updates[0].kind)
        assertTrue(result.errors.isNotEmpty())
    }

    /** 省略 JSONPatch 标签时，块内数组与 YAML 简写都要能解析。 */
    @Test
    fun parseAssistantMessage_parsesUntaggedUpdateBlock() {
        val arrayMessage = "<UpdateVariable>" +
            """[{"op":"replace","path":"/好感度","value":7}]""" +
            "</UpdateVariable>"
        val yamlMessage = "<UpdateVariable>\n好感度+::5\n</UpdateVariable>"

        val arrayResult = MvuParser.parseAssistantMessage(arrayMessage)
        val yamlResult = MvuParser.parseAssistantMessage(yamlMessage)

        assertEquals(1, arrayResult.updates.size)
        assertEquals("/好感度", arrayResult.updates[0].path)
        assertEquals(MvuUpdateKind.Increment, yamlResult.updates[0].kind)
        assertEquals("/好感度", yamlResult.updates[0].path)
        assertEquals("5", yamlResult.updates[0].value)
    }

    /** add 与 insert 分别按覆盖和插入语义映射，push 映射为追加。 */
    @Test
    fun parseJsonPatch_mapsAddInsertAndPushOps() {
        val payload = """[
            {"op": "add", "path": "/新字段", "value": 1},
            {"op": "insert", "path": "/背包/0", "value": "剑"},
            {"op": "push", "path": "/背包", "value": "盾"}
        ]"""

        val updates = MvuParser.parseJsonPatch(payload)

        assertEquals(3, updates.size)
        assertEquals(MvuUpdateKind.Set, updates[0].kind)
        assertEquals("/新字段", updates[0].path)
        assertEquals(MvuUpdateKind.Add, updates[1].kind)
        assertEquals("/背包/0", updates[1].path)
        assertEquals(MvuUpdateKind.Append, updates[2].kind)
    }

    /** 未闭合的更新块无法安全切除，只记录原因并保留正文。 */
    @Test
    fun parseAssistantMessage_reportsUnclosedBlock() {
        val message = "正文\n<UpdateVariable>\n<JSONPatch>" +
            """[{"op":"replace","path":"/a","value":1}]"""

        val result = MvuParser.parseAssistantMessage(message)

        // 未闭合块多为回复截断产物，正文只保留闭合标签之前的内容，避免裸 JSON 回显。
        assertEquals("正文", result.cleanedText.trim())
        assertTrue(result.errors.any { error -> error.contains("not closed") })
    }

    /** new_variable 属于初始化内容，解析后要从正文中移除。 */
    @Test
    fun parseAssistantMessage_parsesNewVariableBlock() {
        val message = """
            <new_variable>
            好感度: 10
            </new_variable>
            正文继续。
        """.trimIndent()

        val result = MvuParser.parseAssistantMessage(message)

        assertEquals(1, result.initVariables.size)
        assertEquals("/好感度", result.initVariables[0].path)
        assertEquals("10", result.initVariables[0].value)
        assertEquals("正文继续。", result.cleanedText.trim())
    }

    @Test
    fun parseAssistantMessage_stripsTruncatedUpdateVariableBlock() {
        val message = "夜色渐深。<UpdateVariable>\n<Analysis>初始化</Analysis>\n<JSONPatch>\n[" +
            "{ \"op\": \"replace\", \"path\": \"/主角/姓名\", \"value\": \"未知\" },"
        val result = MvuParser.parseAssistantMessage(message)

        assertEquals("夜色渐深。", result.cleanedText.trim())
        assert(result.errors.isNotEmpty())
    }

    @Test
    fun parseAssistantMessage_keepsClosedBlocksParsingWhenLaterBlockTruncated() {
        val message = "<UpdateVariable><JSONPatch>[{ \"op\": \"replace\", \"path\": \"/主角/生命\", \"value\": 100 }]" +
            "</JSONPatch></UpdateVariable>\n正文结束。<UpdateVariable><JSONPatch>[{ \"op\": \"replace\", \"path\": \"/主角"
        val result = MvuParser.parseAssistantMessage(message)

        assertEquals(1, result.updates.size)
        assertEquals("正文结束。", result.cleanedText.trim())
    }

    @Test
    fun parseAssistantMessage_blankAfterCleaningWhenOnlyTruncatedBlock() {
        val message = "<UpdateVariable>\n<JSONPatch>\n[{ \"op\": \"replace\", \"path\": \"/主角"
        val result = MvuParser.parseAssistantMessage(message)

        assertEquals("", result.cleanedText.trim())
    }

    /** 聊天兼容合并格式的思考块标记。 */
    private val thinkOpen = "<think>"
    private val thinkClose = "</think>"

    /** 思考块里排练的未闭合 UpdateVariable 标签不能触发截断，闭合思考与正文必须原样保留。 */
    @Test
    fun parseAssistantMessage_ignoresRehearsedTagsInsideThinking() {
        val message = thinkOpen + "\n先写正文，最后一行是<StatusPlaceHolderImpl/>，\n" +
            "注意变量更新——最后加<UpdateVariable>块，也可以更新主角。\n" + thinkClose + "\n\n" +
            "正文第一段。\n\n<StatusPlaceHolderImpl/>"
        val result = MvuParser.parseAssistantMessage(message)

        assertTrue(result.errors.isEmpty())
        assertEquals(message, result.cleanedText)
    }

    /** 真实故障形态：思考里排练未闭合开标签、正文无变量块，正文绝不能被未闭合切除逻辑吃掉。 */
    @Test
    fun parseAssistantMessage_thinkRehearsalWithoutBodyBlockKeepsBody() {
        val message = thinkOpen + "\n输出结构强调：正文 → <UpdateVariable>变量更新 → <StatusPlaceHolderImpl/>\n" +
            "还要注意字数在1000到3000之间，分环境、动作、对话推进。\n" + thinkClose + "\n\n" +
            "【时间】：丑时初刻\n【地点】：城南小院·卧房内\n\n我坐了起来，月光落在她肩上。\n\n<StatusPlaceHolderImpl/>"
        val result = MvuParser.parseAssistantMessage(message)

        assertTrue(result.errors.isEmpty())
        assertEquals(message, result.cleanedText)
    }

    /** 思考块外的真实未闭合块仍要切除到结尾，思考块与之前的正文保持不动。 */
    @Test
    fun parseAssistantMessage_stillStripsRealUnclosedBlockOutsideThinking() {
        val message = thinkOpen + "\n排练：<UpdateVariable>块不能吃正文\n" + thinkClose +
            "\n\n正文内容。\n\n<UpdateVariable>{\"op\":\"replace\""
        val result = MvuParser.parseAssistantMessage(message)

        assertEquals(1, result.errors.size)
        assertTrue(!result.cleanedText.contains("{\"op\":\"replace\""))
        assertTrue(result.cleanedText.contains("正文内容。"))
        assertTrue(result.cleanedText.contains(thinkOpen))
    }

    /** 思考块内排练的闭合块按原样保留在思考文本里，不解析；块外真实闭合块照常解析并移除。 */
    @Test
    fun parseAssistantMessage_skipsClosedRehearsalBlockInsideThinking() {
        val message = thinkOpen + "\n排练结构：<UpdateVariable><JSONPatch>[{ \"op\": \"replace\", \"path\": \"/思考\", \"value\": 1 }]" +
            "</JSONPatch></UpdateVariable>\n" + thinkClose + "\n\n正文。\n\n<UpdateVariable><JSONPatch>" +
            "[{ \"op\": \"replace\", \"path\": \"/主角/好感度\", \"value\": 5 }]</JSONPatch></UpdateVariable>"
        val result = MvuParser.parseAssistantMessage(message)

        assertEquals(1, result.updates.size)
        assertEquals("/主角/好感度", result.updates[0].path)
        assertTrue(result.cleanedText.contains(thinkOpen))
        assertTrue(result.cleanedText.contains("正文。"))
        // 正文侧真实块已移除，思考内排练块原样保留
        assertTrue(!result.cleanedText.contains("好感度"))
    }

    /**
     * 思考里的排练开标签与正文里的收尾标签会跨块配对（正文漏写开标签的真实案例），
     * 惰性匹配一旦当作一个块，就会把闭合思考与整段正文连成一段全部吞掉。
     */
    @Test
    fun parseAssistantMessage_rejectsCrossThinkingBlockPairing() {
        val message = thinkOpen + "\n先输出 <UpdateVariable> 变量更新，注意格式。\n" + thinkClose +
            "\n\n正文第一段。\n\n" +
            "<JSONPatch>[{ \"op\": \"replace\", \"path\": \"/主角/好感度\", \"value\": 5 }]</JSONPatch></UpdateVariable>"
        val result = MvuParser.parseAssistantMessage(message)

        assertEquals(1, result.updates.size)
        assertEquals("/主角/好感度", result.updates[0].path)
        assertTrue(result.cleanedText.contains("正文第一段。"))
        assertTrue(result.cleanedText.contains(thinkOpen))
        assertTrue(!result.cleanedText.contains("JSONPatch"))
        assertTrue(!result.cleanedText.contains("</UpdateVariable"))
    }

    /** 历史 AINS 合并格式兼容：思考里的排练标签同样要被掩码保护。 */
    @Test
    fun parseAssistantMessage_ainsLegacyThinkingStillMasked() {
        val message = "AINS\n排练：<UpdateVariable>块\n}\n\n正文内容。"
        val result = MvuParser.parseAssistantMessage(message)

        assertTrue(result.errors.isEmpty())
        assertEquals(message, result.cleanedText)
    }
}
