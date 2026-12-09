package com.shiye.reader.ui.html

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.shiye.reader.data.isParagraphLike
import com.shiye.reader.ui.theme.readingGap

/**
 * 正文 HTML 的最小渲染器。
 *
 * 为什么不用现成库：需求限定依赖只有 androidx / Coil / kotlinx-serialization，
 * 所以既不能引 Jsoup 也不能引 richtext。这里只覆盖阅读场景真正会遇到的那一小撮标签：
 * p / br / h1-h6 / ul / ol / li / blockquote / pre / code / strong / b / em / i / u / s /
 * a / img / hr / figure / figcaption / table(降级为段落)。
 *
 * 两个有意为之的取舍：
 * 1. 文本里的空行会被当成段落分隔，而不是像浏览器那样完全折叠成空格。真实数据里
 *    大量文章的 content 是「纯文本塞进 <p>」，严格按 HTML 语义折叠会让整篇只剩一段，
 *    阅读体验反而更差。
 * 2. script / style / head / nav / footer / aside / form / svg 等非正文节点在解析前直接剥掉，
 *    这样即使 rawHtml 抓的是整页，也不会把导航文字读进正文。
 */
sealed interface HtmlBlock {
    data class Heading(val level: Int, val text: AnnotatedString) : HtmlBlock
    data class Paragraph(val text: AnnotatedString) : HtmlBlock
    data class ListItem(
        val ordered: Boolean,
        val number: Int,
        val depth: Int,
        val text: AnnotatedString
    ) : HtmlBlock

    data class Quote(val text: AnnotatedString) : HtmlBlock
    data class CodeBlock(val text: String) : HtmlBlock
    data class Image(val url: String, val alt: String) : HtmlBlock
    data object Divider : HtmlBlock
}

// ------------------------------------------------------------------ 解析入口

object Html {

    private val BLOCK_TAG_REGEX = Regex(
        "<(?:p|div|br|h[1-6]|ul|ol|li|img|a|strong|b|em|i|blockquote|pre|code|table|figure|span|section)\\b",
        RegexOption.IGNORE_CASE
    )

    /** 是否值得按 HTML 解析：必须真的出现正文类标签，避免 "a < b" 这种文本被误判 */
    fun looksLikeHtml(raw: String?): Boolean {
        val s = raw?.trim().orEmpty()
        if (s.length < 8) return false
        return BLOCK_TAG_REGEX.containsMatchIn(s)
    }

    /**
     * 从 rawHtml 里取出正文片段。优先 <article>，其次 <main>，最后 <body>；
     * 都没有就整段交给解析器（脏数据兜底）。
     */
    fun bodyOf(raw: String): String {
        val cleaned = stripNoise(raw)
        return innerOf(cleaned, "article")
            ?: innerOf(cleaned, "main")
            ?: innerOf(cleaned, "body")
            ?: cleaned
    }

    private fun stripNoise(raw: String): String {
        var s = raw
        for (tag in listOf("script", "style", "head", "nav", "footer", "aside", "form", "svg", "iframe", "noscript", "template")) {
            s = Regex("<$tag\\b[^>]*>.*?</$tag\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .replace(s, " ")
        }
        s = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL).replace(s, " ")
        return s
    }

    private fun innerOf(html: String, tag: String): String? {
        val open = Regex("<$tag\\b[^>]*>", RegexOption.IGNORE_CASE).find(html) ?: return null
        val close = Regex("</$tag\\s*>", RegexOption.IGNORE_CASE).findAll(html).lastOrNull() ?: return null
        if (close.range.first <= open.range.last) return null
        return html.substring(open.range.last + 1, close.range.first)
    }

    fun parse(raw: String, linkColor: Color, baseUrl: String? = null): List<HtmlBlock> =
        Parser(stripNoise(raw), linkColor, baseUrl).run()

