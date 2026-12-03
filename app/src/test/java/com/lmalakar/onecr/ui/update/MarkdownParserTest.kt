package com.lmalakar.onecr.ui.update

import com.lmalakar.onecr.core.designsystem.component.MarkdownParser
import com.lmalakar.onecr.core.designsystem.component.MarkdownParser.MdBlock
import com.lmalakar.onecr.core.designsystem.component.MarkdownParser.MdSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the markdown engine behind the update page's "What's new"
 * area and the rollback sheet's release-notes dialog (v0.3.10; the parser
 * moved to core/designsystem in v0.3.12): release bodies must render as
 * GitHub does — headings, emphasis, lists, code, quotes, links — never as
 * a raw text wall.
 */
class MarkdownParserTest {

    // ---- blocks ------------------------------------------------------

    @Test
    fun `parses headings of every level`() {
        val blocks = MarkdownParser.parse("# One\n## Two\n### Three\n#### Four")
        assertEquals(4, blocks.size)
        assertEquals(1, (blocks[0] as MdBlock.Heading).level)
        assertEquals(2, (blocks[1] as MdBlock.Heading).level)
        assertEquals(3, (blocks[2] as MdBlock.Heading).level)
        assertEquals(4, (blocks[3] as MdBlock.Heading).level)
        val two = (blocks[1] as MdBlock.Heading).spans.first() as MdSpan.Text
        assertEquals("Two", two.text)
    }

    @Test
    fun `parses paragraphs separated by blank lines`() {
        val blocks = MarkdownParser.parse("first\nparagraph.\n\nsecond paragraph")
        assertEquals(2, blocks.size)
        assertTrue(blocks.all { it is MdBlock.Paragraph })
    }

    @Test
    fun `parses fenced code blocks verbatim`() {
        val blocks = MarkdownParser.parse("```kotlin\nval a = 1\nval b = 2\n```")
        val code = blocks.single() as MdBlock.CodeBlock
        assertEquals("kotlin", code.language)
        assertEquals("val a = 1\nval b = 2", code.code)
    }

    @Test
    fun `parses bullet ordered and task lists`() {
        val blocks = MarkdownParser.parse("- plain\n* star\n1. first\n2. second\n- [ ] todo\n- [x] done")
        val items = blocks.filterIsInstance<MdBlock.ListItem>()
        assertEquals(6, items.size)
        assertEquals(false, items[0].ordered)
        assertEquals(true, items[2].ordered)
        assertEquals(2, items[3].number)
        assertEquals(false, items[4].checked)
        assertEquals(true, items[5].checked)
    }

    @Test
    fun `parses quotes rules and escapes`() {
        val quote = MarkdownParser.parse("> quoted text").single() as MdBlock.Quote
        assertEquals(1, quote.lines.size)
        assertTrue(MarkdownParser.parse("---").single() is MdBlock.Rule)
        assertTrue(MarkdownParser.parse("***").single() is MdBlock.Rule)
        val escaped = MarkdownParser.inline("\\*not italic\\*")
        assertEquals("*not italic*", (escaped.single() as MdSpan.Text).text)
    }

    // ---- inline spans --------------------------------------------------

    @Test
    fun `parses bold italic strike and code`() {
        val spans = MarkdownParser.inline("**bold** and *ital* and ~~gone~~ and `code`")
        assertEquals(7, spans.size)
        assertTrue(spans[0] is MdSpan.Strong)
        assertTrue(spans[2] is MdSpan.Emphasis)
        assertTrue(spans[4] is MdSpan.Strike)
        assertTrue(spans[6] is MdSpan.Code)
        assertEquals("gone", ((spans[4] as MdSpan.Strike).children.single() as MdSpan.Text).text)
    }

