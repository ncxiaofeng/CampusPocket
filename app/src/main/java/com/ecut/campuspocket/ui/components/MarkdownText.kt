package com.ecut.campuspocket.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

// ---------------------------------------------------------------------------
// 数据模型：纯 Kotlin，无 Android / Compose 依赖，便于 JVM 单元测试。
// ---------------------------------------------------------------------------

/** 一个块级 Markdown 节点。 */
sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class BulletItem(val indent: Int, val text: String) : MdBlock
    data class NumberedItem(val number: String, val indent: Int, val text: String) : MdBlock
    data class Blockquote(val text: String) : MdBlock
    data class CodeBlock(val code: String) : MdBlock
    data object Divider : MdBlock
    data class Paragraph(val text: String) : MdBlock
}

/** 一个行内 Markdown 节点。 */
sealed interface MdInline {
    data class Bold(val text: String) : MdInline
    data class Italic(val text: String) : MdInline
    data class Strike(val text: String) : MdInline
    data class Code(val text: String) : MdInline
    data class Link(val label: String, val url: String) : MdInline
    data class Plain(val text: String) : MdInline
}

// ---------------------------------------------------------------------------
// 纯逻辑解析层
// ---------------------------------------------------------------------------

/** 把 Markdown 正文拆成块列表；兼容 CRLF / LF / CR，空输入返回空列表。 */
fun parseMarkdownBlocks(markdown: String): List<MdBlock> {
    if (markdown.isEmpty()) return emptyList()
    val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val blocks = mutableListOf<MdBlock>()
    var paragraph = mutableListOf<String>()

    fun flushParagraph() {
        if (paragraph.isNotEmpty()) {
            blocks += MdBlock.Paragraph(paragraph.joinToString(" ").trim())
            paragraph = mutableListOf()
        }
    }

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        if (trimmed.isEmpty()) {
            flushParagraph()
            i++
            continue
        }

        // 围栏代码块：``` 或 ~~~（可带语言标记，此处仅保留代码正文）。
        val fence = FENCE.matchEntire(trimmed)
        if (fence != null) {
            flushParagraph()
            val marker = fence.groupValues[1]
            val body = mutableListOf<String>()
            i++
            while (i < lines.size &&
                FENCE.matchEntire(lines[i].trim())?.groupValues?.getOrNull(1) != marker
            ) {
                body += lines[i]
                i++
            }
            if (i < lines.size) i++ // 跳过闭合围栏；未闭合时安全到达文末。
            blocks += MdBlock.CodeBlock(body.joinToString("\n").trimEnd())
            continue
        }

        // 分割线优先于列表符号判断（例如 "---"）。
        if (DIVIDER.matches(trimmed)) {
            flushParagraph()
            blocks += MdBlock.Divider
            i++
            continue
        }

        val heading = HEADING.matchEntire(trimmed)
        if (heading != null) {
            flushParagraph()
            val level = heading.groupValues[1].length.coerceIn(1, 4)
            blocks += MdBlock.Heading(level, heading.groupValues[2].trim())
            i++
            continue
        }

        val numbered = NUMBERED.matchEntire(line)
        if (numbered != null) {
            flushParagraph()
            blocks += MdBlock.NumberedItem(
                number = numbered.groupValues[2],
                indent = numbered.groupValues[1].length,
                text = numbered.groupValues[3].trim()
            )
            i++
            continue
        }

        val bullet = BULLET.matchEntire(line)
        if (bullet != null) {
            flushParagraph()
            blocks += MdBlock.BulletItem(
                indent = bullet.groupValues[1].length,
                text = bullet.groupValues[3].trim()
            )
            i++
            continue
        }

        if (trimmed.startsWith(">")) {
            flushParagraph()
            val quote = StringBuilder(trimmed.removePrefix(">").trimStart())
            var j = i + 1
            // 连续的引用行合并为一条引用块。
            while (j < lines.size && lines[j].trim().startsWith(">")) {
                quote.append(' ').append(lines[j].trim().removePrefix(">").trimStart())
                j++
            }
            blocks += MdBlock.Blockquote(quote.toString().trim())
            i = j
            continue
        }

        paragraph += trimmed
        i++
    }
    flushParagraph()
    return blocks
}