    /** `<br>` 和块级标签的收尾都当换行 */
    private val BR_TAG = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)

    private val BLOCK_END_TAG = Regex(
        "</(?:p|div|section|article|header|h[1-6]|li|ul|ol|dl|dd|dt|tr|blockquote|pre|figure|figcaption)\\s*>",
        RegexOption.IGNORE_CASE
    )

    /** 剩下的所有标签（`<a>` / `<span>` / `<img>` …）直接丢掉 */
    private val ANY_TAG = Regex("</?[a-zA-Z][^>]*>")

    /**
     * 按「逐句分段」的要求把 HTML 压成纯净文本：标签全不要，`<br>` 与块级标签的收尾
     * 换成换行符，实体解码。行内标签不插空格 —— `他<b>说</b>道` 得还原成 `他说道`。
     *
     * 噪声节点（script/style/nav/footer…）先剥掉，否则整页 rawHtml 会把导航文字读进来。
     */
    fun toPlainText(raw: String): String {
        var s = bodyOf(raw)
        s = BR_TAG.replace(s, "\n")
        s = BLOCK_END_TAG.replace(s, "\n")
        s = ANY_TAG.replace(s, "")
        s = decodeEntities(s)
        return s.replace('\r', '\n').replace(Regex("[ \\t\\u00A0]+"), " ")
    }
}

// ------------------------------------------------------------------ 解析实现

