package io.github.x45651454.ao3reader

import io.github.x45651454.ao3reader.data.Parser
import io.github.x45651454.ao3reader.data.Rating
import io.github.x45651454.ao3reader.data.Repo
import io.github.x45651454.ao3reader.data.WorkUnavailableException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ParserTest {

    @Test fun webImportAcceptsFullWorkAndRejectsWrongOrPartialPages() {
        val html = fixture("work_full.html")
        val id = 91583686L
        val result = Repo.importWork(id, Repo.workUrl(id), html)
        assertEquals(Parser.parseWork(html, id), result)
        assertTrue(result.chapters.size > 1)
        for (url in listOf(Repo.workUrl(12), "https://example.org/works/$id", "https://archiveofourown.org/works/$id/chapters/1")) {
            assertThrows(IllegalArgumentException::class.java) { Repo.importWork(id, url, html) }
        }
        assertThrows(WorkUnavailableException::class.java) {
            Repo.importWork(id, Repo.workUrl(id), "<div id='main'>Log in</div>")
        }
    }

    private fun fixture(name: String): String =
        javaClass.getResourceAsStream("/ao3/$name")!!.bufferedReader(Charsets.UTF_8).readText()

    @Test
    fun tagFromWorkDetailOpensWorksListing() {
        val tag = Parser.parseWork(fixture("work_single.html"), 63097L).tags.single()
        assertEquals("/tags/General%20Audiences/works", Repo.listingUrl(tag.href).encodedPath)
        val detail = Parser.parseWork(fixture("work_full.html"), 91583686L)
        for (linkedTag in detail.tags) {
            assertEquals(linkedTag.href, Repo.listingUrl(linkedTag.href).encodedPath)
        }
    }

    @Test
    fun tagListingPreservesEncodedNameAndFilterOnPagination() {
        val url = Repo.listingUrl("/tags/%E5%8E%9F%E7%A5%9E*s*Reader/?page=2", "a:b")
        assertEquals("/tags/%E5%8E%9F%E7%A5%9E*s*Reader/works", url.encodedPath)
        assertEquals("2", url.queryParameter("page"))
        assertEquals("a\\:b", url.queryParameter("work_search[query]"))
        assertEquals(url, Repo.listingUrl(url.toString()))
        assertEquals("/works/search", Repo.listingUrl("/works/search?commit=Search").encodedPath)
    }

    @Test
    fun parseListingPage() {
        val page = Parser.parseListing(fixture("fluff_list.html"))
        assertEquals(20, page.works.size)
        val first = page.works.first()
        assertEquals(91583686L, first.id)
        assertEquals("Stolen Time", first.title)
        assertEquals("outrageousboulefart", first.author)
        assertEquals("Teen And Up Audiences", first.rating)
        assertFalse(first.isComplete)
        assertEquals("53,338", first.stats["words"])
        assertEquals("28", first.stats["kudos"])
        assertTrue(first.fandoms.isNotEmpty())
        assertTrue(first.tags.any { it.category == "relationships" && it.name == "Higuruma Hiromi/Reader" })
        assertTrue(first.summary.contains("A list"))
        assertNotNull(page.nextUrl)
        assertTrue(page.nextUrl!!.contains("page=2"))
    }

    @Test
    fun parseListingRatings() {
        val page = Parser.parseListing(fixture("fluff_list.html"))
        val ratings = page.works.map { it.rating }
        // fixture 里五档分级齐全，每篇都必须解析出分级文本
        assertEquals(20, ratings.size)
        assertTrue(ratings.all { it.isNotEmpty() })
        assertTrue("Explicit" in ratings)
        assertTrue("Mature" in ratings)
        assertTrue("Teen And Up Audiences" in ratings)
        assertTrue("General Audiences" in ratings)
        assertTrue("Not Rated" in ratings)
        // NSFW = Explicit + Mature，fixture 里 3 + 5 篇
        assertEquals(8, page.works.count { Rating.isNsfw(it.rating) })
    }

    @Test
    fun parseListingRatingFallsBackToTitleAttr() {
        // 容错：required-tags 里没有内层 .text 时退回 span 的 title 属性
        val html = """
            <html><body><ol class="work index group">
            <li id="work_42" class="work blurb group">
              <h4 class="heading"><a href="/works/42">No Text Span</a></h4>
              <ul class="required-tags">
                <li><span class="rating-mature rating" title="Mature"></span></li>
              </ul>
            </li>
            </ol></body></html>
        """.trimIndent()
        val page = Parser.parseListing(html)
        assertEquals(1, page.works.size)
        assertEquals("Mature", page.works.first().rating)
        assertTrue(Rating.isNsfw(page.works.first().rating))
    }

    @Test
    fun parseWorkPage() {
        val detail = Parser.parseWork(fixture("work_full.html"), 91583686L)
        assertEquals("Stolen Time", detail.title)
        assertEquals("outrageousboulefart", detail.author)
        assertEquals("Teen And Up Audiences", detail.rating)
        assertEquals(11, detail.chapters.size)
        assertEquals("Chapter 1", detail.chapters.first().title)
        assertTrue(detail.chapters.first().html.contains("Attend the gala"))
        assertFalse(detail.chapters.first().html.contains("Chapter Text"))
        assertTrue(detail.chapters.first().html.contains("<p>"))
        assertTrue(detail.tags.any { it.category == "rating" && it.name == "Teen And Up Audiences" })
        assertTrue(detail.tags.any { it.category == "relationship" && it.name == "Higuruma Hiromi/Reader" })
        assertTrue(detail.tags.any { it.category == "freeform" && it.name == "Angst" })
        assertEquals("2026-08-29", detail.stats["published"])
        assertEquals("11/?", detail.stats["chapters"])
        assertTrue(detail.summary.contains("A list"))
    }

    @Test
    fun parseSingleChapterWorkText() {
        val detail = Parser.parseWork(fixture("work_single.html"), 63097L)
        assertEquals("Peter", detail.title)
        assertEquals("SecondSilk", detail.author)
        assertEquals(1, detail.chapters.size)
        assertTrue(detail.chapters.first().html.contains("Peter's mother sent him to the train"))
        assertFalse(detail.chapters.first().html.contains("Work Text"))
        assertEquals("1/1", detail.stats["chapters"])
        assertEquals("2010-02-16", detail.stats["published"])
    }

    @Test
    fun parseWorkWithoutReadableChaptersThrowsWithNotice() {
        val html = """
            <html><body>
            <div id="chapters" class="userstuff module">
            <p class="message">Sorry, this work is only available to registered users of the Archive.</p>
            </div>
            </body></html>
        """.trimIndent()
        val e = assertThrows(WorkUnavailableException::class.java) { Parser.parseWork(html, 1L) }
        assertTrue(e.message!!.contains("registered users"))
    }
}
