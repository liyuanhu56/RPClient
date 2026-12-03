package me.kafuuneko.rpclient.libs.mvu

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive

/** 模板中代表变量清单的占位符。 */
internal const val MVU_VARIABLES_PLACEHOLDER = "{{variables}}"

/** 清单被裁剪时追加的英文标记，避免模型误以为变量清单完整。 */
private const val MVU_TRUNCATED_MARKER = "...[truncated]"

/**
 * MVU 变量存储与渲染工具。
 *
 * - 以 JSON 对象文本作为变量快照，读写都保持字段插入顺序，便于稳定落库与展示；
 * - 应用补丁时路径缺失按赋值处理、删除缺失路径直接忽略、数值运算遇到非数字保留原值；
 * - 可读清单优先使用 YAML 风格，便于直接注入提示词，并按字符上限裁剪；
 * - 不依赖 Room 与 Compose，调用方负责持久化与拼接。
 */
object MvuStore {
    /**
     * 在一份变量快照上应用更新指令。
     *
     * - 输入为空或非法 JSON 时从空对象开始；
     * - 路径不存在时中间层自动补建，数字片段按数组下标处理；
     * - 删除不存在的路径、数值运算目标不是数字时都静默跳过；
     * - 输出为紧凑 JSON 文本，字段顺序沿用原有插入顺序。
     *
     * @param currentJson 当前变量快照的 JSON 对象文本
     * @param updates 待应用的更新指令
     * @return 应用后的变量快照 JSON 文本
     */
    fun apply(currentJson: String, updates: List<MvuUpdate>): String {
        val root = parseRootObject(currentJson)
        // 逐条应用，单条失败不影响其余补丁
        updates.forEach { update -> applyUpdate(root, update) }
        return root.toString()
    }

    /**
     * 根据初始变量声明生成变量快照。
     *
     * - 路径相同的声明后写覆盖先写，位置保持首次出现的位置；
     * - 值按 JSON 文本解析，解析失败时退化为字符串；
     * - 数字片段按数组下标处理，用于初始化列表变量。
     *
     * @param initVariables 初始变量声明
     * @return 变量快照 JSON 文本
     */
    fun initialize(initVariables: List<MvuInitVariable>): String {
        val root = JsonObject()
        // 按声明顺序写入，路径冲突时后写覆盖
        initVariables.forEach { variable ->
            val segments = parsePath(variable.path)
            if (segments.isEmpty()) return@forEach
            val value = elementOrNull(variable.value) ?: JsonNull.INSTANCE
            setValue(root, segments, 0, value)
        }
        return root.toString()
    }

    /**
     * 把变量清单渲染进模板并裁剪长度。
     *
     * - 模板中的 "{{variables}}" 全部替换为可读清单，模板为空时只返回清单；
     * - 模板没有占位符时把清单追加到模板末尾，保证变量始终对模型可见；
     * - 结果字符数超过 [maxChars] 时截断并追加英文裁剪标记，[maxChars] 不大于零表示不限制。
     *
     * @param currentJson 当前变量快照的 JSON 对象文本
     * @param template 含占位符的模板文本
     * @param maxChars 结果字符上限
     * @return 渲染后的文本
     */
    fun render(currentJson: String, template: String, maxChars: Int = 6000): String {
        val root = parseRootObject(currentJson)
        val listing = buildListing(root)
        val source = if (template.isBlank()) MVU_VARIABLES_PLACEHOLDER else template
        // 优先替换占位符，没有占位符时退化为追加
        val composed = when {
            source.contains(MVU_VARIABLES_PLACEHOLDER) ->
                source.replace(MVU_VARIABLES_PLACEHOLDER, listing)
            listing.isEmpty() -> source
            else -> source.trimEnd() + "\n" + listing
        }
        return clamp(composed, maxChars)
    }

    /**
     * 列出快照中所有叶子路径。
     *
     * - 叶子指标量、null 以及空对象、空数组本身，便于 UI 展示空容器；
     * - 路径按 JSON Pointer 规范化，键名中的 "/" 与 "~" 会转义为 "~1" 与 "~0"；
     * - 顺序与快照字段顺序一致，数组按下标升序。
     *
     * @param currentJson 当前变量快照的 JSON 对象文本
     * @return 叶子路径列表，空快照返回空列表
     */
    fun listPaths(currentJson: String): List<String> {
        val root = parseRootObject(currentJson)
        val result = mutableListOf<String>()
        collectPaths(root, "", result)
        return result
    }