private class Parser(
    private val src: String,
    private val linkColor: Color,
    private val baseUrl: String?
) {

    private enum class Kind { NONE, PARAGRAPH, HEADING, QUOTE, LIST, CODE, CAPTION }

    private val blocks = mutableListOf<HtmlBlock>()
    private var run = TextRun()

    private var kind = Kind.NONE
    private var headingLevel = 2
    private var listNumber = 0
    private var preserveWhitespace = false

    /** 嵌套列表栈：true = <ol>，false = <ul> */
    private val listStack = mutableListOf<Boolean>()

    /** 行内上下文：记录当前生效的加粗/斜体/代码/链接 */
    private val inline = mutableListOf<Pair<String, String?>>()

    private var pos = 0

    fun run(): List<HtmlBlock> {
        while (pos < src.length) {
            val lt = src.indexOf('<', pos)
            if (lt < 0) {
                appendText(src.substring(pos))
                break
            }
            if (lt > pos) appendText(src.substring(pos, lt))
            if (src.startsWith("<!--", lt)) {
                val end = src.indexOf("-->", lt)
                pos = if (end < 0) src.length else end + 3
                continue
            }
            val gt = findTagEnd(lt)
            if (gt < 0) {                       // 未闭合的 '<'，当普通文本
                appendText(src.substring(lt))
                break
            }
            handleTag(src.substring(lt + 1, gt))
            pos = gt + 1
        }
        flush()
        return blocks
    }

    /** 找标签结束的 '>'，跳过引号里的内容（属性值里可能有 '>'） */
    private fun findTagEnd(from: Int): Int {
        var i = from + 1
        var quote = 0.toChar()
        while (i < src.length) {
            val c = src[i]
            when {
                quote != 0.toChar() -> if (c == quote) quote = 0.toChar()
                c == '"' || c == '\'' -> quote = c
                c == '>' -> return i
            }
            i++
        }
        return -1
    }

    private fun handleTag(rawTag: String) {
        val tag = rawTag.trim()
        if (tag.isEmpty() || tag.startsWith("!") || tag.startsWith("?")) return
        val isEnd = tag.startsWith("/")
        val body = if (isEnd) tag.substring(1).trim() else tag
        val selfClosing = body.endsWith("/")
        val nameEnd = body.indexOfFirst { it.isWhitespace() || it == '/' }
        val name = (if (nameEnd < 0) body else body.substring(0, nameEnd)).lowercase()
        if (name.isEmpty()) return
        val attrText = if (nameEnd < 0) "" else body.substring(nameEnd)

        if (isEnd) onEndTag(name) else onStartTag(name, attrText, selfClosing)
    }

    private fun onStartTag(name: String, attrs: String, selfClosing: Boolean) {
        when (name) {
            "p", "div", "section", "article", "header", "dl", "dd", "dt", "table", "tr", "td", "th" -> {
                if (kind == Kind.NONE) { flush(); kind = Kind.PARAGRAPH }
            }

            "h1", "h2", "h3", "h4", "h5", "h6" -> {
                flush()
                kind = Kind.HEADING
                headingLevel = name.substring(1).toIntOrNull() ?: 2
            }

            "blockquote" -> {
                flush()
                kind = Kind.QUOTE
            }

            "pre" -> {
                flush()
                kind = Kind.CODE
                preserveWhitespace = true
            }

            "figure", "figcaption", "caption" -> {
                flush()
                kind = Kind.CAPTION
            }

            "ul", "ol" -> {
                flush()
                if (name == "ol") listNumber = 0
                listStack += (name == "ol")
            }

            "li" -> {
                flush()
                kind = Kind.LIST
            }

            "br" -> appendRaw("\n")

            "hr" -> {
                flush()
                blocks += HtmlBlock.Divider
            }

            "img" -> {
                flush()
                val src = attr(attrs, "src") ?: attr(attrs, "data-src") ?: attr(attrs, "data-original")
                val url = resolveUrl(src)
                if (url != null) {
                    blocks += HtmlBlock.Image(url, attr(attrs, "alt").orEmpty())
                }
            }

            "a" -> if (!selfClosing) inline += name to attr(attrs, "href")
            "b", "strong", "i", "em", "cite", "code", "kbd", "samp", "u", "ins", "s", "del", "strike", "tt", "mark",
            "span", "small", "sub", "sup", "font" -> if (!selfClosing) inline += name to null

            else -> Unit
        }
    }

    private fun onEndTag(name: String) {
        when (name) {
            "p", "div", "section", "article", "header", "dl", "dd", "dt", "table", "tr", "td", "th" ->
                if (kind == Kind.PARAGRAPH) { flush(); kind = Kind.NONE }

            "h1", "h2", "h3", "h4", "h5", "h6" -> if (kind == Kind.HEADING) { flush(); kind = Kind.NONE }

            "blockquote" -> if (kind == Kind.QUOTE) { flush(); kind = Kind.NONE }

            "pre" -> {
                if (kind == Kind.CODE) flush()
                kind = Kind.NONE
                preserveWhitespace = false
            }

            "figure", "figcaption", "caption" -> if (kind == Kind.CAPTION) { flush(); kind = Kind.NONE }

            "ul", "ol" -> {
                flush()
                if (listStack.isNotEmpty()) listStack.removeAt(listStack.lastIndex)
            }

            "li" -> if (kind == Kind.LIST) { flush(); kind = Kind.NONE }

            else -> Unit
        }
        if (inline.isNotEmpty() && inline.last().first == name) inline.removeAt(inline.lastIndex)
    }

    private fun attr(attrs: String, key: String): String? {
        val m = Regex("""\b$key\s*=\s*("([^"]*)"|'([^']*)'|([^\s/>]+))""", RegexOption.IGNORE_CASE).find(attrs)
            ?: return null
        val v = m.groupValues[2].ifEmpty { m.groupValues[3].ifEmpty { m.groupValues[4] } }
        return decodeEntities(v).takeIf { it.isNotBlank() }
    }

    private fun appendText(raw: String) {
        if (raw.isEmpty()) return
        val decoded = decodeEntities(raw)
        if (preserveWhitespace) {
            appendRaw(decoded)
            return
        }
        // 空格/制表符折叠，单个换行当空格，空行当段落分隔
        val normalized = decoded.replace('\r', ' ').replace(Regex("[ \\t\\u00A0]+"), " ")
        var idx = 0
        val blank = Regex("\\n\\s*\\n")
        while (true) {
            val m = blank.find(normalized, idx)
            if (m == null) {
                appendRaw(normalized.substring(idx).replace('\n', ' '))
                break
            }
            appendRaw(normalized.substring(idx, m.range.first).replace('\n', ' '))
            flush(keepKind = true)
            idx = m.range.last + 1
        }
    }

    private fun appendRaw(text: String) {
        val style = currentStyle()
        run.append(text, style, currentHref())
    }

    private fun currentHref(): String? = inline.lastOrNull { it.first == "a" }?.second

    private fun currentStyle(): SpanStyle? {
        var bold = false
        var italic = false
        var mono = false
        var underline = false
        var strike = false
        for ((name, _) in inline) {
            when (name) {
                "b", "strong" -> bold = true
                "i", "em", "cite" -> italic = true
                "code", "kbd", "samp", "tt" -> mono = true
                "u", "ins" -> underline = true
                "s", "del", "strike" -> strike = true
            }
        }
        if (!bold && !italic && !mono && !underline && !strike) return null
        return SpanStyle(
            fontWeight = if (bold) FontWeight.SemiBold else null,
            fontStyle = if (italic) FontStyle.Italic else null,
            fontFamily = if (mono) FontFamily.Monospace else null,
            textDecoration = when {
                underline && strike -> TextDecoration.combine(
                    listOf(TextDecoration.Underline, TextDecoration.LineThrough)
                )

                underline -> TextDecoration.Underline
                strike -> TextDecoration.LineThrough
                else -> null
            }
        )
    }

    private fun flush(keepKind: Boolean = false) {
        val built = run.build(linkColor)
        if (built != null) {
            when (kind) {
                Kind.HEADING -> blocks += HtmlBlock.Heading(headingLevel.coerceIn(1, 6), built)
                Kind.QUOTE -> blocks += HtmlBlock.Quote(built)
                Kind.LIST -> {
                    listNumber += 1
                    blocks += HtmlBlock.ListItem(
                        ordered = listStack.lastOrNull() == true,
                        number = listNumber,
                        depth = (listStack.size - 1).coerceAtLeast(0),
                        text = built
                    )
                }

                Kind.CODE -> blocks += HtmlBlock.CodeBlock(run.rawText())
                // 段落里可能还塞着 <br> 或 \n 撑出来的多段，按同一套规则再切一次
                Kind.CAPTION, Kind.NONE, Kind.PARAGRAPH ->
                    splitParagraphBlock(built).forEach { blocks += HtmlBlock.Paragraph(it) }
            }
        }
        run = TextRun()
        if (!keepKind) kind = Kind.NONE else if (kind == Kind.NONE) kind = Kind.PARAGRAPH
    }

    /**
     * 一个段落块里可能还带着换行：`<br><br>` 的空行、或者正文里直接写死的 `\n`。
     * 用和纯文本兜底相同的规则判断 —— 这些行是「一行一段」就拆成多个段落块，让它们
     * 拿到统一的 1em 段间距；是「按宽度硬折行」就原样保留（拆开会把一句话劈成两段）。
     */
    private fun splitParagraphBlock(built: AnnotatedString): List<AnnotatedString> {
        val raw = built.text
        if (raw.indexOf('\n') < 0) return listOf(built)
        val ranges = mutableListOf<IntRange>()
        var lineStart = 0
        for (i in 0..raw.length) {
            if (i == raw.length || raw[i] == '\n') {
                var blank = true
                for (j in lineStart until i) if (!raw[j].isWhitespace()) { blank = false; break }
                if (!blank) {
                    var from = lineStart
                    var to = i - 1
                    // 只裁 ASCII 空白：段首的全角空格是中文小说的缩进，得留着
                    while (from <= to && raw[from].isLineSpace()) from++
                    while (to >= from && raw[to].isLineSpace()) to--
                    if (to >= from) ranges += from..to
                }
                lineStart = i + 1
            }
        }
        if (ranges.size < 2) return listOf(built)
        val texts = ranges.map { raw.substring(it.first, it.last + 1).trim() }
        if (!isParagraphLike(texts)) return listOf(built)
        return ranges.map { built.subSequence(it.first, it.last + 1) }
    }

    /** 换行/半角空格/制表符 —— 段内缩进用的全角空格不算 */
    private fun Char.isLineSpace(): Boolean = this == ' ' || this == '\t' || this == '\r' || this == '\n'

    private fun resolveUrl(raw: String?): String? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        if (s.startsWith("data:", true) && s.contains("image", true)) return s
        if (s.startsWith("http://", true) || s.startsWith("https://", true)) return s
        if (s.startsWith("//")) return "https:$s"
        val base = baseUrl?.trim().orEmpty()
        if (!base.startsWith("http", true)) return null
        return if (s.startsWith("/")) {
            val schemeEnd = base.indexOf("://") + 3
            val slash = base.indexOf('/', schemeEnd)
            (if (slash > 0) base.substring(0, slash) else base) + s
        } else {
            val cut = base.lastIndexOf('/')
            if (cut > schemeEnd(base)) base.substring(0, cut + 1) + s else null
        }
    }

    private fun schemeEnd(base: String): Int = base.indexOf("://") + 3
}

