package io.github.x45651454.ao3reader.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class Repo(private val client: Ao3Client, val db: LibraryDb) {
    private val recent = RecentListings()

    private val workCache = object : LinkedHashMap<Pair<Long, Boolean>, WorkDetail>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Long, Boolean>, WorkDetail>?): Boolean =
            size > 5
    }

    /**
     * 标签/列表流。withinQuery 非空时拼 work_search[query]，
     * 对应网页版标签页的「Search within results」：仍是该标签的概念流，
     * 只是在结果内再圈一层关键词。分页 nextUrl 由 AO3 生成，自动带上该参数。
     */
    suspend fun listing(url: String, withinQuery: String? = null): ListingPage {
        val finalUrl = listingUrl(url, withinQuery)
        recent.get(finalUrl.toString())?.let { return it }
        val html = client.getListingHtml(finalUrl.toString())
        // 全文可能有几 MB，解析放 Default 避免阻塞主线程
        val page = withContext(Dispatchers.Default) { Parser.parseListing(html) }
        val result = page.copy(nextUrl = page.nextUrl?.let { finalUrl.resolve(it)?.toString() })
        if (result.works.isNotEmpty()) recent.put(finalUrl.toString(), result)
        return result
    }

    suspend fun search(query: String, sortColumn: String, completeOnly: Boolean): ListingPage =
        listing(searchUrl(query, sortColumn, completeOnly).toString())

    suspend fun work(id: Long, webLoad: (suspend () -> WorkDetail)? = null): WorkDetail {
        // 同一模式下详情和阅读共享已解析的整篇作品，避免混用两个会话的内容。
        val key = id to (webLoad != null)
        synchronized(workCache) { workCache[key] }?.let { return it }
        val detail = webLoad?.invoke() ?: run {
            val html = client.getHtml(workUrl(id))
            withContext(Dispatchers.Default) { Parser.parseWork(html, id) }
        }
        synchronized(workCache) { workCache[key] = detail }
        return detail
    }

    companion object {
        internal fun workUrl(id: Long) = "$AO3_BASE/works/$id?view_full_work=true"

        internal fun importWork(id: Long, url: String, html: String): WorkDetail {
            val actual = url.toHttpUrlOrNull()
            require(actual != null && actual.toString().startsWith("$AO3_BASE/") &&
                actual.encodedPath.trimEnd('/') == "/works/$id") { "网页与所选作品不符" }
            return Parser.parseWork(html, id)
        }

        internal fun importListing(url: String, html: String): ListingPage {
            val base = url.toHttpUrlOrNull()
            require(base != null && base.toString().startsWith("$AO3_BASE/")) { "仅支持 AO3 网页" }
            val page = Parser.parseListing(html)
            require(page.works.isNotEmpty()) { "未找到作品，请等搜索结果显示后再导入" }
            val next = page.nextUrl?.let { base.resolve(it)?.toString() }
            return page.copy(nextUrl = next?.takeIf { it.startsWith("$AO3_BASE/") })
        }

        internal fun searchUrl(query: String, sortColumn: String, completeOnly: Boolean): okhttp3.HttpUrl {
            val builder = (AO3_BASE + "/works/search").toHttpUrl().newBuilder()
            if (query.isNotBlank()) builder.addQueryParameter("work_search[query]", escapeSearchQuery(query))
            if (sortColumn != "_score") {
                builder.addQueryParameter("work_search[sort_column]", sortColumn)
                builder.addQueryParameter("work_search[sort_direction]", "desc")
            }
            if (completeOnly) builder.addQueryParameter("work_search[complete]", "T")
            // 首页快速搜索的提交按钮没有 name。保留空搜索的显式提交。
            if (query.isBlank()) builder.addQueryParameter("commit", "Search")
            return builder.build()
        }

        internal fun listingUrl(href: String, withinQuery: String? = null): okhttp3.HttpUrl {
            val url = requireNotNull(AO3_BASE.toHttpUrl().resolve(href)) { "无效的列表链接" }
            require(url.toString().startsWith("$AO3_BASE/")) { "仅支持 AO3 列表链接" }
            val builder = url.newBuilder()
            // Some work pages link to the tag profile instead of its works listing.
            val segments = url.encodedPathSegments.dropLastWhile { it.isEmpty() }
            if (segments.size == 2 && segments[0] == "tags") {
                builder.addPathSegment("works")
            }
            if (!withinQuery.isNullOrBlank()) {
                builder.setQueryParameter("work_search[query]", escapeSearchQuery(withinQuery))
            }
            return builder.build()
        }
    }
}

// 只缓存最近成功的原生列表，网页会话的内容不会写入这里。
internal class RecentListings(private val now: () -> Long = System::nanoTime) {
    private val entries = LinkedHashMap<String, Pair<Long, ListingPage>>()

    @Synchronized fun get(url: String): ListingPage? {
        val (time, page) = entries[url] ?: return null
        if (now() - time < 120_000_000_000L) return page
        entries.remove(url)
        return null
    }

    @Synchronized fun put(url: String, page: ListingPage) {
        entries[url] = now() to page
        if (entries.size > 12) entries.remove(entries.keys.first())
    }
}
