package me.kafuuneko.rpclient.utils

/** Markdown 渲染器支持的块级语法模型，不依赖 Compose 类型。 */
internal sealed class MarkdownBlock {
    data class Paragraph(val content: String) : MarkdownBlock()

    /** 独立成行的图片，支持 Markdown 图片语法与裸图片链接。 */
    data class Image(val url: String, val alt: String) : MarkdownBlock()

    data class Heading(val level: Int, val content: String) : MarkdownBlock()

    data class Code(val language: String?, val content: String) : MarkdownBlock()

    data class Quote(val content: String) : MarkdownBlock()

    data class ListBlock(val items: List<MarkdownListItem>) : MarkdownBlock()

    data object Divider : MarkdownBlock()
}

/** Markdown 渲染器支持的行内语法模型，不携带颜色、字体等界面信息。 */
internal sealed class MarkdownInline {
    data class Text(val content: String) : MarkdownInline()

    data class Code(val content: String) : MarkdownInline()

    data class Strong(val content: List<MarkdownInline>) : MarkdownInline()

    data class Emphasis(val content: List<MarkdownInline>) : MarkdownInline()

    data class Strikethrough(val content: List<MarkdownInline>) : MarkdownInline()

    data class Link(val content: List<MarkdownInline>) : MarkdownInline()
}

/** 行内列表项的标记与正文。 */
internal data class MarkdownListItem(
    val marker: String,
    val content: String,
    /** 每两个前导空格或等效制表符宽度表示一级嵌套。 */
    val indentLevel: Int = 0
)

/**
 * 轻量 Markdown 解析器。
 *
 * - 只负责把文本转换为稳定的块级和行内模型；
 * - 不依赖 Compose，因此可以在非 UI 层复用和单元测试；
 * - 未识别或未闭合的语法保留为普通文本，兼容流式输出中间态。
 */
internal object MarkdownParser {
    private val mEscapableMarkdownCharacters = setOf(
        '\\',
        '`',
        '*',
        '_',
        '{',
        '}',
        '[',
        ']',
        '(',
        ')',
        '#',
        '+',
        '-',
        '.',
        '!',
        '>',
        '|',
        '~',
    )
    private val mHeadingRegex = Regex("""^(#{1,6})\s+(.+)$""")
    private val mUnorderedListRegex = Regex("""^\s*[-*+]\s+(.+)$""")
    private val mOrderedListRegex = Regex("""^\s*(\d+)[.)]\s+(.+)$""")
    private val mDividerRegex = Regex("""^\s*([-*_])(\s*\1){2,}\s*$""")