/** 累积中的一段行内文本，带样式和链接区间；构建时统一裁掉首尾空白 */
private class TextRun {

    private val text = StringBuilder()
    private val styles = mutableListOf<Triple<Int, Int, SpanStyle>>()
    private val links = mutableListOf<Triple<Int, Int, String>>()

    fun append(segment: String, style: SpanStyle?, href: String?) {
        if (segment.isEmpty()) return
        val start = text.length
        text.append(segment)
        val end = text.length
        if (style != null) styles += Triple(start, end, style)
        if (href != null) links += Triple(start, end, href)
    }

    fun rawText(): String = text.toString().trim('\n', ' ', '\t')

    fun build(linkColor: Color): AnnotatedString? {
        val raw = text.toString()
        val first = raw.indexOfFirst { !it.isWhitespace() }
        if (first < 0) return null
        val last = raw.indexOfLast { !it.isWhitespace() } + 1
        val body = raw.substring(first, last)
        if (body.isEmpty()) return null
        val builder = AnnotatedString.Builder(body)
        styles.forEach { (s, e, style) ->
            val from = (s - first).coerceAtLeast(0)
            val to = (e - first).coerceAtMost(body.length)
            if (to > from) builder.addStyle(style, from, to)
        }
        links.forEach { (s, e, href) ->
            val from = (s - first).coerceAtLeast(0)
            val to = (e - first).coerceAtMost(body.length)
            if (to > from) {
                builder.addLink(
                    LinkAnnotation.Url(
                        href,
                        TextLinkStyles(
                            SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
                        )
                    ),
                    from,
                    to
                )
            }
        }
        return builder.toAnnotatedString()
    }
}

