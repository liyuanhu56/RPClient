package me.kafuuneko.rpclient.libs.mvu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** MVU 变量存储的补丁应用、初始化与渲染测试。 */
class MvuStoreTest {
    /** 嵌套路径与数组下标必须按位置覆盖，字段顺序保持插入顺序。 */
    @Test
    fun apply_replacesNestedPathAndArrayIndex() {
        val current = """{"人物":{"好感度":10},"背包":["剑","盾"]}"""

        val result = MvuStore.apply(
            current,
            listOf(
                MvuUpdate(MvuUpdateKind.Set, "/人物/好感度", "30"),
                MvuUpdate(MvuUpdateKind.Set, "/背包/1", "\"头盔\"")
            )
        )

        assertEquals("""{"人物":{"好感度":30},"背包":["剑","头盔"]}""", result)
    }

    /** 路径不存在时按赋值处理，中间层自动补建。 */
    @Test
    fun apply_createsMissingPath() {
        val result = MvuStore.apply("{}", listOf(MvuUpdate(MvuUpdateKind.Set, "/人物/姓名", "\"小明\"")))

        assertEquals("""{"人物":{"姓名":"小明"}}""", result)
    }

    /** 删除存在的路径，忽略不存在的路径。 */
    @Test
    fun apply_removesPathAndIgnoresMissingOne() {
        val current = """{"a":1,"b":2}"""
        val removed = MvuStore.apply(current, listOf(MvuUpdate(MvuUpdateKind.Remove, "/b")))
        val missing = listOf(
            MvuUpdate(MvuUpdateKind.Remove, "/missing"),
            MvuUpdate(MvuUpdateKind.Remove, "/a/deep")
        )
        val untouched = MvuStore.apply("""{"a":1}""", missing)

        assertEquals("""{"a":1}""", removed)
        assertEquals("""{"a":1}""", untouched)
    }

    /** 数值运算遇到非数字时保留原值，路径缺失时退化为赋值。 */
    @Test
    fun apply_keepsTextValuesDuringNumericOps() {
        val increment = listOf(MvuUpdate(MvuUpdateKind.Increment, "/好感度", "5"))
        val incremented = MvuStore.apply("""{"好感度":10}""", increment)
        val textKept = MvuStore.apply("""{"好感度":"很高"}""", increment)
        val fromMissing = MvuStore.apply("{}", increment)

        assertEquals("""{"好感度":15}""", incremented)
        assertEquals("""{"好感度":"很高"}""", textKept)
        assertEquals("""{"好感度":5}""", fromMissing)
    }

    /** 乘法、追加与前插按数组语义处理。 */
    @Test
    fun apply_multipliesAndEditsArrays() {
        val multiply = listOf(MvuUpdate(MvuUpdateKind.Multiply, "/倍率", "3"))
        val multiplied = MvuStore.apply("""{"倍率":4}""", multiply)
        val appended = MvuStore.apply(
            """{"背包":["剑"]}""",
            listOf(MvuUpdate(MvuUpdateKind.Append, "/背包", "\"盾\""))
        )
        val prepended = MvuStore.apply(
            """{"背包":["剑"]}""",
            listOf(MvuUpdate(MvuUpdateKind.Prepend, "/背包", "\"盾\""))
        )

        assertEquals("""{"倍率":12}""", multiplied)
        assertEquals("""{"背包":["剑","盾"]}""", appended)
        assertEquals("""{"背包":["盾","剑"]}""", prepended)
    }

    /** 数组内插入按下标顺延原有元素，越界下标退化为赋值。 */
    @Test
    fun apply_insertsAtArrayIndex() {
        val current = """{"背包":["剑","盾"]}"""

        val insert = listOf(MvuUpdate(MvuUpdateKind.Add, "/背包/1", "\"药\""))
        val append = listOf(MvuUpdate(MvuUpdateKind.Add, "/背包/2", "\"药\""))
        val inserted = MvuStore.apply(current, insert)
        val appended = MvuStore.apply(current, append)

        assertEquals("""{"背包":["剑","药","盾"]}""", inserted)
        assertEquals("""{"背包":["剑","盾","药"]}""", appended)
    }

    /** 初始化按路径写入，列表变量保持 JSON 数组类型。 */
    @Test
    fun initialize_buildsNestedJsonAndArray() {
        val result = MvuStore.initialize(
            listOf(
                MvuInitVariable("/角色/姓名", "\"小明\""),
                MvuInitVariable("/角色/年龄", "18"),
                MvuInitVariable("/背包", "[\"剑\"]")
            )
        )

        assertEquals("""{"角色":{"姓名":"小明","年龄":18},"背包":["剑"]}""", result)
    }

    /** 模板占位符替换成 YAML 风格清单，嵌套字段带缩进。 */
    @Test
    fun render_replacesPlaceholderWithYamlListing() {
        val current = """{"好感度":30,"角色":{"姓名":"小明"}}"""

        val rendered = MvuStore.render(current, "当前变量：\n{{variables}}")

        assertTrue(rendered.startsWith("当前变量："))
        assertTrue(rendered.contains("好感度: 30"))
        assertTrue(rendered.contains("角色:"))
        assertTrue(rendered.contains("  姓名: 小明"))
    }

    /** 超过字符预算时必须裁剪并留下英文标记。 */
    @Test
    fun render_truncatesByMaxChars() {
        val current = """{"a":"012345678901234567890123456789"}"""

        val rendered = MvuStore.render(current, "{{variables}}", 20)

        assertTrue(rendered.length <= 20)
        assertTrue(rendered.endsWith("...[truncated]"))
    }

    /** 叶子路径包含数组下标、空容器，并转义键名中的斜杠。 */
    @Test
    fun listPaths_returnsLeafPathsInOrder() {
        val current = """{"a":1,"b":{"c":2},"d":[1,2],"e":{},"f/g":3}"""

        val paths = MvuStore.listPaths(current)

        assertEquals(listOf("/a", "/b/c", "/d/0", "/d/1", "/e", "/f~1g"), paths)
    }

    /** 新增字段追加在末尾，不能打乱已有序。 */
    @Test
    fun apply_keepsFieldInsertionOrder() {
        val updates = listOf(MvuUpdate(MvuUpdateKind.Set, "/m", "3"))

        val result = MvuStore.apply("""{"z":1,"a":2}""", updates)

        assertEquals("""{"z":1,"a":2,"m":3}""", result)
    }
}