    /**
     * 应用单条更新指令。
     *
     * @param root 变量快照根对象
     * @param update 更新指令
     */
    private fun applyUpdate(root: JsonObject, update: MvuUpdate) {
        val segments = parsePath(update.path)
        // 根路径单独处理，避免空片段进入遍历
        if (segments.isEmpty()) {
            applyToRoot(root, update)
            return
        }
        when (update.kind) {
            MvuUpdateKind.Remove -> removeValue(root, segments)
            MvuUpdateKind.Increment, MvuUpdateKind.Decrement, MvuUpdateKind.Multiply ->
                applyNumeric(root, segments, update)
            MvuUpdateKind.Append, MvuUpdateKind.Prepend -> applySequence(root, segments, update)
            MvuUpdateKind.Add -> applyAdd(root, segments, update)
            MvuUpdateKind.Set ->
                setValue(root, segments, 0, elementOrNull(update.value) ?: JsonNull.INSTANCE)
        }
    }

    /**
     * 处理根路径上的更新。
     *
     * @param root 变量快照根对象
     * @param update 更新指令
     */
    private fun applyToRoot(root: JsonObject, update: MvuUpdate) {
        if (update.kind == MvuUpdateKind.Remove) {
            clearObject(root)
            return
        }
        // 根路径只接受整体替换，标量无法承载变量树
        if (update.kind != MvuUpdateKind.Set && update.kind != MvuUpdateKind.Add) return
        val element = elementOrNull(update.value) ?: return
        if (!element.isJsonObject) return
        clearObject(root)
        element.asJsonObject.entrySet().forEach { entry -> root.add(entry.key, entry.value) }
    }

    /**
     * 清空对象的全部字段。
     *
     * @param target 目标对象
     */
    private fun clearObject(target: JsonObject) {
        target.keySet().toList().forEach { key -> target.remove(key) }
    }

    /**
     * 对数值变量执行运算。
     *
     * - 路径不存在时按赋值处理；
     * - 当前值或运算值不是数字时保留原值，避免把文本变量写成数字。
     *
     * @param root 变量快照根对象
     * @param segments 路径片段
     * @param update 更新指令
     */
    private fun applyNumeric(root: JsonObject, segments: List<String>, update: MvuUpdate) {
        val operand = elementOrNull(update.value) ?: return
        val current = getValue(root, segments)
        if (current == null) {
            setValue(root, segments, 0, operand)
            return
        }
        val currentNumber = numericOf(current) ?: return
        val operandNumber = numericOf(operand) ?: return
        val combined = combine(currentNumber, operandNumber, update.kind) ?: return
        setValue(root, segments, 0, JsonPrimitive(combined))
    }

    /**
     * 处理赋值型插入操作。
     *
     * - 目标父级是数组且下标有效时按插入处理，已有元素顺延；
     * - 其余情况按普通赋值处理，与 JSON Patch 的 add 语义保持一致。
     *
     * @param root 变量快照根对象
     * @param segments 路径片段
     * @param update 更新指令
     */
    private fun applyAdd(root: JsonObject, segments: List<String>, update: MvuUpdate) {
        val element = elementOrNull(update.value) ?: JsonNull.INSTANCE
        val parent = findParent(root, segments)
        val index = segments.last().toIntOrNull()
        if (segments.size > 1 && parent != null && parent.isJsonArray &&
            index != null && index in 0..parent.asJsonArray.size()
        ) {
            // 重建同位置的新数组，避免直接改写下标语义
            val array = JsonArray()
            parent.asJsonArray.forEachIndexed { current, item ->
                if (current == index) array.add(element)
                array.add(item)
            }
            if (index == parent.asJsonArray.size()) array.add(element)
            setValue(root, segments.dropLast(1), 0, array)
            return
        }
        setValue(root, segments, 0, element)
    }

    /**
     * 对数组变量执行追加或前插。
     *
     * @param root 变量快照根对象
     * @param segments 路径片段
     * @param update 更新指令
     */
    private fun applySequence(root: JsonObject, segments: List<String>, update: MvuUpdate) {
        val element = elementOrNull(update.value) ?: return
        val current = getValue(root, segments)
        val array = JsonArray()
        // 目标不是数组时按新建数组处理，避免把既有标量拼坏
        if (update.kind == MvuUpdateKind.Prepend) array.add(element)
        if (current != null && current.isJsonArray) {
            current.asJsonArray.forEach { item -> array.add(item) }
        }
        if (update.kind == MvuUpdateKind.Append) array.add(element)
        setValue(root, segments, 0, array)
    }

    /**
     * 合并两个数值。
     *
     * @param current 当前值
     * @param operand 运算值
     * @param kind 运算类型
     * @return 运算结果，非数值运算返回 null
     */
    private fun combine(current: Number, operand: Number, kind: MvuUpdateKind): Number? {
        // 整数运算保持整数，避免好感度一类整数变成浮点
        if (current is Long && operand is Long) {
            return when (kind) {
                MvuUpdateKind.Increment -> current + operand
                MvuUpdateKind.Decrement -> current - operand
                MvuUpdateKind.Multiply -> current * operand
                else -> null
            }
        }
        val left = current.toDouble()
        val right = operand.toDouble()
        return when (kind) {
            MvuUpdateKind.Increment -> left + right
            MvuUpdateKind.Decrement -> left - right
            MvuUpdateKind.Multiply -> left * right
            else -> null
        }
    }