// ------------------------------------------------------------------ 渲染

/**
 * 把解析结果画成正文。段间距、标题层级、列表缩进、代码块、配图都在这里决定，
 * 字号跟随 [style]（详情页的阅读字号设置）。
 */
@Composable
fun HtmlBody(
    blocks: List<HtmlBlock>,
    style: TextStyle,
    color: Color
) {
    val scheme = MaterialTheme.colorScheme
    // 段间距统一按字号派发（1em），不再写死 dp —— 三档字号下的疏密才一致
    val gap = readingGap(style)
    Column(modifier = Modifier.fillMaxWidth()) {
        blocks.forEach { block ->
            when (block) {
                is HtmlBlock.Heading -> {
                    val scale = when (block.level) {
                        1 -> 1.5f
                        2 -> 1.3f
                        3 -> 1.15f
                        else -> 1.05f
                    }
                    Text(
                        text = block.text,
                        style = style.copy(
                            fontSize = style.fontSize * scale,
                            lineHeight = style.fontSize * scale * 1.45f,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = color,
                        modifier = Modifier.padding(top = gap * 1.2f, bottom = gap * 0.5f)
                    )
                }

                is HtmlBlock.Paragraph -> Text(
                    text = block.text,
                    style = style,
                    color = color,
                    modifier = Modifier.padding(bottom = gap)
                )

                is HtmlBlock.ListItem -> Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = (block.depth * 16).dp, bottom = gap * 0.42f)
                ) {
                    Text(
                        text = if (block.ordered) "${block.number}." else "•",
                        style = style,
                        color = scheme.primary,
                        modifier = Modifier.width(if (block.ordered) 28.dp else 18.dp)
                    )
                    Text(text = block.text, style = style, color = color)
                }

                is HtmlBlock.Quote -> Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = gap * 0.3f)
                        .height(IntrinsicSize.Min)
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .fillMaxHeight()
                            .background(scheme.primary.copy(alpha = 0.45f), RoundedCornerShape(2.dp))
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = block.text,
                        style = style.copy(fontStyle = FontStyle.Italic),
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = gap * 0.3f)
                    )
                }

                is HtmlBlock.CodeBlock -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = gap)
                        .background(scheme.surfaceContainer, RoundedCornerShape(12.dp))
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Text(
                        text = block.text,
                        style = style.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = (style.fontSize.value * 0.86f).sp,
                            lineHeight = (style.fontSize.value * 0.86f * 1.5f).sp
                        ),
                        color = color
                    )
                }

                is HtmlBlock.Image -> HtmlImage(url = block.url, alt = block.alt, gap = gap)

                HtmlBlock.Divider -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = gap * 0.85f)
                        .height(1.dp)
                        .background(scheme.outlineVariant.copy(alpha = 0.6f))
                )
            }
        }
    }
}

