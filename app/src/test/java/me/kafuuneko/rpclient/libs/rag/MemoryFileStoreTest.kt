package me.kafuuneko.rpclient.libs.rag

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 会话记忆文件分节读写的行为验证。 */
class MemoryFileStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** 追加两节后按顺序读回，正文与头部一一对应。 */
    @Test
    fun appendAndReadSectionsRoundtrip() {
        val store = MemoryFileStore(folder.newFolder("memory"))
        assertTrue(store.append(1L, 1_700_000_000_000L, 10L, "第一段记忆"))
        assertTrue(store.append(1L, 1_700_000_100_000L, 20L, "第二段记忆"))

        val sections = store.readSections(1L)
        assertEquals(2, sections.size)
        assertEquals("第一段记忆", sections[0].body)
        assertEquals("第二段记忆", sections[1].body)
        assertTrue(sections[0].header.contains("覆盖至消息#10"))
    }

    /** 与上一分节正文相同时跳过写入，重试不会产生重复。 */
    @Test
    fun appendSkipsDuplicateContent() {
        val store = MemoryFileStore(folder.newFolder("memory"))
        store.append(2L, 1L, 5L, "相同正文")
        assertFalse(store.append(2L, 2L, 5L, "相同正文"))
        assertEquals(1, store.sectionCount(2L))
    }

    /** 空正文不写入。 */
    @Test
    fun appendIgnoresBlankContent() {
        val store = MemoryFileStore(folder.newFolder("memory"))
        assertFalse(store.append(3L, 1L, 5L, "   "))
        assertFalse(store.exists(3L))
    }

    /** 解析任意文本：以 ## 行为界拆分，分隔线前的孤立文本作为无头分节保留。 */
    @Test
    fun parseSectionsSplitsOnHeaderLines() {
        val text = "孤立说明\n## 头A\n正文A\n## 头B\n正文B"
        val sections = MemoryFileStore.parseSections(text)

        assertEquals(3, sections.size)
        assertEquals("孤立说明", sections[0].body)
        assertEquals("头A", sections[1].header)
        assertEquals("正文A", sections[1].body)
        assertEquals("头B", sections[2].header)
        assertEquals("正文B", sections[2].body)
    }

    /** 清空会话文件后读取为空。 */
    @Test
    fun clearRemovesFile() {
        val store = MemoryFileStore(folder.newFolder("memory"))
        store.append(4L, 1L, 5L, "记忆")
        val file = File(store.filePath(4L))
        assertTrue(file.exists())
        store.clear(4L)
        assertTrue(store.readAll(4L).isEmpty())
    }
}
