package me.kafuuneko.rpclient.libs.preset

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * 一份宏包：名称加宏名到模板正文的映射。
 *
 * 模板正文保持原始写法，例如 `Hello {{user}}`，由宏展开器在使用时求值。
 */
data class MacroPack(
    val name: String,
    val macros: Map<String, String>,
)

/**
 * 宏包 JSON 编解码器。
 *
 * 兼容两种常见导出：
 * - 标准映射结构：`{"name": "包名", "macros": {"greeting": "Hello {{user}}"}}`。
 * - 酒馆模板包：宏可以放在 `macros`、`templates` 或根节点的字符串字段中，也接受
 *   `[{"name": "...", "content": "..."}]` 数组形式。
 *
 * [parse] 用 [Result] 包装，语法错误只返回失败，不向调用方抛异常。
 */
object MacroPackCodec {
    private const val DEFAULT_PACK_NAME = "Macro Pack"

    private val mGson = Gson()

    /** 根节点中属于元信息的字段，回退扫描宏表时不当作宏。 */
    private val RESERVED_KEYS = setOf(
        "name",
        "title",
        "description",
        "version",
        "id",
        "type",
        "author",
        "macros",
        "templates",
    )

    /**
     * 解析宏包 JSON。
     *
     * @param json 宏包文件原文。
     * @return 成功时返回宏包，JSON 语法错误或根节点类型不符时返回失败。
     */
    fun parse(json: String): Result<MacroPack> = runCatching {
        val root = JsonParser.parseString(json)
        when {
            root.isJsonObject -> parseObject(root.asJsonObject)
            root.isJsonArray -> MacroPack(DEFAULT_PACK_NAME, parseMacroArray(root.asJsonArray))
            else -> throw IllegalArgumentException("Macro pack JSON root must be an object or array")
        }
    }

    /**
     * 把宏包序列化为标准映射结构。
     *
     * 输出固定包含 `name` 与 `macros` 两个字段，保持插入顺序便于人工阅读与版本对比。
     *
     * @param pack 待导出的宏包。
     * @return 单行 JSON 文本。
     */
    fun toJson(pack: MacroPack): String {
        val root = JsonObject()
        root.addProperty("name", pack.name)
        val macros = JsonObject()
        pack.macros.forEach { (key, value) -> macros.addProperty(key, value) }
        root.add("macros", macros)
        return mGson.toJson(root)
    }

    /** 从根对象读取名称与宏表，标准容器缺失时回退到根节点字符串字段。 */
    private fun parseObject(root: JsonObject): MacroPack {
        val name = readText(root.get("name")) ?: readText(root.get("title")) ?: DEFAULT_PACK_NAME
        val macros = LinkedHashMap<String, String>()

        // 标准容器优先，允许 macros 与 templates 同时存在。
        val macrosElement = root.get("macros") ?: root.get("Macros")
        if (macrosElement != null && !macrosElement.isJsonNull) {
            macros.putAll(parseContainer(macrosElement))
        }
        val templatesElement = root.get("templates")
        if (templatesElement != null && !templatesElement.isJsonNull) {
            macros.putAll(parseContainer(templatesElement))
        }

        // 没有标准容器时，把根节点字符串字段视为宏定义，忽略名称与描述等元信息。
        if (macros.isEmpty()) {
            root.entrySet().forEach { (key, value) ->
                if (key in RESERVED_KEYS) return@forEach
                readText(value)?.let { text -> macros[key] = text }
            }
        }
        return MacroPack(name, macros)
    }

    /** 解析对象映射或数组形式的宏容器。 */
    private fun parseContainer(element: JsonElement): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        when {
            element.isJsonObject -> element.asJsonObject.entrySet().forEach { (key, value) ->
                readText(value)?.let { text -> result[key] = text }
            }

            element.isJsonArray -> result.putAll(parseMacroArray(element.asJsonArray))
        }
        return result
    }

    /** 解析 `[{"name": "...", "content": "..."}]` 形式的宏数组。 */
    private fun parseMacroArray(array: JsonArray): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        array.forEach { item ->
            if (!item.isJsonObject) return@forEach
            val entry = item.asJsonObject
            val name = readText(entry.get("name"))
                ?: readText(entry.get("identifier"))
                ?: readText(entry.get("key"))
            val content = readText(entry.get("content"))
                ?: readText(entry.get("value"))
                ?: readText(entry.get("template"))
                ?: readText(entry.get("definition"))
                ?: readText(entry.get("text"))
            if (!name.isNullOrBlank() && content != null) {
                result[name] = content
            }
        }
        return result
    }

    /** 读取文本值，对象形态继续查找常见正文字段，非文本类型返回 null。 */
    private fun readText(element: JsonElement?): String? {
        val value = element?.takeIf { !it.isJsonNull } ?: return null
        if (value.isJsonObject) {
            val entry = value.asJsonObject
            return readText(entry.get("content"))
                ?: readText(entry.get("value"))
                ?: readText(entry.get("template"))
                ?: readText(entry.get("definition"))
                ?: readText(entry.get("text"))
        }
        if (!value.isJsonPrimitive) return null
        return value.asJsonPrimitive.asString
    }
}