/**
 * 把行内文本解析为样式片段。未闭合的标记按原文本回退，绝不抛异常。
 */
fun parseMarkdownInline(text: String): List<MdInline> {
    if (text.isBlank()) return emptyList()
    val result = mutableListOf<MdInline>()
    var plain = StringBuilder()

    fun flushPlain() {
        if (plain.isNotEmpty()) {
            result += MdInline.Plain(plain.toString())
            plain = StringBuilder()
        }
    }

    var i = 0
    while (i < text.length) {
        val rest = text.substring(i)
        val candidate = inlineCandidateAt(rest)
        if (candidate != null) {
            flushPlain()
            result += candidate.node
            i += candidate.length
            continue
        }
        plain.append(text[i])
        i++
    }
    flushPlain()

    // 合并相邻 Plain，保持输出稳定。
    val merged = mutableListOf<MdInline>()
    for (part in result) {
        val last = merged.lastOrNull()
        if (part is MdInline.Plain && last is MdInline.Plain) {
            merged[merged.lastIndex] = MdInline.Plain(last.text + part.text)
        } else {
            merged += part
        }
    }
    return merged
}

private val FENCE = Regex("^(`{3,}|~{3,})(?:[^`~]*)?$")
private val DIVIDER = Regex("^(?:-{3,}|\\*{3,}|_{3,})$")
private val HEADING = Regex("^(#{1,4})\\s+(.*)$")
private val NUMBERED = Regex("^(\\s*)([0-9]+[.)])\\s+(.*)$")
private val BULLET = Regex("^(\\s*)([-*+])\\s+(.*)$")

internal data class InlineCandidate(val node: MdInline, val length: Int)

/** 在 rest 起始位置尝试匹配一个行内标记，失败返回 null。 */
private fun inlineCandidateAt(rest: String): InlineCandidate? {
    // 行内代码：`code`（不允许跨行）
    if (rest.startsWith("`")) {
        val end = rest.indexOf('`', startIndex = 1)
        if (end > 1) {
            val code = rest.substring(1, end)
            if (!code.contains('\n')) {
                return InlineCandidate(MdInline.Code(code), end + 1)
            }
        }
        return null
    }

    // 图片语法 ![label](url) 不单独支持，回退为普通文本中的 '!' 后继续解析链接。
    // 链接：[label](url)
    if (rest.startsWith("[")) {
        val labelEnd = rest.indexOf(']', startIndex = 1)
        if (labelEnd > 1 && labelEnd + 1 < rest.length && rest[labelEnd + 1] == '(') {
            val urlEnd = rest.indexOf(')', startIndex = labelEnd + 2)
            if (urlEnd > labelEnd + 1) {
                val label = rest.substring(1, labelEnd)
                val url = rest.substring(labelEnd + 2, urlEnd)
                if (url.isNotBlank() && !label.contains('\n')) {
                    return InlineCandidate(MdInline.Link(label, url), urlEnd + 1)
                }
            }
        }
        return null
    }

    // 粗体：**text**
    if (rest.startsWith("**")) {
        val end = rest.indexOf("**", startIndex = 2)
        if (end > 2) {
            return InlineCandidate(MdInline.Bold(rest.substring(2, end)), end + 2)
        }
        // 未闭合时按单个 '*' 回退，让后续文本仍可被解析。
        return null
    }

    // 删除线：~~text~~
    if (rest.startsWith("~~")) {
        val end = rest.indexOf("~~", startIndex = 2)
        if (end > 2) {
            return InlineCandidate(MdInline.Strike(rest.substring(2, end)), end + 2)
        }
        return null
    }

    // 斜体：*text*（单星号，且下一个字符非 '*'）
    if (rest.startsWith("*") && (rest.length < 2 || rest[1] != '*')) {
        val end = rest.indexOf('*', startIndex = 1)
        if (end > 1) {
            return InlineCandidate(MdInline.Italic(rest.substring(1, end)), end + 1)
        }
    }
    return null
}