    /** 顺序切分消息支持的块级 Markdown。 */
    fun parseBlocks(source: String): List<MarkdownBlock> {
        val lines = source
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .lines()
        val blocks = mutableListOf<MarkdownBlock>()
        var index = 0

        while (index < lines.size) {
            val line = lines[index]
            val trimmed = line.trim()
            // 空白行只分隔块，不产生空的展示模型。
            if (trimmed.isBlank()) {
                index += 1
                continue
            }
            if (line.trimStart().startsWith("```")) {
                // 代码围栏优先于其他块级语法，未闭合时消费到消息末尾。
                val parsed = parseCodeBlock(lines, index)
                blocks += parsed.block
                index = parsed.nextIndex
                continue
            }
            // 正则脚本产物的 CSS 样式块整段跳过，不参与展示。
            if (trimmed.startsWith("<style", ignoreCase = true)) {
                index = skipHtmlBlock(lines, index, "</style>")
                continue
            }
            // 内嵌脚本整段跳过，避免脚本源码被当作正文渲染。
            if (trimmed.startsWith("<script", ignoreCase = true)) {
                index = skipHtmlBlock(lines, index, "</script>")
                continue
            }
            // HTML 注释整段跳过，未闭合时消费到终止标记；文档头等声明只占一行。
            if (trimmed.startsWith("<!--")) {
                index = if (trimmed.contains("-->")) index + 1 else skipHtmlBlock(lines, index, "-->")
                continue
            }
            if (trimmed.startsWith("<!")) {
                index += 1
                continue
            }
            // HTML 图片标签提取为图片块，结构标签剥离后剩余文本回退为段落；
            // 同行先文字后图片，保持阅读顺序。
            val htmlExtraction = extractHtmlImages(trimmed)
            if (htmlExtraction != null) {
                val leftover = htmlExtraction.leftover
                if (isRenderableLeftover(leftover)) {
                    blocks += parseParagraph(listOf(leftover), 0).block
                }
                htmlExtraction.images.forEach { image ->
                    blocks += MarkdownBlock.Image(url = image.first, alt = image.second)
                }
                index += 1
                continue
            }
            if (mDividerRegex.matches(line)) {
                blocks += MarkdownBlock.Divider
                index += 1
                continue
            }
            mHeadingRegex.matchEntire(trimmed)?.let { match ->
                blocks += MarkdownBlock.Heading(
                    level = match.groupValues[1].length,
                    content = match.groupValues[2]
                        .trim()
                        .trimEnd('#')
                        .trim(),
                )
                index += 1
                continue
            }
            if (line.trimStart().startsWith(">")) {
                // 连续引用行合并为单个块，保留内部换行。
                val parsed = parseQuoteBlock(lines, index)
                blocks += parsed.block
                index = parsed.nextIndex
                continue
            }
            if (line.isListLine()) {
                // 连续列表项合并为列表块，标记在模型中保留。
                val parsed = parseListBlock(lines, index)
                blocks += parsed.block
                index = parsed.nextIndex
                continue
            }
            // 独立成行的图片渲染为图片块，连续图片行逐行输出。
            line.asImageLine()?.let { image ->
                blocks += MarkdownBlock.Image(url = image.first, alt = image.second)
                index += 1
                continue
            }
            // 无法识别为特殊块的内容回退为普通段落。
            val parsed = parseParagraph(lines, index)
            blocks += parsed.block
            index = parsed.nextIndex
        }
        return blocks
    }

    /** 从左到右解析受支持的行内 Markdown，并保留可嵌套的样式结构。 */
    fun parseInline(source: String): List<MarkdownInline> {
        val parts = mutableListOf<MarkdownInline>()
        var index = 0
        var plainStart = 0

        fun flushPlain(end: Int) {
            if (plainStart < end) parts += MarkdownInline.Text(source.substring(plainStart, end))
        }

        while (index < source.length) {
            // 转义标记保留目标字符，不展示前导反斜杠。
            if (source[index] == '\\' && index + 1 < source.length
                && source[index + 1] in mEscapableMarkdownCharacters
            ) {
                flushPlain(index)
                parts += MarkdownInline.Text(source.substring(index + 1, index + 2))
                index += 2
                plainStart = index
                continue
            }

            // 单词内部的下划线按原文展示，例如 file_name 和 user_id。
            if ((source.startsWith("**", index) || source.startsWith("__", index))
                && !canOpenDelimiter(source, index, source.substring(index, index + 2))
            ) {
                index += 2
                continue
            }
            val isLiteralSingleDelimiter = (source[index] == '*'
                || source[index] == '_')
                && !source.startsWith("**", index)
                && !source.startsWith("__", index)
                && !canOpenDelimiter(source, index, source[index].toString())
            if (isLiteralSingleDelimiter) {
                index += 1
                continue
            }

            // 未闭合定界符保留为普通文本，兼容流式输出的中间状态。
            val parsed = when {
                source.startsWith("***", index) -> parseDelimited(source, index, "***") { text ->
                    MarkdownInline.Strong(content = listOf(MarkdownInline.Emphasis(parseInline(text))))
                }

                source.startsWith("___", index) -> parseDelimited(source, index, "___") { text ->
                    MarkdownInline.Strong(content = listOf(MarkdownInline.Emphasis(parseInline(text))))
                }

                source[index] == '`' -> {
                    val runLength = source.substring(index).takeWhile { it == '`' }.length
                    val delimiter = "`".repeat(runLength)
                    parseDelimited(source, index, delimiter) { MarkdownInline.Code(it) }
                }

                source.startsWith("**", index) -> parseDelimited(source, index, "**") { text ->
                    MarkdownInline.Strong(parseInline(text))
                }

                source.startsWith("__", index) -> parseDelimited(source, index, "__") { text ->
                    MarkdownInline.Strong(parseInline(text))
                }

                source.startsWith("~~", index) -> parseDelimited(source, index, "~~") { text ->
                    MarkdownInline.Strikethrough(parseInline(text))
                }

                source[index] == '*' -> parseDelimited(
                    source,
                    index,
                    "*"
                ) { MarkdownInline.Emphasis(parseInline(it)) }

                source[index] == '_' -> parseDelimited(
                    source,
                    index,
                    "_"
                ) { MarkdownInline.Emphasis(parseInline(it)) }

                source[index] == '[' -> parseLink(source, index)
                else -> null
            }
            if (parsed == null) {
                index += 1
                continue
            }
            flushPlain(index)
            parts += parsed.part
            index = parsed.nextIndex
            plainStart = index
        }
        flushPlain(source.length)
        return parts
    }

