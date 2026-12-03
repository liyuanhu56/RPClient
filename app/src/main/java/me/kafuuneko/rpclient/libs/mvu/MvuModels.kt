package me.kafuuneko.rpclient.libs.mvu

/**
 * MVU 变量更新的操作类型。
 *
 * - [Set] 表示直接覆盖目标值，兼容 JSON Patch 的 replace 与 add；
 * - [Add] 表示向目标数组插入元素，保留给 JSON Patch 的 insert 类操作；
 * - [Multiply]、[Increment]、[Decrement] 为数值运算，运算失败时由存储层保留原值；
 * - [Remove] 表示删除目标路径；
 * - [Append]、[Prepend] 面向数组或清单类变量追加内容。
 */
enum class MvuUpdateKind {
    /** 覆盖目标路径的当前值。 */
    Set,

    /** 向目标数组插入元素。 */
    Add,

    /** 将目标数值乘以指定倍数。 */
    Multiply,

    /** 将目标数值增加指定步长。 */
    Increment,

    /** 将目标数值减少指定步长。 */
    Decrement,

    /** 删除目标路径。 */
    Remove,

    /** 将元素追加到目标数组末尾。 */
    Append,

    /** 将元素插入到目标数组开头。 */
    Prepend,
}

/**
 * 一条待应用的变量更新指令。
 *
 * @param kind 操作类型，见 [MvuUpdateKind]
 * @param path 规范化后的 JSON Pointer 路径，形如 "/人物/好感度"；根路径为 "/"
 * @param value 参与运算的值，统一以 JSON 文本保存（字符串带双引号、数字与布尔保持字面量）；[MvuUpdateKind.Remove] 时为 null
 * @param rawOp 解析前的原始操作符文本（如 "replace"、"+"、"*=、"::"），仅用于诊断展示
 */
data class MvuUpdate(
    val kind: MvuUpdateKind,
    val path: String,
    val value: String? = null,
    val rawOp: String? = null,
)

/**
 * 一条初始变量声明，来自角色卡或预设里的 initvar / new_variable 内容。
 *
 * @param path 规范化后的 JSON Pointer 路径，由嵌套 YAML 展平而来，形如 "/角色/姓名"
 * @param value 变量初始值，统一以 JSON 文本保存（字符串带双引号、数字与布尔保持字面量、列表与对象保持 JSON 结构）
 * @param description 变量说明，来自同行 `# 注释`；无说明时为 null
 */
data class MvuInitVariable(
    val path: String,
    val value: String,
    val description: String? = null,
)

/**
 * AI 消息中变量更新内容的解析结果。
 *
 * @param updates 从消息中解析出的变量更新指令，按出现顺序排列
 * @param initVariables 从消息中解析出的初始变量声明
 * @param errors 解析过程中记录的问题说明（英文），保留可解析部分后逐条列出失败原因
 * @param cleanedText 剔除被消费的变量块（UpdateVariable、变量 YAML 代码块、new_variable、initvar）后的正文，供聊天渲染使用
 */
data class MvuParseResult(
    val updates: List<MvuUpdate>,
    val initVariables: List<MvuInitVariable>,
    val errors: List<String>,
    val cleanedText: String,
)
