package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class MarkdownTest {
    @Test
    void blocks() {
        assertEquals("<h2>My Pack</h2><p>Two lines, one paragraph. </p><p>Another. </p>",
                Markdown.html("# My Pack\n\nTwo lines,\none paragraph.\n\nAnother."));
        assertEquals("<h3>New</h3><ul><li>One<li>Two</ul><ol><li>First</ol><hr>",
                Markdown.html("## New ##\r\n- One\r\n* Two\r\n1. First\r\n\r\n---"));
        assertEquals("<pre>a *b* &lt;c&gt;\n</pre>", Markdown.html("```sh\na *b* <c>\n```"));
        assertEquals("<p>quoted </p>", Markdown.html("> quoted"));
    }

    @Test
    void inline() {
        assertEquals("<p><b>bold</b>, <i>it</i>, <i>it</i>, snake_case_name, <code>*x*</code> </p>",
                Markdown.html("**bold**, *it*, _it_, snake_case_name, `*x*`"));
        assertEquals("<p><a href=\"https://x.y/a_b?c=1&amp;d\">site</a>, a file, <a href=\"https://z.w\">https://z.w</a> </p>",
                Markdown.html("[site](https://x.y/a_b?c=1&d), [a file](docs/a.md), <https://z.w>"));
    }

    @Test
    void theLinesOfAChangelog() {
        assertEquals(listOf("Fix a_b.json by hand", "Add x", "See the site", "Fix y", "One", "Two"), Markdown.lines("# 1.2\r\n"
                + "## What's Changed\r\n* **Fix** a_b.json by _hand_ by @me in https://github.com/x/y/pull/1\r\n  - Add x\r\n"
                + "See the [site](https://x.y) ![shot](https://x.y/a.png)\r\n[Read it](https://x.y)\r\nhttps://x.y\r\n\r\nChanges:\r\n**Fixes**\r\n---\r\n"
                + "| a | b |\r\n```\r\ncode\r\n```\r\n[701dfb6](https://x.y) Fix y\r\n<ul><li>One</li><li>Two</li></ul>\r\n"
                + "* @me made their first contribution in https://github.com/x/y/pull/1\r\n**Full Changelog**: https://github.com/x/y"));
        assertEquals(200, Markdown.lines(new String(new char[300]).replace('\0', 'a')).get(0).length());
        assertEquals(listOf(), Markdown.lines(""));
    }

    @Test
    void nothingInItLoadsOrRuns() {
        assertEquals("<p>text </p>", Markdown.html("<p align=\"center\"><img src=\"https://x/y.png\"></p>\n"
                + "[![badge](https://x/y.svg)](https://x)\n<!-- a\ncomment -->\ntext<object classid=\"javax.swing.JButton\">"));
        assertEquals("<p>click </p>", Markdown.html("[click](javascript:alert)"));
        assertEquals("<p>[x](https://a&quot; b </p>", Markdown.html("[x](https://a\" b"));
        assertEquals("<p>1 &lt; 2 &lt;object </p>", Markdown.html("1 < 2 <object"));
    }
}
