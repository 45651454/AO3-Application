package io.github.x45651454.ao3reader.ui

import android.os.Bundle
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.x45651454.ao3reader.data.AO3_BASE
import io.github.x45651454.ao3reader.data.NetworkIssue
import io.github.x45651454.ao3reader.data.ListingPage
import io.github.x45651454.ao3reader.data.Repo
import io.github.x45651454.ao3reader.data.WorkSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal data class BrowseQuery(val text: String, val sort: String, val completeOnly: Boolean)

internal data class BrowseCheckpoint(
    val draft: String = "",
    val submitted: String? = null,
    val sort: String = "_score",
    val complete: Boolean = false,
    val pages: Int = 0,
    val index: Int = 0,
    val offset: Int = 0,
) {
    fun toBundle() = Bundle().apply {
        putString("draft", draft)
        putString("submitted", submitted)
        putString("sort", sort)
        putBoolean("complete", complete)
        putInt("pages", pages)
        putInt("index", index)
        putInt("offset", offset)
    }

    companion object {
        fun from(bundle: Bundle?) = if (bundle == null) BrowseCheckpoint() else BrowseCheckpoint(
            draft = bundle.getString("draft").orEmpty(),
            submitted = bundle.getString("submitted"),
            sort = bundle.getString("sort") ?: "_score",
            complete = bundle.getBoolean("complete"),
            pages = bundle.getInt("pages"),
            index = bundle.getInt("index"),
            offset = bundle.getInt("offset"),
        )
    }
}

internal class BrowseViewModel(handle: SavedStateHandle) : ViewModel() {
    private val restored = handle.remove<Bundle>("browse") ?: Bundle()
    private val sessions = mutableMapOf<String, BrowseUiState>()

    init {
        handle.setSavedStateProvider("browse") {
            Bundle(restored).apply {
                sessions.forEach { (key, session) -> putBundle(key, session.checkpoint().toBundle()) }
            }
        }
    }

    fun session(repo: Repo, tagUrl: String?): BrowseUiState {
        val key = tagUrl ?: "search"
        return sessions.getOrPut(key) {
            BrowseUiState(viewModelScope, BrowseCheckpoint.from(restored.getBundle(key))) { query, next ->
                when {
                    next != null -> repo.listing(next)
                    tagUrl != null -> repo.listing(tagUrl, query.text)
                    else -> repo.search(query.text, query.sort, query.completeOnly)
                }
            }.also { restored.remove(key) }
        }
    }

    fun retainTags(urls: Set<String>) {
        val retained = urls + "search"
        (sessions.keys - retained).forEach { sessions.remove(it)?.cancel() }
        (restored.keySet() - retained).forEach(restored::remove)
    }
}

