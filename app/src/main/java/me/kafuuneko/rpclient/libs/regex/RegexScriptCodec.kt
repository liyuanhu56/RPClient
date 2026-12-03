package me.kafuuneko.rpclient.libs.regex

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive

/**
 * SillyTavern Regex 脚本 JSON 编解码器。
 *
 * 解析时保存完整原始对象，序列化时只覆盖当前模型认识的字段，从而保留第三方扩展字段。
 */
class RegexScriptCodec(
    private val mGson: Gson
) {
    /**
     * 从角色扩展中提取 Regex 脚本，并返回移除已识别字段后的扩展 JSON。
     *
     * 无法解析的扩展保持原样，避免迁移或角色编辑误删第三方数据。
     */
    fun extractFromCharacterExtensions(json: String): RegexExtensionsExtraction {
        val extensions = runCatching {
            JsonParser.parseString(json).asJsonObject.deepCopy()
        }.getOrNull() ?: return RegexExtensionsExtraction(
            scripts = emptyList(),
            extensionsJson = json,
            hadRegexScripts = false,
        )
        val regexElement = extensions.remove(REGEX_SCRIPTS_KEY)
        val scripts = regexElement
            ?.takeIf { it.isJsonArray }
            ?.let { parseList(mGson.toJson(it)) }
            .orEmpty()
        return RegexExtensionsExtraction(
            scripts = scripts,
            extensionsJson = mGson.toJson(extensions),
            hadRegexScripts = regexElement != null,
        )
    }

    /** 将 Room 中的角色脚本临时注入扩展 JSON，供角色卡导出使用。 */
    fun injectIntoCharacterExtensions(
        json: String,
        scripts: List<RegexScript>,
    ): String {
        val extensions = runCatching {
            JsonParser.parseString(json).asJsonObject.deepCopy()
        }.getOrDefault(JsonObject())
        extensions.add(
            REGEX_SCRIPTS_KEY,
            JsonParser.parseString(toJson(scripts)).asJsonArray,
        )
        return mGson.toJson(extensions)
    }

    /** 解析脚本数组；为兼容手工文件，也接受单个脚本对象。 */
    fun parseList(json: String): List<RegexScript> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val root = JsonParser.parseString(json)
            val array = when {
                root.isJsonArray -> root.asJsonArray
                root.isJsonObject -> JsonArray().apply { add(root) }
                else -> JsonArray()
            }
            array.mapNotNull { element ->
                element.takeIf { element -> element.isJsonObject }?.asJsonObject?.toScript()
            }
        }.getOrDefault(emptyList())
    }

    /** 将脚本列表导出为 SillyTavern 兼容数组，可选人类可读格式。 */
    fun toJson(scripts: List<RegexScript>, pretty: Boolean = false): String {
        val array = JsonArray()
        scripts.forEach { array.add(it.toJsonObject()) }
        return if (pretty) {
            mGson
                .newBuilder()
                .setPrettyPrinting()
                .create()
                .toJson(array)
        } else {
            mGson.toJson(array)
        }
    }

    /** 将 JSON 对象映射为领域模型，并保存原对象供后续无损导出。 */
    private fun JsonObject.toScript(): RegexScript {
        return RegexScript(
            id = optString("id"),
            scriptName = optString("scriptName"),
            findRegex = optString("findRegex"),
            replaceString = optString("replaceString"),
            trimStrings = optStringArray("trimStrings"),
            placement = optIntArray("placement"),
            disabled = optBoolean("disabled"),
            markdownOnly = optBoolean("markdownOnly"),
            promptOnly = optBoolean("promptOnly"),
            runOnEdit = optBoolean("runOnEdit"),
            substituteRegex = optInt("substituteRegex", RegexFindMacroMode.Disabled.value),
            minDepth = optNullableInt("minDepth"),
            maxDepth = optNullableInt("maxDepth"),
            rawJson = mGson.toJson(this),
        )
    }

    /** 在原始 JSON 上覆盖已知字段，避免编辑后丢失未知扩展。 */
    private fun RegexScript.toJsonObject(): JsonObject {
        val output = runCatching {
            JsonParser.parseString(rawJson).asJsonObject.deepCopy()
        }.getOrDefault(JsonObject())
        output.addProperty("id", id)
        output.addProperty("scriptName", scriptName)
        output.addProperty("findRegex", findRegex)
        output.addProperty("replaceString", replaceString)
        output.add("trimStrings", JsonArray().apply { trimStrings.forEach(::add) })
        output.add("placement", JsonArray().apply { placement.forEach(::add) })
        output.addProperty("disabled", disabled)
        output.addProperty("markdownOnly", markdownOnly)
        output.addProperty("promptOnly", promptOnly)
        output.addProperty("runOnEdit", runOnEdit)
        output.addProperty("substituteRegex", substituteRegex)
        if (minDepth == null) output.add("minDepth", null) else output.addProperty(
            "minDepth",
            minDepth
        )
        if (maxDepth == null) output.add("maxDepth", null) else output.addProperty(
            "maxDepth",
            maxDepth
        )
        return output
    }

    private fun JsonObject.optString(name: String): String =
        get(name)?.takeIf { !it.isJsonNull }?.asString.orEmpty()

    /**
     * 读取布尔值并兼容分支预设导出的字符串写法。
     *
     * agent-tavern-preset 把开关导出为 "True" / "False" 字符串，官方预设使用原生布尔。
     */
    private fun JsonObject.optBoolean(name: String): Boolean =
        when (val element = get(name)?.takeIf { value -> !value.isJsonNull }) {
            null -> false
            is JsonPrimitive -> when {
                element.isBoolean -> element.asBoolean
                element.isString -> element.asString.trim().equals("true", ignoreCase = true)
                else -> runCatching { element.asBoolean }.getOrDefault(false)
            }

            else -> runCatching { element.asBoolean }.getOrDefault(false)
        }

    /** 读取整数值，兼容 "0" 这类字符串数字；"None" 等占位文本回落到默认值。 */
    private fun JsonObject.optInt(name: String, default: Int): Int =
        optNullableInt(name) ?: default

    /** 读取可空整数，兼容字符串数字与分支预设表示缺失的 "None" 占位。 */
    private fun JsonObject.optNullableInt(name: String): Int? =
        when (val element = get(name)?.takeIf { value -> !value.isJsonNull }) {
            null -> null
            is JsonPrimitive -> when {
                element.isNumber -> runCatching { element.asInt }.getOrNull()
                element.isString -> element.asString.trim().let { text ->
                    when {
                        text.isEmpty() || text.equals("none", ignoreCase = true) -> null
                        else -> text.toIntOrNull()
                    }
                }

                else -> null
            }

            else -> null
        }

    /** 读取字符串数组，兼容 "[]" 这类整体导出为字符串的数组字段。 */
    private fun JsonObject.optStringArray(name: String): List<String> =
        when (val element = get(name)?.takeIf { value -> !value.isJsonNull }) {
            null -> emptyList()
            is JsonArray -> element.mapNotNull { item ->
                item.takeIf { value -> !value.isJsonNull }?.asString
            }

            is JsonPrimitive ->
                runCatching {
                    JsonParser.parseString(element.asString)
                        .takeIf { parsed -> parsed.isJsonArray }
                        ?.asJsonArray
                        ?.mapNotNull { item -> item.takeIf { value -> !value.isJsonNull }?.asString }
                }.getOrNull().orEmpty()

            else -> emptyList()
        }

    /** 读取整数数组，兼容 "[1]" 这类整体导出为字符串的数组字段。 */
    private fun JsonObject.optIntArray(name: String): List<Int> =
        when (val element = get(name)?.takeIf { value -> !value.isJsonNull }) {
            null -> emptyList()
            is JsonArray -> element.mapNotNull { item ->
                runCatching { item.takeIf { value -> !value.isJsonNull }?.asInt }.getOrNull()
            }

            is JsonPrimitive ->
                runCatching {
                    JsonParser.parseString(element.asString)
                        .takeIf { parsed -> parsed.isJsonArray }
                        ?.asJsonArray
                        ?.mapNotNull { item ->
                            runCatching { item.takeIf { value -> !value.isJsonNull }?.asInt }.getOrNull()
                        }
                }.getOrNull().orEmpty()

            else -> emptyList()
        }

    private companion object {
        const val REGEX_SCRIPTS_KEY = "regex_scripts"
    }
}

/** 角色扩展 Regex 字段的提取结果。 */
data class RegexExtensionsExtraction(
    /** 当前页面或流程可使用的正则脚本列表。 */
    val scripts: List<RegexScript>,
    /** 用于兼容第三方格式的扩展字段 JSON。 */
    val extensionsJson: String,
    /** 角色卡扩展中是否包含正则脚本字段。 */
    val hadRegexScripts: Boolean
)