    private fun parseCodeBlock(lines: List<String>, startIndex: Int): ParsedBlock {
        val fence = lines[startIndex].trimStart()
        val fenceLength = fence.takeWhile { it == '`' }.length.coerceAtLeast(3)
        val language = fence.drop(fenceLength).trim().takeIf { it.isNotBlank() }
        val codeLines = mutableListOf<String>()
        var index = startIndex + 1
        // 结束围栏长度不得短于开始围栏，且不能附带语言等信息。
        while (index < lines.size && !isClosingCodeFence(lines[index], fenceLength)) {
            codeLines += lines[index]
            index += 1
        }
        if (index < lines.size) index += 1
        return ParsedBlock(
            block = MarkdownBlock.Code(language = language, content = codeLines.joinToString("\n")),
            nextIndex = index,
        )
    }

    private fun isClosingCodeFence(line: String, minimumFenceLength: Int): Boolean {
        val trimmed = line.trimStart(' ', '\t')
        val closingLength = trimmed.takeWhile { it == '`' }.length
        return closingLength >= minimumFenceLength && trimmed.drop(closingLength).isBlank()
    }

    private fun parseQuoteBlock(lines: List<String>, startIndex: Int): ParsedBlock {
        val quoteLines = mutableListOf<String>()
        var index = startIndex
        // 只合并相邻引用行，下一种块级语法交给外层扫描。
        while (index < lines.size && lines[index].trimStart().startsWith(">")) {
            quoteLines += lines[index]
                .trimStart()
                .removePrefix(">")
                .trimStart()
            index += 1
        }
        return ParsedBlock(
            block = MarkdownBlock.Quote(quoteLines.joinToString("\n").trim()),
            nextIndex = index,
        )
    }

    private fun parseListBlock(lines: List<String>, startIndex: Int): ParsedBlock {
        val items = mutableListOf<MarkdownListItem>()
        var index = startIndex
        // 保持原有列表顺序，并统一无序列表的展示标记。
        while (index < lines.size && lines[index].isListLine()) {
            val line = lines[index]
            var indentWidth = 0
            for (character in line) {
                when (character) {
                    ' ' -> indentWidth += 1
                    '\t' -> indentWidth += 4
                    else -> break
                }
            }
            val indentLevel = indentWidth / 2
            val ordered = mOrderedListRegex.matchEntire(line)
            val unordered = mUnorderedListRegex.matchEntire(line)
            if (ordered != null) {
                items += MarkdownListItem(
                    marker = "${ordered.groupValues[1]}.",
                    content = ordered.groupValues[2],
                    indentLevel = indentLevel,
                )
            } else if (unordered != null) {
                items += MarkdownListItem(
                    marker = "-",
                    content = unordered.groupValues[1],
                    indentLevel = indentLevel,
                )
            }
            index += 1
        }
        return ParsedBlock(MarkdownBlock.ListBlock(items), index)
    }

    private fun parseParagraph(lines: List<String>, startIndex: Int): ParsedBlock {
        val paragraphLines = mutableListOf<String>()
        var index = startIndex
        // 段落遇到下一个块级起点时停止，避免跨块吞并文本。
        while (index < lines.size && lines[index].trim().isNotBlank()
            && !lines[index].startsMarkdownBlock()
        ) {
            paragraphLines += lines[index].trimEnd()
            index += 1
        }
        return ParsedBlock(
            block = MarkdownBlock.Paragraph(paragraphLines.joinToString("\n").trim()),
            nextIndex = index,
        )
    }