// ---------------------------------------------------------------------------
// Compose 渲染层
// ---------------------------------------------------------------------------

/**
 * 极简 Markdown 渲染器：把 [parseMarkdownBlocks] / [parseMarkdownInline] 的结果
 *  Compose 化，不依赖任何第三方 Markdown 库。
 *
 * @param onOpenUrl 行内链接被点击时回调；为 null 时不处理点击。
 */
@Composable
fun MarkdownContent(
    markdown: String,
    onOpenUrl: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val blocks = parseMarkdownBlocks(markdown)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> MarkdownHeading(block)
                is MdBlock.BulletItem -> MarkdownBullet(block, onOpenUrl)
                is MdBlock.NumberedItem -> MarkdownNumbered(block, onOpenUrl)
                is MdBlock.Blockquote -> MarkdownQuote(block, onOpenUrl)
                is MdBlock.CodeBlock -> MarkdownCode(block.code)
                MdBlock.Divider -> MarkdownDivider()
                is MdBlock.Paragraph -> MarkdownInlineText(block.text, onOpenUrl)
            }
        }
    }
}

@Composable
private fun MarkdownHeading(heading: MdBlock.Heading) {
    val style = when (heading.level) {
        1 -> MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
        2 -> MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
        3 -> MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
        else -> MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
    }
    Text(
        text = heading.text,
        style = style,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = if (heading.level <= 2) 6.dp else 2.dp)
    )
}

@Composable
private fun MarkdownBullet(item: MdBlock.BulletItem, onOpenUrl: ((String) -> Unit)?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (item.indent * 12).dp),
        horizontalArrangement = Arrangement.Start
    ) {
        Text(
            text = "•",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(end = 6.dp)
        )
        MarkdownInlineText(
            text = item.text,
            onOpenUrl = onOpenUrl,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun MarkdownNumbered(item: MdBlock.NumberedItem, onOpenUrl: ((String) -> Unit)?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (item.indent * 12).dp),
        horizontalArrangement = Arrangement.Start
    ) {
        Text(
            text = item.number,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.width(28.dp)
        )
        MarkdownInlineText(
            text = item.text,
            onOpenUrl = onOpenUrl,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun MarkdownQuote(block: MdBlock.Blockquote, onOpenUrl: ((String) -> Unit)?) {
    val barColor = MaterialTheme.colorScheme.primary
    val bgColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.06f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
    ) {
        Box(
            Modifier
                .width(3.dp)
                .padding(vertical = 2.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(barColor)
        )
        MarkdownInlineText(
            text = block.text,
            onOpenUrl = onOpenUrl,
            style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun MarkdownCode(code: String) {
    if (code.isEmpty()) return
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(
            text = code,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun MarkdownDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .padding(vertical = 2.dp)
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
    )
}

@Composable
private fun MarkdownInlineText(
    text: String,
    onOpenUrl: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    val inlines = parseMarkdownInline(text)
    val linkColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
    val annotated = buildAnnotatedString {
        inlines.forEach { inline ->
            when (inline) {
                is MdInline.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    append(inline.text)
                }
                is MdInline.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    append(inline.text)
                }
                is MdInline.Strike -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                    append(inline.text)
                }
                is MdInline.Code -> withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = codeBg
                    )
                ) {
                    append(inline.text)
                }
                is MdInline.Link -> {
                    val linkStyle = SpanStyle(
                        color = linkColor,
                        textDecoration = TextDecoration.Underline
                    )
                    val annotation = LinkAnnotation.Clickable(
                        tag = inline.url,
                        styles = TextLinkStyles(style = linkStyle)
                    ) { _ -> onOpenUrl?.invoke(inline.url) }
                    withLink(annotation) { append(inline.label) }
                }
                is MdInline.Plain -> append(inline.text)
            }
        }
    }
    Text(
        text = annotated,
        style = style,
        color = color,
        modifier = modifier
    )
}