@Composable
private fun HtmlImage(url: String, alt: String, gap: Dp) {
    val scheme = MaterialTheme.colorScheme
    // 点击配图同样是「用浏览器打开」，和正文里的 <a> 走同一个 UriHandler
    val uriHandler = LocalUriHandler.current
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = gap)) {
        val shape = RoundedCornerShape(14.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(scheme.surfaceContainerHigh)
                .clickable { runCatching { uriHandler.openUri(url) } },
            contentAlignment = Alignment.Center
        ) {
            val context = LocalContext.current
            val request = remember(url, context) {
                ImageRequest.Builder(context)
                    .data(url)
                    .crossfade(true)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = alt.ifBlank { null },
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (alt.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = alt,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant
            )
        }
    }
}

// ------------------------------------------------------------------ 实体解码

private val NAMED_ENTITIES = mapOf(
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
    "nbsp" to "\u00A0", "ensp" to "\u2002", "emsp" to "\u2003", "thinsp" to "\u2009",
    "hellip" to "…", "mdash" to "—", "ndash" to "–", "middot" to "·", "bull" to "•",
    "copy" to "©", "reg" to "®", "trade" to "™", "deg" to "°", "plusmn" to "±",
    "times" to "×", "divide" to "÷", "laquo" to "«", "raquo" to "»",
    "ldquo" to "“", "rdquo" to "”", "lsquo" to "‘", "rsquo" to "’",
    "larr" to "←", "rarr" to "→", "uarr" to "↑", "darr" to "↓",
    "euro" to "€", "pound" to "£", "yen" to "¥", "sect" to "§", "para" to "¶",
    "frac12" to "½", "frac14" to "¼"
)

private val ENTITY_REGEX = Regex("&(#[xX]?[0-9a-fA-F]+|[a-zA-Z][a-zA-Z0-9]{1,10});")

internal fun decodeEntities(input: String): String {
    if (input.indexOf('&') < 0) return input
    return ENTITY_REGEX.replace(input) { m ->
        val token = m.groupValues[1]
        when {
            token.startsWith("#x", true) || token.startsWith("#X", true) ->
                token.substring(2).toIntOrNull(16)?.let { it.toChar().toString() } ?: m.value

            token.startsWith("#") ->
                token.substring(1).toIntOrNull()?.let { it.toChar().toString() } ?: m.value

            else -> NAMED_ENTITIES[token.lowercase()] ?: m.value
        }
    }
}