    private fun parseDelimited(
        source: String,
        startIndex: Int,
        delimiter: String,
        wrap: (String) -> MarkdownInline,
    ): ParsedInline? {
        val contentStart = startIndex + delimiter.length
        // 跳过转义符，未闭合的标记继续保留原文。
        var end = contentStart
        while (end <= source.length - delimiter.length) {
            if (source[end] == '\\') {
                end += 2
                continue
            }
            if (source.startsWith(delimiter, end)
                && (delimiter.startsWith("`") || canCloseDelimiter(source, end, delimiter))
            ) {
                return ParsedInline(
                    part = wrap(source.substring(contentStart, end)),
                    nextIndex = end + delimiter.length,
                )
            }
            end += 1
        }
        return null
    }

    private fun canOpenDelimiter(source: String, index: Int, delimiter: String): Boolean {
        val next = source.getOrNull(index + delimiter.length) ?: return false
        if (next.isWhitespace()) return false
        if (delimiter.contains('_')) {
            val previous = source.getOrNull(index - 1)
            if (previous?.isLetterOrDigit() == true && next.isLetterOrDigit()) return false
        }
        return true
    }

    private fun canCloseDelimiter(source: String, index: Int, delimiter: String): Boolean {
        val previous = source.getOrNull(index - 1) ?: return false
        if (previous.isWhitespace()) return false
        if (delimiter.contains('_')) {
            val next = source.getOrNull(index + delimiter.length)
            if (previous.isLetterOrDigit() && next?.isLetterOrDigit() == true) return false
        }
        return true
    }

    /** 平衡标签与 URL 内的括号，允许地址包含合法的括号片段。 */
    private fun parseLink(source: String, startIndex: Int): ParsedInline? {
        // 标签与 URL 分别计数，转义的括号不参与嵌套深度。
        var labelDepth = 0
        var labelEnd = -1
        var cursor = startIndex + 1
        while (cursor < source.length) {
            when {
                source[cursor] == '\\' -> cursor += 2
                source[cursor] == '[' -> {
                    labelDepth += 1
                    cursor += 1
                }

                source[cursor] == ']' && labelDepth == 0 -> {
                    labelEnd = cursor
                    break
                }

                source[cursor] == ']' -> {
                    labelDepth -= 1
                    cursor += 1
                }

                else -> cursor += 1
            }
        }
        val urlStart = labelEnd + 1
        if (labelEnd < 0 || urlStart >= source.length || source[urlStart] != '(') return null

        var nesting = 1
        var urlEnd = -1
        cursor = urlStart + 1
        while (cursor < source.length) {
            when {
                source[cursor] == '\\' -> cursor += 2
                source[cursor] == '(' -> {
                    nesting += 1
                    cursor += 1
                }

                source[cursor] == ')' -> {
                    nesting -= 1
                    if (nesting == 0) {
                        urlEnd = cursor
                        break
                    }
                    cursor += 1
                }

                source[cursor] == '\n' || source[cursor] == '\r' -> return null
                else -> cursor += 1
            }
        }
        if (urlEnd < 0) return null
        return ParsedInline(
            part = MarkdownInline.Link(
                content = parseInline(
                    source.substring(
                        startIndex + 1,
                        labelEnd
                    )
                )
            ),
            nextIndex = urlEnd + 1,
        )
    }

    private fun String.startsMarkdownBlock(): Boolean {
        val trimmedStart = trimStart()
        val trimmed = trim()
        return trimmedStart.startsWith("```")
            || trimmedStart.startsWith(">")
            || mDividerRegex.matches(this)
            || mHeadingRegex.matches(trimmed)
            || isListLine()
            || asImageLine() != null
            // HTML 产物（样式块、脚本、注释、图片或结构标签）同样是块级起点，防止被段落吞并。
            || trimmed.startsWith("<style", ignoreCase = true)
            || trimmed.startsWith("<script", ignoreCase = true)
            || trimmed.startsWith("<!--")
            || trimmed.startsWith("<!")
            || extractHtmlImages(trimmed) != null
    }

