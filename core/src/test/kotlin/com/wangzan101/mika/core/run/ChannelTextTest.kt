package com.wangzan101.mika.core.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelTextTest {

    @Test fun splitPrefersParagraphThenSentenceAndStaysWithinLimit() {
        val p1 = "a".repeat(120)
        val p2 = "b".repeat(120)
        assertEquals(listOf(p1, p2), ChannelText.split("$p1\n\n$p2", maxLen = 200))

        // When there is no line break, split after sentence-ending punctuation rather than cutting mid-sentence.
        val text = "第一句话说完了。".repeat(20) + "最后一句"
        val chunks = ChannelText.split(text, maxLen = 50)
        assertTrue(chunks.all { it.length <= 50 })
        assertTrue(chunks.dropLast(1).all { it.endsWith("。") })
        assertEquals(text, chunks.joinToString(""))

        val english = "This is one sentence. ".repeat(10).trim()
        assertTrue(ChannelText.split(english, maxLen = 60).dropLast(1).all { it.endsWith(".") })
    }

    @Test fun hardCutKeepsSurrogatePairTogether() {
        val text = "中".repeat(1999) + "😀" + "文"
        assertEquals(listOf("中".repeat(1999), "😀文"), ChannelText.split(text, maxLen = 2000))
        assertEquals(emptyList<String>(), ChannelText.split("  ", maxLen = 2000))
    }

    /** When splitting at a line break, keep the indentation of the next chunk's first line (code, stack traces); blank lines in between are still dropped. */
    @Test fun splitAtLineBreakKeepsNextLineIndent() {
        assertEquals(listOf("x".repeat(40), "    y = 1"), ChannelText.split("x".repeat(40) + "\n    y = 1", maxLen = 45))
        assertEquals(listOf("x".repeat(40), "  y = 1"), ChannelText.split("x".repeat(40) + "\n\n  \n  y = 1", maxLen = 45))
        // When splitting at spaces (no line break), leading spaces of the next chunk are still dropped
        assertEquals(listOf("a".repeat(40), "b".repeat(10)), ChannelText.split("a".repeat(40) + "   " + "b".repeat(10), maxLen = 45))
    }

    /** Only plain-text channels keep indentation; Markdown channels do not add fences at the cut, and leading indentation may be treated as formatting, so it is stripped as before. */
    @Test fun prepareKeepsIndentOnlyForPlainText() {
        val text = "x".repeat(40) + "\n    y = 1"
        assertEquals(listOf("x".repeat(40), "    y = 1"), ChannelText.prepare(text, ChannelMarkup.Plain, 45))
        assertEquals(listOf("x".repeat(40), "y = 1"), ChannelText.prepare(text, ChannelMarkup.Markdown, 45))
        assertEquals(listOf("x".repeat(40), "y = 1"), ChannelText.prepare(text, ChannelMarkup.SlackMrkdwn, 45))
    }

    @Test fun markdownIsConvertedPerChannel() {
        val md = "## 标题\n**粗体** 和 *斜体*,~~删掉~~,见 [文档](https://x.dev/a?b=1&c=2)\n- 第一项\n> 引用\n`a*b*c`\n```kotlin\nval x = 1 < 2\n```"

        assertEquals(md, ChannelText.format(md, ChannelMarkup.Markdown))

        assertEquals(
            "*标题*\n*粗体* 和 _斜体_,~删掉~,见 <https://x.dev/a?b=1&amp;c=2|文档>\n• 第一项\n> 引用\n`a*b*c`\n```val x = 1 &lt; 2```",
            ChannelText.format(md, ChannelMarkup.SlackMrkdwn),
        )

        assertEquals(
            "标题\n粗体 和 斜体,删掉,见 文档 (https://x.dev/a?b=1&c=2)\n• 第一项\n引用\na*b*c\nval x = 1 < 2",
            ChannelText.format(md, ChannelMarkup.Plain),
        )
    }

    @Test fun snakeCaseAndBareAsterisksAreLeftAlone() {
        val text = "run my_tool_name with 2 * 3 * 4"
        assertEquals(text, ChannelText.format(text, ChannelMarkup.Plain))
        assertEquals(text, ChannelText.format(text, ChannelMarkup.SlackMrkdwn))
    }

    /** Paired triple backticks within a line are inline code, not a code block fence; the text inside must not be dropped as a language tag. */
    @Test fun inlineTripleBackticksKeepTheirContent() {
        val mid = "先运行 ```npm install``` 再刷新"
        assertEquals("先运行 npm install 再刷新", ChannelText.format(mid, ChannelMarkup.Plain))
        assertEquals("先运行 `npm install` 再刷新", ChannelText.format(mid, ChannelMarkup.SlackMrkdwn))
        assertEquals(mid, ChannelText.format(mid, ChannelMarkup.Markdown))

        val lead = "```npm test``` 是测试命令"
        assertEquals("npm test 是测试命令", ChannelText.format(lead, ChannelMarkup.Plain))
        assertEquals("`npm test` 是测试命令", ChannelText.format(lead, ChannelMarkup.SlackMrkdwn))

        val withStars = "run ```a*b*c``` and ```1 < 2```"
        assertEquals("run a*b*c and 1 < 2", ChannelText.format(withStars, ChannelMarkup.Plain))
        assertEquals("run `a*b*c` and `1 &lt; 2`", ChannelText.format(withStars, ChannelMarkup.SlackMrkdwn))

        // In CommonMark, triple backticks wrap code that contains a single backtick
        val nested = "write ```a`b``` here"
        assertEquals("write a`b here", ChannelText.format(nested, ChannelMarkup.Plain))
    }

    /** Unpaired triple backticks within a line are not a fence; the following text is emitted as-is. */
    @Test fun unpairedInlineTripleBackticksDoNotSwallowText() {
        val text = "用 ``` 表示代码\n下一段"
        assertEquals(text, ChannelText.format(text, ChannelMarkup.Plain))
        assertEquals(text, ChannelText.format(text, ChannelMarkup.SlackMrkdwn))
    }

    /** Fenced code block at line start works as before: language tag stripped, content kept verbatim, surrounding paragraphs not glued together, and ``` mid-line inside a block does not close it early. */
    @Test fun fencedCodeBlockFollowedByParagraphStillWorks() {
        val md = "上一段\n```kotlin\nval x = 1\n```\n下一段"
        assertEquals("上一段\nval x = 1\n下一段", ChannelText.format(md, ChannelMarkup.Plain))
        assertEquals("上一段\n```val x = 1```\n下一段", ChannelText.format(md, ChannelMarkup.SlackMrkdwn))

        val inside = "```markdown\nuse ```x``` here\n```"
        assertEquals("use ```x``` here", ChannelText.format(inside, ChannelMarkup.Plain))
    }
}