    /**
     * 读取路径所在的当前值。
     *
     * @param root 变量快照根对象
     * @param segments 路径片段
     * @return 目标值，路径不存在或中间类型不符时返回 null
     */
    private fun getValue(root: JsonObject, segments: List<String>): JsonElement? {
        var current: JsonElement = root
        // 逐段下探，任意一段缺失即视为路径不存在
        segments.forEach { segment ->
            current = when (val container = current) {
                is JsonObject -> container.get(segment) ?: return null
                is JsonArray -> {
                    val index = segment.toIntOrNull() ?: return null
                    if (index < 0 || index >= container.size()) return null
                    container.get(index)
                }
                else -> return null
            }
        }
        return current
    }

    /**
     * 在指定路径写入值，中间层按需补建。
     *
     * @param container 当前容器
     * @param segments 路径片段
     * @param depth 当前处理的片段下标
     * @param element 待写入的值
     */
    private fun setValue(
        container: JsonElement,
        segments: List<String>,
        depth: Int,
        element: JsonElement,
    ) {
        val segment = segments[depth]
        val isLast = depth == segments.lastIndex
        when (container) {
            is JsonObject -> {
                if (isLast) {
                    container.add(segment, element)
                    return
                }
                val child = ensureContainer(container.get(segment), segments[depth + 1])
                container.add(segment, child)
                setValue(child, segments, depth + 1, element)
            }
            is JsonArray -> {
                val index = segment.toIntOrNull() ?: return
                if (index < 0) return
                // 数组下标越界时补 null，保证位置稳定
                while (container.size() <= index) container.add(JsonNull.INSTANCE)
                if (isLast) {
                    container.set(index, element)
                    return
                }
                val child = ensureContainer(container.get(index), segments[depth + 1])
                container.set(index, child)
                setValue(child, segments, depth + 1, element)
            }
            else -> return
        }
    }

    /**
     * 确认中间层容器类型，必要时新建。
     *
     * @param existing 当前中间层值
     * @param nextSegment 下一段路径，数字片段代表数组下标
     * @return 可继续写入的子容器
     */
    private fun ensureContainer(existing: JsonElement?, nextSegment: String): JsonElement {
        val wantsArray = nextSegment.toIntOrNull() != null
        if (existing != null) {
            if (wantsArray && existing.isJsonArray) return existing
            if (!wantsArray && existing.isJsonObject) return existing
        }
        return if (wantsArray) JsonArray() else JsonObject()
    }

    /**
     * 删除指定路径。
     *
     * @param root 变量快照根对象
     * @param segments 路径片段
     * @return 实际删除时返回 true，路径不存在返回 false
     */
    private fun removeValue(root: JsonObject, segments: List<String>): Boolean {
        val parent = findParent(root, segments) ?: return false
        val last = segments.last()
        return when (parent) {
            // 对象按键名删除，字段不存在时视为已完成
            is JsonObject -> {
                if (!parent.has(last)) return false
                parent.remove(last)
                true
            }
            // 数组按下标删除，越界或非数字下标都忽略
            is JsonArray -> {
                val index = last.toIntOrNull() ?: return false
                if (index < 0 || index >= parent.size()) return false
                parent.remove(index)
                true
            }
            else -> false
        }
    }

    /**
     * 查找路径的父容器。
     *
     * @param root 变量快照根对象
     * @param segments 完整路径片段
     * @return 父容器，路径不存在时返回 null
     */
    private fun findParent(root: JsonObject, segments: List<String>): JsonElement? {
        if (segments.size == 1) return root
        return getValue(root, segments.dropLast(1))
    }

    /**
     * 读取 JSON 对象的数值。
     *
     * @param element 待读取的值
     * @return 数值，非数字时返回 null
     */
    private fun numericOf(element: JsonElement): Number? {
        if (!element.isJsonPrimitive) return null
        val primitive = element.asJsonPrimitive
        if (!primitive.isNumber) return null
        val text = primitive.asString
        return text.toLongOrNull() ?: text.toDoubleOrNull()
    }