    private fun String.isListLine(): Boolean {
        return mUnorderedListRegex.matches(this) || mOrderedListRegex.matches(this)
    }

    private data class ParsedBlock(
        val block: MarkdownBlock,
        val nextIndex: Int
    )

    private data class ParsedInline(
        val part: MarkdownInline,
        val nextIndex: Int
    )

    /** 图片行支持的扩展名，裸链接必须以图片扩展名结尾才按图片渲染。 */
    private val IMAGE_LINE_EXTENSIONS = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "avif")

    /** Markdown 图片整行语法：![alt](url "title")。 */
    private val IMAGE_LINE_REGEX = Regex(
        pattern = "!\\[([^\\]]*)\\]\\(<(https?://[^>\\s]+)>\\)|!\\[([^\\]]*)\\]\\((https?://[^)\\s]+)(?:\\s+\"[^\"]*\")?\\)",
        option = RegexOption.IGNORE_CASE
    )

    /** 裸图片链接整行，允许包裹尖括号；第二个分组单独捕获尖括号内的地址。 */
    private val BARE_IMAGE_URL_REGEX = Regex(
        pattern = "<(https?://[^>\\s]+)>|https?://[^\\s\\)]+",
        option = RegexOption.IGNORE_CASE
    )

    /**
     * 判断整行是否是独立图片行。
     *
     * 命中 Markdown 图片语法直接返回；裸链接只有在以图片扩展名结尾时才视为图片，
     * 避免普通网页链接被误渲染成破图。
     *
     * @return 图片地址与替代文本，非图片行返回 null。
     */
    private fun String.asImageLine(): Pair<String, String>? {
        val trimmed = trim()
        IMAGE_LINE_REGEX.matchEntire(trimmed)?.let { match ->
            val url = match.groupValues[2].ifEmpty { match.groupValues[4] }
            val alt = match.groupValues[1].ifEmpty { match.groupValues[3] }
            return url to alt
        }
        if (!trimmed.contains("://") || trimmed.contains(' ') || trimmed.startsWith("!")) return null
        val bareMatch = BARE_IMAGE_URL_REGEX.matchEntire(trimmed) ?: return null
        // 尖括号包裹时使用捕获组，避免把闭合尖括号算进扩展名。
        val candidate = (bareMatch.groupValues.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: bareMatch.value)
            .trimEnd('.', ',', '，', '。', ')', '）')
        val path = candidate.substringBefore('?').substringBefore('#')
        val extension = path.substringAfterLast('.', "").lowercase()
        if (extension !in IMAGE_LINE_EXTENSIONS) return null
        return candidate to ""
    }

    /** HTML 图片提取结果：图片列表与剥离结构标签后的剩余文本。 */
    private class HtmlImageExtraction(
        val images: List<Pair<String, String>>,
        val leftover: String
    )

    /** HTML 图片标签；属性顺序任意，自闭合均可。 */
    private val mHtmlImgTagRegex = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)

    /** img 标签内 src 属性，双引号、单引号与无引号三种写法。 */
    private val mHtmlImgSrcRegex = Regex(
        pattern = """\bsrc\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))""",
        option = RegexOption.IGNORE_CASE
    )

    /** img 标签内 alt 属性，引号写法同 src。 */
    private val mHtmlImgAltRegex = Regex(
        pattern = """\balt\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))""",
        option = RegexOption.IGNORE_CASE
    )

    /** 包裹图片的结构标签；匹配后一律从展示文本中剥离。 */
    private val mHtmlStructuralTagRegex = Regex(
        pattern = """</?(?:a|div|label|span|p|ul|ol|li|table|tr|td|th|section|article|figure|figcaption|main|header|footer|b|i|u|em|strong|small|sub|sup|h[1-6]|details|summary|hr|font|center|blockquote|pre|code|body|html|head|title|mark|del|ins|kbd|samp|var|q|cite|time|data|abbr|address|aside|nav|big|tt|strike|dl|dt|dd|caption|thead|tbody|tfoot|colgroup|col|svg|video|audio|source|iframe|noscript|template|button|select|option|textarea|form|meta|link|base|area|map|object|embed|track|canvas|picture|portal|slot)\b[^>]*/?>|<input\b[^>]*/?>|<br\s*/?>""",
        option = RegexOption.IGNORE_CASE
    )

    /** 数字命名的 HTML 实体，十六进制与十进制两种写法。 */
    private val mHtmlNumericEntityRegex = Regex("""&#x([0-9a-fA-F]+);|&#(\d+);""", RegexOption.IGNORE_CASE)

    /** 常见命名 HTML 实体。 */
    private val mHtmlNamedEntities = mapOf(
        "amp" to "&",
        "lt" to "<",
        "gt" to ">",
        "quot" to "\"",
        "apos" to "'",
        "nbsp" to " ",
        "middot" to "·",
    )

    /**
     * 从包含 HTML 标记的行中提取图片。
     *
     * `<img>` 标签转换为图片地址与替代文本；包裹图片的结构标签一并剥离，
     * 剩余可见文本经实体解码后随 [HtmlImageExtraction.leftover] 返回。
     * 行内没有 HTML 标记时返回 null，交回普通 Markdown 流程处理。
     */
    private fun extractHtmlImages(line: String): HtmlImageExtraction? {
        if (!line.contains('<')) return null
        val images = mutableListOf<Pair<String, String>>()
        var text = line
        mHtmlImgTagRegex.findAll(text).toList().asReversed().forEach { match ->
            val tag = match.value
            val src = mHtmlImgSrcRegex.find(tag)?.groupValues?.let { groups ->
                groups[1].ifEmpty { groups[2].ifEmpty { groups[3] } }
            }
            if (!src.isNullOrBlank() && isSupportedImageUrl(src)) {
                val alt = mHtmlImgAltRegex.find(tag)?.groupValues?.let { groups ->
                    decodeHtmlEntities(groups[1].ifEmpty { groups[2].ifEmpty { groups[3] } })
                }.orEmpty()
                images += src to alt
            }
            text = text.replaceRange(match.range, " ")
        }
        val hadMarkup = text != line || mHtmlStructuralTagRegex.containsMatchIn(text)
        if (!hadMarkup) return null
        text = mHtmlStructuralTagRegex.replace(text, " ")
        text = decodeHtmlEntities(text).replace(Regex("""\s{2,}"""), " ").trim()
        return HtmlImageExtraction(images = images, leftover = text)
    }

    /**
     * 判断剥离后的剩余文本是否值得单独成段。
     *
     * 纯符号残渣（如切换箭头实体）不产生空段落；判断只作用于确认含标记的行，
     * 普通正文里的省略号等标点行不受影响。
     */
    private fun isRenderableLeftover(leftover: String): Boolean {
        return leftover.isNotBlank() && leftover.any { it.isLetterOrDigit() }
    }

    /** 解码常见 HTML 实体，未知命名实体保持原样。 */
    private fun decodeHtmlEntities(source: String): String {
        if (!source.contains('&')) return source
        val numeric = mHtmlNumericEntityRegex.replace(source) { match ->
            val hex = match.groupValues[1]
            val decimal = match.groupValues[2]
            val code = if (hex.isNotEmpty()) hex.toInt(16) else decimal.toInt()
            if (code in 1..Char.MAX_VALUE.code) code.toChar().toString() else ""
        }
        return Regex("""&([a-zA-Z]+);""").replace(numeric) { match ->
            mHtmlNamedEntities[match.groupValues[1].lowercase()] ?: match.value
        }
    }

    /** 图片地址只接受 http(s) 链接与 data URI，相对路径交回普通文本。 */
    private fun isSupportedImageUrl(src: String): Boolean {
        val lower = src.lowercase()
        return lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("data:image/")
    }

    /** 从 startIndex 起跳过直到出现终止标记（含）的行；未出现则消费到消息末尾。 */
    private fun skipHtmlBlock(lines: List<String>, startIndex: Int, terminator: String): Int {
        var index = startIndex
        while (index < lines.size) {
            if (lines[index].contains(terminator, ignoreCase = true)) return index + 1
            index += 1
        }
        return index
    }
}
