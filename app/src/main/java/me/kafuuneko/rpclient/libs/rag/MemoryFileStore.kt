package me.kafuuneko.rpclient.libs.rag

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 会话记忆文件的持久化存储。
 *
 * - 每次摘要落库后把正文按分节追加到 `chat-<sessionId>.txt`，数据库清空后仍可读回。
 * - 分节以 `## ` 行开头，正文跟随其后；重复写入相同正文时跳过，避免重试造成冗余。
 * - 只操作纯文本文件，不依赖 Android 组件，便于 JVM 单元测试。
 *
 * @param directory 记忆文件根目录，通常为应用私有 filesDir 下的 memory 目录。
 */
class MemoryFileStore(private val directory: File) {

    /** 单条记忆分节。 */
    data class Section(
        /** 分节头信息，含时间与覆盖边界。 */
        val header: String,
        /** 摘要正文。 */
        val body: String,
    )

    /** 追加一条摘要分节；与上一分节正文相同时跳过。 @return 实际写入时为 true。 */
    fun append(sessionId: Long, timeMillis: Long, coveredMessageId: Long, content: String): Boolean {
        val body = content.trim()
        if (body.isEmpty()) return false
        val sections = readSections(sessionId)
        if (sections.lastOrNull()?.body == body) return false
        val header = formatHeader(timeMillis, coveredMessageId)
        val file = fileFor(sessionId)
        directory.mkdirs()
        file.appendText(buildString {
            if (sections.isNotEmpty() && file.length() > 0L) append("\n")
            append("## ").append(header).append('\n').append(body).append('\n')
        })
        return true
    }

    /** 读取全部分节；文件不存在时返回空列表。 */
    fun readSections(sessionId: Long): List<Section> {
        val file = fileFor(sessionId)
        if (!file.exists()) return emptyList()
        return parseSections(file.readText())
    }

    /** 读取记忆文件全文；文件不存在时返回空字符串。 */
    fun readAll(sessionId: Long): String {
        val file = fileFor(sessionId)
        return if (file.exists()) file.readText() else ""
    }

    /** 记忆文件是否存在。 */
    fun exists(sessionId: Long): Boolean = fileFor(sessionId).exists()

    /** 记忆文件大小，单位为字节。 */
    fun sizeBytes(sessionId: Long): Long = fileFor(sessionId).takeIf { it.exists() }?.length() ?: 0L

    /** 记忆文件分节数量。 */
    fun sectionCount(sessionId: Long): Int = readSections(sessionId).size

    /** 清空会话记忆文件。 @return 文件存在且已删除时为 true。 */
    fun clear(sessionId: Long): Boolean = fileFor(sessionId).delete()

    /** 记忆文件路径，供索引详情页展示。 */
    fun filePath(sessionId: Long): String = fileFor(sessionId).absolutePath

    /** 生成会话对应的记忆文件。 */
    private fun fileFor(sessionId: Long): File = File(directory, "chat-$sessionId.txt")

    /** 把时间戳与覆盖边界格式化为分节头。 */
    private fun formatHeader(timeMillis: Long, coveredMessageId: Long): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(timeMillis))
        return "$time · 覆盖至消息#$coveredMessageId"
    }

    companion object {
        /** 分节头前缀。 */
        const val SECTION_PREFIX = "## "

        /**
         * 解析记忆文件全文为分节列表。
         *
         * 以 `## ` 行为界拆分；分隔线之前的内容归入上一分节正文。
         *
         * @param text 记忆文件全文。
         * @return 按出现顺序排列的分节。
         */
        fun parseSections(text: String): List<Section> {
            if (text.isBlank()) return emptyList()
            val sections = mutableListOf<Section>()
            var header = ""
            val body = StringBuilder()
            text.lines().forEach { line ->
                if (line.startsWith(SECTION_PREFIX)) {
                    if (header.isNotEmpty() || body.isNotBlank()) {
                        sections += Section(header, body.toString().trim())
                    }
                    header = line.removePrefix(SECTION_PREFIX).trim()
                    body.clear()
                } else if (header.isNotEmpty() || body.isNotBlank() || line.isNotBlank()) {
                    body.appendLine(line)
                }
            }
            if (header.isNotEmpty() || body.isNotBlank()) {
                sections += Section(header, body.toString().trim())
            }
            return sections
        }

        /** 拼接分节为文件文本，供恢复预览与导出复用。 */
        fun formatSections(sections: List<Section>): String = sections.joinToString("\n\n") { section ->
            buildString {
                if (section.header.isNotEmpty()) {
                    append(SECTION_PREFIX).append(section.header).append('\n')
                }
                append(section.body)
            }
        }
    }
}
