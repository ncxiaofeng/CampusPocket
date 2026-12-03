package com.ecut.campuspocket.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {

    @Test
    fun `empty input returns empty blocks and inlines`() {
        assertEquals(emptyList<MdBlock>(), parseMarkdownBlocks(""))
        assertEquals(emptyList<MdInline>(), parseMarkdownInline(""))
    }

    @Test
    fun `headings levels one through four`() {
        val blocks = parseMarkdownBlocks("# H1\n## H2\n### H3\n#### H4\n##### H5")
        assertEquals(
            listOf(
                MdBlock.Heading(1, "H1"),
                MdBlock.Heading(2, "H2"),
                MdBlock.Heading(3, "H3"),
                MdBlock.Heading(4, "H4")
            ),
            blocks.subList(0, 4)
        )
        // 五级及以上不属于支持范围，按普通段落处理。
        assertEquals(MdBlock.Paragraph("##### H5"), blocks[4])
    }

    @Test
    fun `bullet lists with all markers and indentation`() {
        val blocks = parseMarkdownBlocks(
            "- first\n  * nested\n\t+ deep\n+ last"
        )
        assertEquals(
            listOf(
                MdBlock.BulletItem(0, "first"),
                MdBlock.BulletItem(2, "nested"),
                MdBlock.BulletItem(1, "deep"),
                MdBlock.BulletItem(0, "last")
            ),
            blocks
        )
    }

    @Test
    fun `numbered lists with indent`() {
        val blocks = parseMarkdownBlocks("1. one\n  2. two\n10. ten")
        assertEquals(
            listOf(
                MdBlock.NumberedItem("1.", 0, "one"),
                MdBlock.NumberedItem("2.", 2, "two"),
                MdBlock.NumberedItem("10.", 0, "ten")
            ),
            blocks
        )
    }

    @Test
    fun `blockquote lines are merged`() {
        val blocks = parseMarkdownBlocks("> first line\n> second line\n\nnormal")
        assertEquals(
            listOf(
                MdBlock.Blockquote("first line second line"),
                MdBlock.Paragraph("normal")
            ),
            blocks
        )
    }

    @Test
    fun `fenced code block preserves lines and stops at closing fence`() {
        val blocks = parseMarkdownBlocks("intro\n```kotlin\nval a = 1\n  val b = 2\n```\nafter")
        assertEquals(
            listOf(
                MdBlock.Paragraph("intro"),
                MdBlock.CodeBlock("val a = 1\n  val b = 2"),
                MdBlock.Paragraph("after")
            ),
            blocks
        )
    }

    @Test
    fun `unclosed fence consumes rest of document safely`() {
        val blocks = parseMarkdownBlocks("```\nline one\nline two")
        assertEquals(listOf(MdBlock.CodeBlock("line one\nline two")), blocks)
    }

    @Test
    fun `dividers are detected for dashes stars and underscores`() {
        val blocks = parseMarkdownBlocks("---\n***\n___\n--- text")
        assertEquals(
            listOf(
                MdBlock.Divider,
                MdBlock.Divider,
                MdBlock.Divider,
                MdBlock.Paragraph("--- text")
            ),
            blocks
        )
    }

    @Test
    fun `crlf and blank lines are normalized`() {
        val blocks = parseMarkdownBlocks("alpha\r\n\r\nbeta\rgamma")
        assertEquals(
            listOf(MdBlock.Paragraph("alpha"), MdBlock.Paragraph("beta gamma")),
            blocks
        )
    }

    @Test
    fun `paragraph lines are joined with spaces`() {
        val blocks = parseMarkdownBlocks("first line\nsecond line\n\nthird")
        assertEquals(
            listOf(MdBlock.Paragraph("first line second line"), MdBlock.Paragraph("third")),
            blocks
        )
    }

    @Test
    fun `inline bold italic strike code and plain`() {
        val inlines = parseMarkdownInline("a **bold** b *italic* c ~~gone~~ d `code` e")
        assertEquals(
            listOf(
                MdInline.Plain("a "),
                MdInline.Bold("bold"),
                MdInline.Plain(" b "),
                MdInline.Italic("italic"),
                MdInline.Plain(" c "),
                MdInline.Strike("gone"),
                MdInline.Plain(" d "),
                MdInline.Code("code"),
                MdInline.Plain(" e")
            ),
            inlines
        )
    }

    @Test
    fun `inline link parses label and url`() {
        val inlines = parseMarkdownInline("see [官网](https://example.com/a?b=1) now")
        assertEquals(
            listOf(
                MdInline.Plain("see "),
                MdInline.Link("官网", "https://example.com/a?b=1"),
                MdInline.Plain(" now")
            ),
            inlines
        )
    }

    @Test
    fun `unclosed inline markers fall back to plain text`() {
        val cases = listOf(
            "**unclosed",
            "*unclosed",
            "~~unclosed",
            "`unclosed",
            "[label](no-close",
            "[no-close"
        )
        cases.forEach { text ->
            assertEquals("input=$text", listOf(MdInline.Plain(text)), parseMarkdownInline(text))
        }
    }

    @Test
    fun `markdown with only blank lines returns empty list`() {
        assertTrue(parseMarkdownBlocks(" \n\t\n\r\n  ").isEmpty())
        assertEquals(emptyList<MdInline>(), parseMarkdownInline("   "))
    }

    @Test
    fun `plain text without markup stays as single paragraph`() {
        val blocks = parseMarkdownBlocks("just text")
        assertEquals(listOf(MdBlock.Paragraph("just text")), blocks)
        assertEquals(listOf(MdInline.Plain("just text")), parseMarkdownInline("just text"))
    }
}
