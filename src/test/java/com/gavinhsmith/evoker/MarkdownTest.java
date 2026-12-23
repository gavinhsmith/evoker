package com.gavinhsmith.evoker;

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
    void nothingInItLoadsOrRuns() {
        assertEquals("<p>text </p>", Markdown.html("<p align=\"center\"><img src=\"https://x/y.png\"></p>\n"
                + "[![badge](https://x/y.svg)](https://x)\n<!-- a\ncomment -->\ntext<object classid=\"javax.swing.JButton\">"));
        assertEquals("<p>click </p>", Markdown.html("[click](javascript:alert)"));
        assertEquals("<p>[x](https://a&quot; b </p>", Markdown.html("[x](https://a\" b"));
        assertEquals("<p>1 &lt; 2 &lt;object </p>", Markdown.html("1 < 2 <object"));
    }
}
