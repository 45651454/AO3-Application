package io.github.x45651454.ao3reader

import io.github.x45651454.ao3reader.data.CloudflareChallenge
import io.github.x45651454.ao3reader.data.ListingPage
import io.github.x45651454.ao3reader.data.RecentListings
import io.github.x45651454.ao3reader.data.Repo
import io.github.x45651454.ao3reader.data.WorkSummary
import io.github.x45651454.ao3reader.ui.BrowseCheckpoint
import io.github.x45651454.ao3reader.ui.BrowseUiState
import io.github.x45651454.ao3reader.ui.WebTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

class BrowseUiStateTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    @Test fun importedPageReplacesThenAppendsWithoutFetchingOrLosingScroll() {
        val state = BrowseUiState(scope) { _, _ -> error("Unexpected request") }
        state.query = "seele"
        val url = requireNotNull(state.draftUrl(null))
        val html = """<li class="work blurb" id="work_1"></li>
            <ol class="pagination"><li class="next"><a href="?page=2">Next</a></li></ol>"""
        val first = WebTarget(url, false, true)
        state.startWeb(first)
        state.finishWeb(first, Repo.importListing(url, html))
        assertEquals("https://archiveofourown.org/works/search?page=2", state.nextUrl)
        val scroll = state.listState
        val next = WebTarget(state.nextUrl!!, true, false)
        state.startWeb(next)
        state.finishWeb(next, ListingPage(listOf(work(1), work(2)), null))
        assertSame(scroll, state.listState)
        assertEquals(listOf(1L, 2L), state.works.map { it.id })
        assertNull(state.error)
        assertNull(state.nextUrl)
        assertThrows(IllegalArgumentException::class.java) { Repo.importListing(url, "<p>verification</p>") }
        assertThrows(IllegalArgumentException::class.java) { Repo.importListing("https://example.org/", html) }
        assertNull(Repo.importListing(url, html.replace("?page=2", "//example.org/")).nextUrl)
    }

    @Test fun recentPagesHaveSeparateKeysExpireAndEvictOldest() {
        var now = 0L
        val cache = RecentListings { now }
        val page = ListingPage(listOf(work(1)), null)
        cache.put("seele", page)
        assertSame(page, cache.get("seele"))
        assertNull(cache.get("hysilens"))
        now += 120_000_000_000L
        assertNull(cache.get("seele"))
        repeat(13) { cache.put("page$it", page) }
        assertNull(cache.get("page0"))
        assertSame(page, cache.get("page12"))
    }

    @Test fun webSortSupersedesOldResultsAndRetainsSubmittedQueryOnRetry() {
        val state = BrowseUiState(scope) { _, _ -> error("Unexpected native request") }
        state.query = "hysilens"
        state.sort = "kudos_count"
        val kudos = WebTarget(state.draftUrl(null)!!, false, true)
        state.startWeb(kudos)
        assertTrue(state.searched)
        assertEquals("kudos_count", kudos.url.toHttpUrl().queryParameter("work_search[sort_column]"))
        state.sort = "revised_at"
        val recent = WebTarget(state.draftUrl(null)!!, false, true)
        state.startWeb(recent)
        state.finishWeb(kudos, ListingPage(listOf(work(1)), null))
        assertTrue(state.loading)
        assertTrue(state.works.isEmpty())
        assertEquals("revised_at", recent.url.toHttpUrl().queryParameter("work_search[sort_column]"))
        assertEquals("desc", recent.url.toHttpUrl().queryParameter("work_search[sort_direction]"))
        state.failWeb(recent, "offline")
        state.query = "draft"
        val retry = state.webRetry!!
        state.startWeb(retry)
        state.finishWeb(retry, ListingPage(listOf(work(2)), null))
        assertEquals("hysilens", state.checkpoint().submitted)
        assertEquals(2L, state.works.single().id)
        assertFalse(state.loading)
    }

    @Test fun quickSearchMatchesHomepageForm() {
        for (word in listOf("seele", "hysilens")) {
            val state = BrowseUiState(scope) { _, _ -> throw IOException("offline") }
            state.query = word
            state.submit()
            assertEquals("https://archiveofourown.org/works/search?work_search%5Bquery%5D=$word", state.browserUrl(null))
        }
    }

    @Test fun challengeSurvivesPageFailureAndClearsOnManualRetry() {
        var calls = 0
        val state = BrowseUiState(scope) { _, _ ->
            when (++calls) {
                1 -> ListingPage(listOf(work(1)), "/works/search?page=2")
                2 -> throw CloudflareChallenge(403)
                else -> ListingPage(listOf(work(2)), null)
            }
        }
        state.submit()
        state.nextPage()
        state.enter(isTag = false)
        assertEquals(2, calls)
        assertTrue(state.issue is CloudflareChallenge)
        assertEquals("https://archiveofourown.org/works/search?page=2", state.browserUrl(null))
        state.nextPage()
        assertNull(state.issue)
        assertEquals(listOf(1L, 2L), state.works.map { it.id })
    }

    @Test fun repeatedSubmitKeepsFirstRequestAndBrowserUsesSubmittedCriteria() {
        var calls = 0
        lateinit var pending: Continuation<ListingPage>
        val state = BrowseUiState(scope) { _, _ ->
            calls++
            suspendCoroutine { pending = it }
        }
        state.query = "星 空"
        state.completeOnly = true
        state.sort = "kudos_count"
        state.submit()
        state.submit()
        assertEquals(1, calls)
        state.query = "draft"
        val url = requireNotNull(state.browserUrl(null)).toHttpUrl()
        assertEquals("星 空", url.queryParameter("work_search[query]"))
        assertEquals("kudos_count", url.queryParameter("work_search[sort_column]"))
        assertEquals("T", url.queryParameter("work_search[complete]"))
        state.cancel()
        pending.resume(ListingPage(listOf(work(1)), null))
        assertFalse(state.loading)
        assertTrue(state.works.isEmpty())
        assertNotNull(state.error)
        state.retryFirst()
        assertEquals(2, calls)
        pending.resume(ListingPage(listOf(work(2)), null))
        assertEquals(2L, state.works.single().id)
    }

    @Test fun browserUsesTagOrNextPageAndRejectsExternalLinks() {
        val state = BrowseUiState(scope) { _, url ->
            if (url == null) ListingPage(listOf(work(1)), "/tags/Foo/works?page=2")
            else throw IOException("offline")
        }
        state.enter(isTag = false)
        assertNull(state.browserUrl(null))
        state.submit()
        state.nextPage()
        assertEquals("https://archiveofourown.org/tags/Foo/works?page=2", state.browserUrl("/tags/Foo"))
        val failed = BrowseUiState(scope) { _, _ -> throw IOException("offline") }
        failed.enter(isTag = true)
        assertEquals("https://archiveofourown.org/tags/Foo/works", failed.browserUrl("/tags/Foo"))
        assertNull(failed.browserUrl("https://example.org/"))
    }

    @Test fun supersededRequestCannotPublishOrClearNewLoadingState() {
        val pending = mutableMapOf<String, Continuation<ListingPage>>()
        val state = BrowseUiState(scope) { query, _ ->
            suspendCoroutine { pending[query.text] = it }
        }
        state.query = "old"
        state.submit()
        state.query = "current"
        state.submit()
        pending.getValue("old").resume(ListingPage(listOf(work(1)), "old-next"))
        assertTrue(state.loading)
        assertTrue(state.works.isEmpty())
        assertNull(state.nextUrl)
        pending.getValue("current").resume(ListingPage(listOf(work(2)), "new-next"))
        assertEquals(listOf(2L), state.works.map { it.id })
        assertEquals("new-next", state.nextUrl)
        assertFalse(state.loading)
    }

    @Test fun pageRetryKeepsPreviousResultsAndSubmittedQuery() {
        val calls = mutableListOf<Pair<String, String?>>()
        val state = BrowseUiState(scope) { query, url ->
            calls.add(query.text to url)
            when (calls.size) {
                1 -> ListingPage(listOf(work(1)), "page-two")
                2 -> throw IOException("offline")
                else -> ListingPage(listOf(work(1), work(2), work(2)), null)
            }
        }
        state.query = "submitted"
        state.submit()
        val scroll = state.listState
        state.query = "draft"
        state.nextPage()
        assertEquals(listOf(1L), state.works.map { it.id })
        assertEquals("offline", state.pageError)
        assertNull(state.error)
        state.nextPage()
        assertEquals(listOf(null, "page-two", "page-two"), calls.map { it.second })
        assertTrue(calls.all { it.first == "submitted" })
        assertEquals(listOf(1L, 2L), state.works.map { it.id })
        assertSame(scroll, state.listState)
        assertNull(state.pageError)
    }

    @Test fun restorationResumesFailedPageAndRestoresScrollWithoutSavingWorks() {
        val snapshot = BrowseCheckpoint(
            draft = "unsubmitted edit", submitted = "original", complete = true,
            pages = 3, index = 2, offset = 17,
        )
        val calls = mutableListOf<String?>()
        val restored = BrowseUiState(scope, snapshot) { query, url ->
            assertEquals("original", query.text)
            assertTrue(query.completeOnly)
            calls += url
            when (calls.size) {
                1 -> ListingPage(listOf(work(1)), "two")
                2 -> throw IOException("offline")
                3 -> ListingPage(listOf(work(2)), "three")
                else -> ListingPage(listOf(work(3)), null)
            }
        }
        restored.enter(isTag = false)
        assertEquals(snapshot, restored.checkpoint())
        restored.nextPage()
        assertEquals(listOf(null, "two", "two", "three"), calls)
        assertEquals(2, restored.listState.firstVisibleItemIndex)
        assertEquals(17, restored.listState.firstVisibleItemScrollOffset)
        assertEquals(snapshot, restored.checkpoint())
        restored.enter(isTag = false)
        assertEquals(4, calls.size)
    }

    private fun work(id: Long) = WorkSummary(
        id, "work", "", "", "", "", false, emptyList(), emptyList(), "", "", emptyMap()
    )
}
