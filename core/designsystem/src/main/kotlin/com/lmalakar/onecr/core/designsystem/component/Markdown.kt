package com.lmalakar.onecr.core.designsystem.component

/**
 * A tiny GitHub-flavoured markdown parser for the update page's "What's new"
 * area (v0.3.10).
 *
 * Release bodies on GitHub are markdown, but v0.3.3-v0.3.9 rendered them as
 * one raw text blob — headings, `**bold**` markers and `-` lists dumped as
 * literal characters. This parser turns a release body into block/span trees
 * the [MarkdownText] composable renders like GitHub does: headings, bold /
 * italic / strikethrough / inline code, links, bullet + numbered + task
 * lists, fenced code blocks, block quotes and horizontal rules.
 *
 * Pure Kotlin (no Android imports) so it is unit-testable on the JVM.
 *
 * Scope: deliberately NOT a full CommonMark implementation. Release notes
 * use a small dialect (the v0.3.0-v0.3.9 bodies are headings + paragraphs +
 * lists + a little code), and anything outside the dialect degrades to plain
 * text instead of throwing. Nested structures are supported one level deep
 * (quotes recurse; list items do not nest).
 */
object MarkdownParser {

    // ------------------------------------------------------------------
    // Model
    // ------------------------------------------------------------------

    /** One block-level element. */
    sealed interface MdBlock {
        /** `#`-`######` heading; levels 4+ render like 3. */
        data class Heading(val level: Int, val spans: List<MdSpan>) : MdBlock

        /** A plain paragraph. */
        data class Paragraph(val spans: List<MdSpan>) : MdBlock

        /** A fenced code block; rendered monospace, no inline parsing. */
        data class CodeBlock(val language: String, val code: String) : MdBlock

        /** A block quote; its inner lines are already inline-parsed. */
        data class Quote(val lines: List<List<MdSpan>>) : MdBlock

        /**
         * One list entry. [number] is null for bullets; [checked] is non-null
         * only for GitHub task-list items (`- [ ]` / `- [x]`).
         */
        data class ListItem(
            val ordered: Boolean,
            val number: Int,
            val checked: Boolean?,
            val spans: List<MdSpan>,
        ) : MdBlock

        /** `---` / `***` / `___`. */
        object Rule : MdBlock
    }

    /** One inline span inside a block. */
    sealed interface MdSpan {
        data class Text(val text: String) : MdSpan
        data class Strong(val children: List<MdSpan>) : MdSpan
        data class Emphasis(val children: List<MdSpan>) : MdSpan
        data class Strike(val children: List<MdSpan>) : MdSpan

        /** Inline code — rendered monospace, no nested parsing. */
        data class Code(val text: String) : MdSpan

        /** A link (or an image rendered as its alt text — no image loading). */
        data class Link(val text: String, val url: String) : MdSpan
    }

    // ------------------------------------------------------------------
    // Block parsing
    // ------------------------------------------------------------------

    private val HEADING = Regex("""^#{1,6}\s+(.*?)\s*#*\s*$""")
    private val RULE = Regex("""^ {0,3}(?:-\s*-\s*-\s*[-]*|\*\s*\*\s*\*\s*[*]*|_\s*_\s*_\s*[_]*)$""")
    private val BULLET = Regex("""^ {0,3}[-*+]\s+(.*)$""")
    private val ORDERED = Regex("""^ {0,3}(\d{1,9})[.)]\s+(.*)$""")
    private val TASK = Regex("""^\[([ xX])]\s+(.*)$""")
    private val FENCE = Regex("""^ {0,3}(```+|~~~+)\s*(\S*)\s*$""")
    private val QUOTE = Regex("""^ {0,3}>\s?(.*)$""")

    /** Parses a markdown document into blocks. Never throws. */
    fun parse(markdown: String): List<MdBlock> = runCatching { parseUnsafe(markdown) }
        .getOrDefault(emptyList())