internal class BrowseUiState(
    private val scope: CoroutineScope,
    saved: BrowseCheckpoint = BrowseCheckpoint(),
    private val fetch: suspend (BrowseQuery, String?) -> ListingPage,
) {
    var query by mutableStateOf(saved.draft)
    var sort by mutableStateOf(saved.sort)
    var completeOnly by mutableStateOf(saved.complete)
    private var submitted = saved.submitted?.let { BrowseQuery(it, sort, completeOnly) }
    val searched get() = submitted != null
    var launchedTag = false
    var web by mutableStateOf<WebTarget?>(null)
        private set
    var webRetry by mutableStateOf<WebTarget?>(null)
        private set

    var works by mutableStateOf(emptyList<WorkSummary>())
        private set
    var nextUrl by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var startedAt by mutableStateOf(0L)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var pageError by mutableStateOf<String?>(null)
        private set
    var issue by mutableStateOf<NetworkIssue?>(null)
        private set

    private var pages = 0
    private var restorePages = saved.pages
    private val restoreIndex = saved.index
    private val restoreOffset = saved.offset
    var listState by mutableStateOf(LazyListState())
        private set
    private var generation = 0L
    private var job: Job? = null

    fun checkpoint() = BrowseCheckpoint(
        draft = query,
        submitted = submitted?.text,
        sort = sort,
        complete = completeOnly,
        pages = maxOf(pages, restorePages),
        index = if (restorePages > 0) restoreIndex else listState.firstVisibleItemIndex,
        offset = if (restorePages > 0) restoreOffset else listState.firstVisibleItemScrollOffset,
    )

    fun enter(isTag: Boolean) {
        if (pages == 0 && !loading && error == null && (searched || isTag)) {
            if (!searched) submitted = BrowseQuery(query, sort, completeOnly)
            load(null)
        }
    }

    fun submit() {
        val criteria = BrowseQuery(query, sort, completeOnly)
        if (loading && pages == 0 && criteria == submitted) return
        cancel()
        submitted = criteria
        works = emptyList()
        nextUrl = null
        pages = 0
        restorePages = 0
        listState = LazyListState()
        load(null)
    }

    fun draftUrl(tagUrl: String?): String? = runCatching {
        if (tagUrl == null) Repo.searchUrl(query, sort, completeOnly).toString()
        else Repo.listingUrl(tagUrl, query).toString()
    }.getOrNull()

    fun startWeb(target: WebTarget) {
        if (web?.url == target.url) return
        cancel()
        if (!target.append) {
            if (target.useDraft || submitted == null) submitted = BrowseQuery(query, sort, completeOnly)
            pages = 0
            restorePages = 0
            works = emptyList()
            nextUrl = null
            listState = LazyListState()
        }
        error = null
        pageError = null
        issue = null
        webRetry = null
        web = target
        startedAt = System.nanoTime()
        loading = true
    }

    fun finishWeb(target: WebTarget, page: ListingPage) {
        if (web !== target) return
        web = null
        loading = false
        addPage(page)
    }

    fun failWeb(target: WebTarget, message: String) {
        if (web !== target) return
        web = null
        loading = false
        webRetry = target.copy(useDraft = false)
        if (target.append) pageError = message else error = message
    }

    private fun addPage(page: ListingPage) {
        val seen = works.mapTo(HashSet()) { it.id }
        works = works + page.works.filter { seen.add(it.id) }
        nextUrl = page.nextUrl
        pages++
    }

    fun retryFirst() {
        if (!loading && pages == 0) load(null)
    }

    fun nextPage() {
        if (!loading) nextUrl?.let(::load)
    }

    fun cancel() {
        generation++
        job?.cancel()
        web?.let { webRetry = it.copy(useDraft = false) }
        web = null
        if (loading) {
            loading = false
            if (pages == 0) error = "已取消加载"
        }
    }

    // 用户可能已改动搜索框。跳转时沿用实际提交的条件或正在加载的分页链接。
    fun browserUrl(tagUrl: String?): String? {
        val criteria = submitted ?: return null
        val next = nextUrl
        val url = try {
            when {
                next != null -> Repo.listingUrl(next)
                tagUrl != null -> Repo.listingUrl(tagUrl, criteria.text)
                else -> Repo.searchUrl(criteria.text, criteria.sort, criteria.completeOnly)
            }
        } catch (_: IllegalArgumentException) {
            return null
        }
        return url.toString().takeIf { it.startsWith("$AO3_BASE/") }
    }

    private fun load(startUrl: String?) {
        webRetry = null
        val criteria = submitted ?: return
        val ticket = ++generation
        loading = true
        error = null
        pageError = null
        issue = null
        job = scope.launch {
            try {
                var url = startUrl
                // On process recreation, rebuild the loaded pages before restoring the scroll position.
                do {
                    startedAt = System.nanoTime()
                    val page = fetch(criteria, url)
                    if (ticket != generation) return@launch
                    addPage(page)
                    url = page.nextUrl
                } while (pages < restorePages && url != null)
                if (restorePages > 0) {
                    listState = LazyListState(restoreIndex, restoreOffset)
                    restorePages = 0
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (ticket == generation) {
                    issue = e as? NetworkIssue
                    val message = e.message ?: "加载失败"
                    if (pages == 0) error = message else pageError = message
                }
            } finally {
                if (ticket == generation) loading = false
            }
        }
    }
}
