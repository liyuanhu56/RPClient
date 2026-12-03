package me.kafuuneko.rpclient.libs.regex

import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RegexScriptCodecTest {
    private val codec = RegexScriptCodec(Gson())

    @Test
    fun sillyTavernScriptRoundTripsKnownAndUnknownFields() {
        val json = """
            [{
              "id":"one",
              "scriptName":"Test",
              "findRegex":"/foo/gi",
              "replaceString":"bar",
              "trimStrings":["x"],
              "placement":[1,2],
              "disabled":false,
              "markdownOnly":true,
              "promptOnly":false,
              "runOnEdit":true,
              "substituteRegex":2,
              "minDepth":1,
              "maxDepth":4,
              "custom":{"kept":true}
            }]
        """.trimIndent()

        val output =
            JsonParser.parseString(codec.toJson(codec.parseList(json))).asJsonArray[0].asJsonObject

        assertEquals("one", output["id"].asString)
        assertEquals(2, output["substituteRegex"].asInt)
        assertTrue(output["custom"].asJsonObject["kept"].asBoolean)
    }

    @Test
    fun agentTavernStringTypedFieldsAreCoerced() {
        val json = """
            [{
              "id":"r1",
              "scriptName":"包裹最新指示",
              "findRegex":"^([\\s\\S]*)$",
              "replaceString":"<最新互动>\n$1\n</最新互动>",
              "trimStrings":"[]",
              "placement":"[1]",
              "disabled":"False",
              "markdownOnly":"False",
              "promptOnly":"True",
              "runOnEdit":"True",
              "substituteRegex":"0",
              "minDepth":"None",
              "maxDepth":"1"
            }]
        """.trimIndent()

        val script = codec.parseList(json).single()

        // 分支预设把布尔、整数与数组导出为字符串，解析时按语义归一化。
        assertEquals("包裹最新指示", script.scriptName)
        assertEquals(listOf(1), script.placement)
        assertEquals(false, script.disabled)
        assertEquals(true, script.promptOnly)
        assertEquals(true, script.runOnEdit)
        assertEquals(0, script.substituteRegex)
        assertEquals(null, script.minDepth)
        assertEquals(1, script.maxDepth)
        assertEquals(emptyList<String>(), script.trimStrings)
    }
}