    @Test
    fun `parses links and images`() {
        val spans = MarkdownParser.inline("see [the repo](https://github.com/L-Malakar/oneCR) now")
        val link = spans[1] as MdSpan.Link
        assertEquals("the repo", link.text)
        assertEquals("https://github.com/L-Malakar/oneCR", link.url)

        val image = MarkdownParser.inline("![badge](https://img.example/b.svg)").single() as MdSpan.Link
        assertEquals("badge", image.text)
        assertEquals("https://img.example/b.svg", image.url)
    }

    @Test
    fun `autolinks bare urls and strips html tags`() {
        val bare = MarkdownParser.inline("visit https://github.com/L-Malakar/oneCR today.")
        assertTrue(bare[1] is MdSpan.Link)
        assertEquals("https://github.com/L-Malakar/oneCR", (bare[1] as MdSpan.Link).url)

        val br = MarkdownParser.inline("one<br>two")
        val text = br.joinToString("") { if (it is MdSpan.Text) it.text else "" }
        assertEquals("one\ntwo", text)

        val styled = MarkdownParser.inline("<b>bold</b> plain")
        val joined = styled.joinToString("") { if (it is MdSpan.Text) it.text else "" }
        assertEquals("bold plain", joined)
    }

    @Test
    fun `underscores inside words stay plain text`() {
        // snake_case must not turn into italic "case"
        val spans = MarkdownParser.inline("some snake_case_name here")
        val text = spans.joinToString("") { if (it is MdSpan.Text) it.text else "" }
        assertEquals("some snake_case_name here", text)
    }

    // ---- robustness ----------------------------------------------------

    @Test
    fun `never throws on hostile input`() {
        val hostile = listOf(
            "",
            "\n\n\n",
            "**[unbalanced](https://",
            "```\nunclosed fence",
            "> \n> \n> > >",
            "****\n___\n[[[[(((",
            "#".repeat(100),
        )
        hostile.forEach { input ->
            MarkdownParser.parse(input) // must not throw; returns whatever it can
        }
        assertTrue(MarkdownParser.parse("").isEmpty())
        assertTrue(MarkdownParser.inline("**[unclosed").isNotEmpty())
    }

    // ---- HTML to markdown (ATOM feed path) --------------------------------

    @Test
    fun `converts rendered html to markdown`() {
        val md = MarkdownParser.htmlToMarkdown(
            "<h2>What&#39;s new</h2>" +
                "<p><strong>Bold</strong> and <em>italic</em> and <code>code</code>.</p>" +
                "<ul><li>one</li><li>two</li></ul>" +
                "<p><a href=\"https://example.com\">link text</a></p>",
        )
        assertTrue(md.contains("## What's new"))
        assertTrue(md.contains("**Bold**"))
        assertTrue(md.contains("*italic*"))
        assertTrue(md.contains("`code`"))
        assertTrue(md.contains("- one"))
        assertTrue(md.contains("[link text](https://example.com)"))
    }

    @Test
    fun `converts pre-code blocks to fenced code`() {
        val md = MarkdownParser.htmlToMarkdown("<pre><code>val x = 1\nval y = 2</code></pre>")
        assertTrue(md.contains("```\nval x = 1\nval y = 2\n```"))
    }

    // ---- a real release body renders end to end ---------------------------

    @Test
    fun `renders a real-shaped release body`() {
        val body = """
            ## oneCR v0.3.10

            **Update page** redesigned, **What's new** renders markdown.

            ### Highlights
            - Clean hero card with version chips
            - `Read more` / `Show less` control
            - Rate-limit-proof update checks

            ### Fixed
            1. Recording service self-stop
            2. System-bar spacing on overlay pages
        """.trimIndent()
        val blocks = MarkdownParser.parse(body)
        assertTrue(blocks[0] is MdBlock.Heading)
        assertEquals(2, (blocks[0] as MdBlock.Heading).level)
        assertTrue(blocks.any { it is MdBlock.ListItem && it.ordered })
        assertEquals(2, blocks.filterIsInstance<MdBlock.Heading>().count { it.level == 3 })
        val bullets = blocks.filterIsInstance<MdBlock.ListItem>().filter { !it.ordered }
        assertEquals(3, bullets.size)
    }
}
