package com.nullptr.evernotes.data.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebClipperTest {

    @Test
    fun extractWebUrl_findsValidHttpAndStripsTrailingPunctuation() {
        assertEquals(
            "https://example.com/posts/hello-world?ref=share",
            WebClipper.extractWebUrl("推荐阅读：https://example.com/posts/hello-world?ref=share。"),
        )
        assertEquals(
            "https://mp.weixin.qq.com/s/xyz_123",
            WebClipper.extractWebUrl("文章标题", "快来看 https://mp.weixin.qq.com/s/xyz_123）"),
        )
        assertNull(WebClipper.extractWebUrl("file:///sdcard/test.png", "没有网址的纯文本"))
    }

    @Test
    fun isWeChatArticle_matchesOnlyHttpsMpWeixinArticleUrls() {
        assertTrue(WebClipper.isWeChatArticle("https://mp.weixin.qq.com/s/abc123"))
        assertTrue(WebClipper.isWeChatArticle("https://mp.weixin.qq.com/s?__biz=MzA="))
        assertFalse(WebClipper.isWeChatArticle("http://mp.weixin.qq.com/s/abc123"))
        assertFalse(WebClipper.isWeChatArticle("https://weixin.qq.com/s/abc123"))
        assertFalse(WebClipper.isWeChatArticle("https://mp.weixin.qq.com/profile"))
    }

    @Test
    fun shouldAutoClipUrl_trueForLinksAndShortCaptionsFalseForLongNotes() {
        val url = "https://example.com/article"
        assertTrue(WebClipper.shouldAutoClipUrl(url, url))
        assertTrue(WebClipper.shouldAutoClipUrl("好文章分享 $url", url))
        val longBody = "这是一段非常长的笔记正文，".repeat(30) + " $url"
        assertFalse(WebClipper.shouldAutoClipUrl(longBody, url))
    }

    @Test
    fun htmlToMarkdown_preservesStructureResolvesRelativeLinksAndDecodesEntities() {
        val html = """
            <div class="wrapper">
              <h1>标题 &amp; 副标题</h1>
              <script>alert('xss')</script>
              <p>第一段有 <strong>加粗</strong> 和 <em>斜体</em>，还有 <a href="/docs/guide">文档链接</a>。</p>
              <pre><code>val x = 1 &lt; 2</code></pre>
              <ul>
                <li>列表项 &#x4E2D;&#25991;</li>
                <li>第二项</li>
              </ul>
              <img data-src="../images/hero.png" alt="封面[1]" />
            </div>
        """.trimIndent()

        val md = WebClipper.htmlToMarkdown(html, "https://notes.example.com/blog/post1")
        assertTrue(md.contains("# 标题 & 副标题"))
        assertFalse(md.contains("alert"))
        assertTrue(md.contains("**加粗**"))
        assertTrue(md.contains("*斜体*"))
        assertTrue(md.contains("[文档链接](https://notes.example.com/docs/guide)"))
        assertTrue(md.contains("```\nval x = 1 < 2\n```"))
        assertTrue(md.contains("- 列表项 中文"))
        assertTrue(md.contains("![封面\\[1\\]](https://notes.example.com/images/hero.png)"))
    }

    @Test
    fun clipFromHtml_handlesNestedDivsInsideWeChatJsContent() {
        val html = """
            <html>
              <head>
                <title>Fallback Title</title>
                <meta property="og:title" content="微信深度长文 &ldquo;标题&rdquo;" />
              </head>
              <body>
                <div id="js_content">
                  <div class="inner"><p>第一部分内容</p></div>
                  <div class="second"><p>第二部分重要结论</p></div>
                </div>
              </body>
            </html>
        """.trimIndent()

        val draft = WebClipper.clipFromHtml(
            sourceUrl = "https://mp.weixin.qq.com/s/test123",
            html = html,
            capturedAt = "2026-11-27T02:00:00.000Z",
        )

        assertFalse(draft.isFallback)
        assertEquals("微信深度长文 “标题”", draft.title)
        assertEquals(listOf("web-clip", "wechat"), draft.tags)
        assertTrue(draft.contentMarkdown.contains("来源：[https://mp.weixin.qq.com/s/test123](https://mp.weixin.qq.com/s/test123)"))
        assertTrue(draft.contentMarkdown.contains("剪藏时间：2026-11-27T02:00:00.000Z"))
        assertTrue(draft.contentMarkdown.contains("第一部分内容"))
        assertTrue(draft.contentMarkdown.contains("第二部分重要结论"))
    }

    @Test
    fun fallback_keepsSourceUrlAndMarksFallback() {
        val draft = WebClipper.fallback(
            sourceUrl = "https://example.com/locked",
            capturedAt = "2026-11-27T02:00:00.000Z",
        )
        assertTrue(draft.isFallback)
        assertEquals("example.com", draft.title)
        assertEquals(listOf("web-clip"), draft.tags)
        assertTrue(draft.contentMarkdown.contains("正文暂时无法抓取"))
        assertTrue(draft.contentMarkdown.contains("https://example.com/locked"))
    }
}