    private fun parseUnsafe(markdown: String): List<MdBlock> {
        val blocks = mutableListOf<MdBlock>()
        val lines = markdown.replace("\r\n", "\n").replace("\r", "\n").split('\n')
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            when {
                line.isBlank() -> i++

                FENCE.containsMatchIn(line) -> {
                    val match = FENCE.find(line)!!
                    val language = match.groupValues[2]
                    val fenceToken = match.groupValues[1].take(3)
                    val code = StringBuilder()
                    i++
                    while (i < lines.size && !lines[i].trimStart().startsWith(fenceToken)) {
                        code.append(lines[i]).append('\n')
                        i++
                    }
                    i++ // consume the closing fence (or run past the end)
                    blocks += MdBlock.CodeBlock(language, code.toString().trimEnd('\n'))
                }

                HEADING.containsMatchIn(line) -> {
                    val match = HEADING.find(line)!!
                    blocks += MdBlock.Heading(
                        level = match.value.takeWhile { it == '#' }.length,
                        spans = inline(match.groupValues[1]),
                    )
                    i++
                }

                RULE.matches(line) -> {
                    blocks += MdBlock.Rule
                    i++
                }

                QUOTE.containsMatchIn(line) -> {
                    val quoted = StringBuilder()
                    while (i < lines.size && QUOTE.containsMatchIn(lines[i])) {
                        quoted.append(QUOTE.find(lines[i])!!.groupValues[1]).append('\n')
                        i++
                    }
                    // One recursion level: quotes inside quotes flatten to text.
                    val inner = parse(quoted.toString())
                    val quoteLines = inner.flatMap { block ->
                        when (block) {
                            is MdBlock.Paragraph -> listOf(block.spans)
                            is MdBlock.Heading -> listOf(block.spans)
                            is MdBlock.Quote -> block.lines
                            else -> emptyList()
                        }
                    }
                    blocks += if (quoteLines.isEmpty()) {
                        MdBlock.Paragraph(inline(quoted.toString().trim()))
                    } else {
                        MdBlock.Quote(quoteLines)
                    }
                }

                BULLET.containsMatchIn(line) || ORDERED.containsMatchIn(line) -> {
                    i = parseList(lines, i, blocks)
                }

                else -> {
                    // Paragraph: gather until a blank line or a new block opener.
                    val paragraph = StringBuilder(line.trim())
                    i++
                    while (i < lines.size &&
                        lines[i].isNotBlank() &&
                        !HEADING.containsMatchIn(lines[i]) &&
                        !FENCE.containsMatchIn(lines[i]) &&
                        !QUOTE.containsMatchIn(lines[i]) &&
                        !RULE.matches(lines[i]) &&
                        !BULLET.containsMatchIn(lines[i]) &&
                        !ORDERED.containsMatchIn(lines[i])
                    ) {
                        paragraph.append('\n').append(lines[i].trim())
                        i++
                    }
                    blocks += MdBlock.Paragraph(inline(paragraph.toString()))
                }
            }
        }
        return blocks
    }

    /** Parses one run of list items; returns the new line index. */
    private fun parseList(lines: List<String>, start: Int, blocks: MutableList<MdBlock>): Int {
        var i = start
        while (i < lines.size) {
            val line = lines[i]
            val orderedMatch = ORDERED.find(line)
            val bulletMatch = BULLET.find(line)
            val content: String
            val ordered: Boolean
            val number: Int
            when {
                orderedMatch != null -> {
                    ordered = true
                    number = orderedMatch.groupValues[1].toIntOrNull() ?: 1
                    content = orderedMatch.groupValues[2]
                }

                bulletMatch != null -> {
                    ordered = false
                    number = 0
                    content = bulletMatch.groupValues[1]
                }

                else -> break
            }

            val taskMatch = TASK.find(content)
            val spans = if (taskMatch != null) {
                inline(taskMatch.groupValues[2])
            } else {
                inline(content)
            }
            blocks += MdBlock.ListItem(
                ordered = ordered,
                number = number,
                checked = taskMatch?.groupValues?.get(1)?.lowercase()?.let { it == "x" },
                spans = spans,
            )
            i++
            // Lazy continuation: a non-blank, non-item line attaches to the item.
            while (i < lines.size &&
                lines[i].isNotBlank() &&
                BULLET.containsMatchIn(lines[i]).not() &&
                ORDERED.containsMatchIn(lines[i]).not()
            ) {
                blocks += MdBlock.Paragraph(inline(lines[i].trim()))
                i++
            }
        }
        return i
    }

    // ------------------------------------------------------------------
    // Inline parsing
    // ------------------------------------------------------------------

    /**
     * Parses one line (or paragraph, newlines treated as spaces) into spans.
     * Handles `**bold**`, `*italic*`, `_italic_`, `~~strike~~`, `` `code` ``,
     * `[text](url)`, `![alt](url)`, `<https://autolink>` and bare URLs, plus
     * the HTML fragments GitHub's rendered bodies sometimes carry (`<br>`,
     * `<b>`, details blocks) — those are stripped to their text content.
     */
    fun inline(text: String): List<MdSpan> = runCatching { InlineParser(text).parse() }
        .getOrDefault(listOf(MdSpan.Text(text)))

    private class InlineParser(private val s: String) {
        private var pos = 0

        fun parse(): List<MdSpan> {
            val spans = mutableListOf<MdSpan>()
            val plain = StringBuilder()
            fun flush() {
                if (plain.isNotEmpty()) {
                    spans += MdSpan.Text(plain.toString())
                    plain.clear()
                }
            }
            while (pos < s.length) {
                val c = s[pos]
                when {
                    // Escaped literal: \* \_ \` \[ \\ …
                    c == '\\' && pos + 1 < s.length && s[pos + 1] in "\\`*_{}[]()<>#+-.!~" -> {
                        plain.append(s[pos + 1])
                        pos += 2
                    }

                    c == '`' -> {
                        val close = findClosing(pos + 1, '`')
                        if (close > pos) {
                            flush()
                            spans += MdSpan.Code(s.substring(pos + 1, close))
                            pos = close + 1
                        } else {
                            plain.append(c)
                            pos++
                        }
                    }

                    s.startsWith("**", pos) || s.startsWith("__", pos) -> {
                        val delim = s.substring(pos, pos + 2)
                        val close = s.indexOf(delim, pos + 2)
                        if (close > pos + 1) {
                            flush()
                            spans += MdSpan.Strong(InlineParser(s.substring(pos + 2, close)).parse())
                            pos = close + 2
                        } else {
                            plain.append(delim)
                            pos += 2
                        }
                    }

                    s.startsWith("~~", pos) -> {
                        val close = s.indexOf("~~", pos + 2)
                        if (close > pos + 1) {
                            flush()
                            spans += MdSpan.Strike(InlineParser(s.substring(pos + 2, close)).parse())
                            pos = close + 2
                        } else {
                            plain.append("~~")
                            pos += 2
                        }
                    }

                    c == '*' || c == '_' -> {
                        // Single-character emphasis; ** / __ were handled above.
                        val close = findSingleClose(pos + 1, c)
                        // CommonMark: an intraword '_' cannot open emphasis —
                        // snake_case_name must stay plain text (fixed in tests).
                        val intraword = c == '_' &&
                            pos > 0 && s[pos - 1].isLetterOrDigit() &&
                            (close <= pos || close + 1 >= s.length || s[close + 1].isLetterOrDigit())
                        if (close > pos && !intraword) {
                            flush()
                            spans += MdSpan.Emphasis(InlineParser(s.substring(pos + 1, close)).parse())
                            pos = close + 1
                        } else {
                            plain.append(c)
                            pos++
                        }
                    }

                    c == '!' && pos + 1 < s.length && s[pos + 1] == '[' -> {
                        // Image → rendered as a link carrying the alt text.
                        val link = parseLinkLike(pos + 1)
                        if (link != null) {
                            flush()
                            val label = link.first.ifBlank { "(image)" }
                            spans += MdSpan.Link(label, link.second)
                            pos = link.third
                        } else {
                            plain.append(c)
                            pos++
                        }
                    }

                    c == '[' -> {
                        val link = parseLinkLike(pos)
                        if (link != null) {
                            flush()
                            spans += MdSpan.Link(link.first, link.second)
                            pos = link.third
                        } else {
                            plain.append(c)
                            pos++
                        }
                    }

                    c == '<' -> {
                        val autolink = parseAutolink(pos)
                        if (autolink != null) {
                            flush()
                            spans += MdSpan.Link(autolink.first, autolink.second)
                            pos = autolink.third
                        } else {
                            // Unknown HTML tag — drop the tag, keep the content
                            // flowing (release notes carry <br>, <b>, <details>…).
                            val close = s.indexOf('>', pos)
                            if (close > pos && close - pos < 40 && looksLikeTag(s.substring(pos, close + 1))) {
                                if (s.substring(pos, close + 1).matches(Regex("(?i)<br\\s*/?>"))) {
                                    plain.append('\n')
                                }
                                pos = close + 1
                            } else {
                                plain.append(c)
                                pos++
                            }
                        }
                    }

                    c == 'h' && looksLikeUrl(pos) -> {
                        val end = urlEnd(pos)
                        flush()
                        val url = s.substring(pos, end)
                        spans += MdSpan.Link(url, url)
                        pos = end
                    }

                    else -> {
                        plain.append(c)
                        pos++
                    }
                }
            }
            flush()
            return spans
        }

        /** [text](url) or ![alt](url); returns (label, url, next index). */
        private fun parseLinkLike(start: Int): Triple<String, String, Int>? {
            if (start >= s.length || s[start] != '[') return null
            var depth = 0
            var i = start
            var labelEnd = -1
            while (i < s.length) {
                when (s[i]) {
                    '\\' -> i++
                    '[' -> depth++
                    ']' -> {
                        depth--
                        if (depth == 0) {
                            labelEnd = i
                            break
                        }
                    }
                }
                i++
            }
            if (labelEnd < 0 || labelEnd + 1 >= s.length || s[labelEnd + 1] != '(') return null
            var close = s.indexOf(')', labelEnd + 2)
            if (close < 0) return null
            // No newlines inside a link.
            val raw = s.substring(start, close + 1)
            if (raw.contains('\n')) return null
            val url = s.substring(labelEnd + 2, close).trim()
            if (url.isEmpty() || url.contains(' ')) return null
            val label = InlineParser(s.substring(start + 1, labelEnd)).parse()
                .joinToString("") { span ->
                    when (span) {
                        is MdSpan.Text -> span.text
                        is MdSpan.Code -> span.text
                        is MdSpan.Link -> span.text
                        is MdSpan.Strong, is MdSpan.Emphasis, is MdSpan.Strike ->
                            inline(childrenOf(span)).joinToString("") { child ->
                                (child as? MdSpan.Text)?.text ?: (child as? MdSpan.Code)?.text.orEmpty()
                            }
                    }
                }
            return Triple(label, url, close + 1)
        }

        private fun childrenOf(span: MdSpan): String = when (span) {
            is MdSpan.Strong -> spanChildrenText(span.children)
            is MdSpan.Emphasis -> spanChildrenText(span.children)
            is MdSpan.Strike -> spanChildrenText(span.children)
            else -> ""
        }

        private fun spanChildrenText(children: List<MdSpan>): String =
            children.joinToString("") { child ->
                when (child) {
                    is MdSpan.Text -> child.text
                    is MdSpan.Code -> child.text
                    else -> ""
                }
            }

        /** `<https://url>` style autolinks. */
        private fun parseAutolink(start: Int): Triple<String, String, Int>? {
            val close = s.indexOf('>', start)
            if (close <= start) return null
            val inner = s.substring(start + 1, close)
            return if (inner.startsWith("http://") || inner.startsWith("https://")) {
                Triple(inner, inner, close + 1)
            } else {
                null
            }
        }

        private fun looksLikeTag(tag: String): Boolean =
            Regex("^</?[A-Za-z][A-Za-z0-9]*[^<>]*>$").matches(tag)

        private fun looksLikeUrl(start: Int): Boolean =
            (s.startsWith("https://", start) || s.startsWith("http://", start)) &&
                start > 0 && !s[start - 1].isLetterOrDigit() && s[start - 1] !in ")]>\"'"

        private fun urlEnd(start: Int): Int {
            var i = start
            while (i < s.length && !s[i].isWhitespace() && s[i] !in "<>\"") i++
            // Trailing punctuation is not part of the URL.
            while (i > start && s[i - 1] in ".,;:!?") i--
            return i
        }

        /** Finds the next unescaped [ch] on the same line; -1 when absent. */
        private fun findClosing(from: Int, ch: Char): Int {
            var i = from
            while (i < s.length && s[i] != '\n') {
                if (s[i] == '\\' && i + 1 < s.length) {
                    i += 2
                    continue
                }
                if (s[i] == ch) return i
                i++
            }
            return -1
        }

        /** Next single [ch] that is not doubled (** / __ already handled). */
        private fun findSingleClose(from: Int, ch: Char): Int {
            var i = from
            while (i < s.length && s[i] != '\n') {
                if (s[i] == '\\' && i + 1 < s.length) {
                    i += 2
                    continue
                }
                if (s[i] == ch) {
                    if (i + 1 < s.length && s[i + 1] == ch) {
                        i += 2
                        continue
                    }
                    return i
                }
                i++
            }
            return -1
        }
    }

    // ------------------------------------------------------------------
    // HTML → markdown (for the releases ATOM feed, v0.3.10)
    // ------------------------------------------------------------------

    /**
     * Converts the ATOM feed's rendered HTML into markdown this parser can
     * render. GitHub serves the release body here pre-rendered as HTML; the
     * updater prefers the REST API's raw markdown, so this path only runs on
     * rate-limited networks — enough fidelity for "what's new", no images.
     */
    fun htmlToMarkdown(html: String): String {
        var out = html
        // Code fences before anything else touches their content.
        out = out.replace(Regex("(?is)<pre><code[^>]*>(.*?)</code></pre>")) { match ->
            "\n\n```\n" + unescape(match.groupValues[1]) + "\n```\n\n"
        }
        out = out.replace(Regex("(?i)<h([1-6])[^>]*>")) { match ->
            // <h2> → "## " — the level digit becomes a #-run in one step.
            "\n\n" + "#".repeat(match.groupValues[1].toInt()) + " "
        }
        out = out.replace(Regex("(?i)</h[1-6]>"), "\n\n")
        out = out.replace(Regex("(?i)<li[^>]*>"), "\n- ")
            .replace(Regex("(?i)</li>"), "")
            .replace(Regex("(?i)</?(ul|ol)[^>]*>"), "\n\n")
        out = out.replace(Regex("(?i)<blockquote[^>]*>"), "\n\n> ")
            .replace(Regex("(?i)</blockquote>"), "\n\n")
        out = out.replace(Regex("(?i)<a [^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>")) { match ->
            "[${match.groupValues[2]}](${match.groupValues[1]})"
        }
        out = out.replace(Regex("(?i)<(strong|b)[^>]*>(.*?)</\\1>")) { match ->
            "**${match.groupValues[2]}**"
        }
        out = out.replace(Regex("(?i)<(em|i)[^>]*>(.*?)</\\1>")) { match ->
            "*${match.groupValues[2]}*"
        }
        out = out.replace(Regex("(?i)<(del|s)[^>]*>(.*?)</\\1>")) { match ->
            "~~${match.groupValues[2]}~~"
        }
        out = out.replace(Regex("(?i)<code[^>]*>(.*?)</code>")) { match ->
            "`${match.groupValues[1]}`"
        }
        out = out.replace(Regex("(?i)<br\\s*/?>"), "\n")
        out = out.replace(Regex("(?i)</(p|div|section|table|tr)>"), "\n\n")
        out = out.replace(Regex("(?i)<hr\\s*/?>"), "\n\n---\n\n")
        // Drop every remaining tag (img, svg, details/summary markers…).
        out = out.replace(Regex("<[^>]*>"), "")
        out = unescape(out)
        // Tidy: collapse blank runs, trim list-item tails, unescape leftovers.
        out = out.replace(Regex(" \n"), "\n")
        out = out.replace(Regex("\n{3,}"), "\n\n")
        return out.trim()
    }

    /** Unescapes the HTML entities the feed uses. */
    fun unescape(text: String): String = text
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&nbsp;", " ")
}