    /**
     * 收集叶子路径。
     *
     * @param element 当前值
     * @param prefix 当前路径前缀
     * @param result 结果收集器
     */
    private fun collectPaths(element: JsonElement, prefix: String, result: MutableList<String>) {
        // 空容器本身也算叶子，便于 UI 展示尚未填充的变量
        if (element.isJsonObject) {
            val entries = element.asJsonObject.entrySet()
            if (entries.isEmpty() && prefix.isNotEmpty()) {
                result += prefix
                return
            }
            entries.forEach { entry ->
                val childPrefix = prefix + "/" + escapeJsonPointerSegment(entry.key)
                collectPaths(entry.value, childPrefix, result)
            }
            return
        }
        if (element.isJsonArray) {
            val array = element.asJsonArray
            if (array.size() == 0 && prefix.isNotEmpty()) {
                result += prefix
                return
            }
            array.forEachIndexed { index, item -> collectPaths(item, "$prefix/$index", result) }
            return
        }
        if (prefix.isNotEmpty()) result += prefix
    }

    /**
     * 生成 YAML 风格的可读清单。
     *
     * @param root 变量快照根对象
     * @return 清单文本，空快照返回空串
     */
    private fun buildListing(root: JsonObject): String {
        if (root.size() == 0) return ""
        val builder = StringBuilder()
        appendObject(builder, root.entrySet(), 0)
        return builder.toString().trimEnd()
    }

    /**
     * 追加一层对象的可读内容。
     *
     * @param builder 输出缓冲
     * @param entries 对象字段
     * @param indent 当前缩进宽度
     */
    private fun appendObject(
        builder: StringBuilder,
        entries: Set<Map.Entry<String, JsonElement>>,
        indent: Int,
    ) {
        val padding = " ".repeat(indent)
        entries.forEach { entry ->
            val value = entry.value
            when {
                // 非空对象独占一行，子字段缩进两格继续展开
                value.isJsonObject && value.asJsonObject.size() > 0 -> {
                    builder.append(padding).append(entry.key).append(":\n")
                    appendObject(builder, value.asJsonObject.entrySet(), indent + 2)
                }
                // 列表按 "- " 前缀逐项列出，元素保持单行展示
                value.isJsonArray && value.asJsonArray.size() > 0 -> {
                    builder.append(padding).append(entry.key).append(":\n")
                    value.asJsonArray.forEach { item ->
                        builder.append(padding)
                            .append("  - ")
                            .append(displayValue(item))
                            .append('\n')
                    }
                }
                // 标量与空容器直接写在同一行
                else -> builder.append(padding).append(entry.key).append(": ")
                    .append(displayValue(value)).append('\n')
            }
        }
    }

    /**
     * 把值转换成单行展示文本。
     *
     * @param element 待展示的值
     * @return 展示文本，字符串不带引号
     */
    private fun displayValue(element: JsonElement): String {
        if (element.isJsonNull) return "null"
        if (element.isJsonObject || element.isJsonArray) return element.toString()
        val primitive = element.asJsonPrimitive
        return if (primitive.isString) primitive.asString else primitive.toString()
    }

    /**
     * 按字符上限裁剪文本。
     *
     * @param text 原始文本
     * @param maxChars 字符上限，不大于零表示不限制
     * @return 裁剪后的文本
     */
    private fun clamp(text: String, maxChars: Int): String {
        if (maxChars <= 0 || text.length <= maxChars) return text
        if (maxChars <= MVU_TRUNCATED_MARKER.length) return text.take(maxChars)
        return text.take(maxChars - MVU_TRUNCATED_MARKER.length) + MVU_TRUNCATED_MARKER
    }

    /**
     * 解析变量快照文本。
     *
     * @param currentJson 快照文本
     * @return 根对象，空文本或非对象内容返回空对象
     */
    private fun parseRootObject(currentJson: String): JsonObject {
        if (currentJson.isBlank()) return JsonObject()
        val element = try {
            JsonParser.parseString(currentJson)
        } catch (exception: JsonParseException) {
            return JsonObject()
        } catch (exception: IllegalStateException) {
            return JsonObject()
        }
        return if (element.isJsonObject) element.asJsonObject else JsonObject()
    }

    /**
     * 把路径文本拆成片段。
     *
     * @param path JSON Pointer 风格路径
     * @return 解码后的片段列表，根路径返回空列表
     */
    private fun parsePath(path: String): List<String> {
        val trimmed = path.trim()
        if (trimmed.isEmpty() || trimmed == "/") return emptyList()
        return trimmed.split('/')
            .filter { segment -> segment.isNotEmpty() }
            .map { segment -> decodeJsonPointerSegment(segment) }
    }

    /**
     * 把文本解析成 JSON 值。
     *
     * @param text JSON 文本或普通字符串
     * @return 解析结果，空文本返回 null，非法 JSON 退化为字符串
     */
    private fun elementOrNull(text: String?): JsonElement? {
        if (text == null) return null
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        return try {
            JsonParser.parseString(trimmed)
        } catch (exception: JsonParseException) {
            JsonPrimitive(trimmed)
        } catch (exception: IllegalStateException) {
            JsonPrimitive(trimmed)
        }
    }
}
