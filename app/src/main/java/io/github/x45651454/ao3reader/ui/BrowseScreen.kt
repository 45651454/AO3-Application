package io.github.x45651454.ao3reader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import io.github.x45651454.ao3reader.data.SearchMode
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.x45651454.ao3reader.data.Rating
import io.github.x45651454.ao3reader.data.Repo
import io.github.x45651454.ao3reader.data.Tag
import io.github.x45651454.ao3reader.data.WorkSummary
import io.github.x45651454.ao3reader.ui.theme.canonicalTagCategory
import io.github.x45651454.ao3reader.ui.theme.tagColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val SORT_OPTIONS = listOf(
    "_score" to "最佳匹配",
    "kudos_count" to "Kudos",
    "revised_at" to "最近更新",
    "word_count" to "字数",
)

/**
 * 卡片上每类标签的名额，同时充当白名单：不在表里的分类一律不显示（警告、分级、同人圈都在此列）。
 * 关系和角色名额最大，保证它们不会被其他标签挤掉——详情页仍然完整展示警告。
 */
private val CARD_TAG_QUOTA = mapOf(
    "relationship" to 4,
    "character" to 4,
    "freeform" to 3,
    "category" to 1,
)

internal fun previewTags(tags: List<Tag>): List<Tag> {
    val used = mutableMapOf<String, Int>()
    return tags.filter { tag ->
        val key = canonicalTagCategory(tag.category)
        val max = CARD_TAG_QUOTA[key] ?: 0
        val n = used[key] ?: 0
        if (n < max) {
            used[key] = n + 1
            true
        } else {
            false
        }
    }.take(8)
}

@Composable
internal fun BrowseScreen(
    mode: SearchMode,
    repo: Repo,
    tag: Screen.BrowseTag?,
    onOpenWork: (Long) -> Unit,
    onBack: (() -> Unit)? = null,
    state: BrowseUiState,
    ratingVisibility: Rating.Visibility = Rating.Visibility(),
) {
    val s = state
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current

    // 作品 id → 阅读进度。进入本页时（含从阅读页返回）重新拉一次；
    // 延迟 400ms 是因为阅读页的进度落盘在退出动画（约 280ms）结束的 onDispose 里才执行，
    // 立即查询会读到旧值。
    var progressMap by remember { mutableStateOf(emptyMap<Long, Float>()) }
    LaunchedEffect(Unit) {
        delay(400)
        progressMap = withContext(Dispatchers.IO) { repo.db.progressMap() }
    }

    // 只在渲染层过滤：state.works 里始终是原始未过滤数据，
    // 设置变化时重组即可立即生效，不动网络请求和分页（nextUrl）。
    val visibleWorks = remember(s.works, ratingVisibility) {
        Rating.filterVisible(s.works, ratingVisibility)
    }

    fun submit(next: Boolean = false) {
        focusManager.clearFocus()
        val url = if (next) s.nextUrl else s.draftUrl(tag?.url)
        when {
            mode == SearchMode.NATIVE || url == null -> if (next) s.nextPage() else s.submit()
            mode == SearchMode.WEB -> s.startWeb(WebTarget(url, next, !next))
            openTab(context, url) -> s.cancel()
        }
    }

    LaunchedEffect(s) {
        if (mode == SearchMode.NATIVE) s.enter(isTag = tag != null)
        else if (tag != null && !s.searched && !s.launchedTag) {
            s.launchedTag = true
            submit()
        }
    }

    Box(Modifier.fillMaxSize()) {
      Column(Modifier.fillMaxSize()) {
        if (tag != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
                Text(
                    tag.label,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            // 对应网页版标签页的「Search within results」：概念流不变，结果内再圈关键词
            OutlinedTextField(
                value = s.query,
                onValueChange = { s.query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                placeholder = { Text("在「${tag.label}」的结果内筛选") },
                singleLine = true,
                trailingIcon = {
                    IconButton(onClick = { submit() }) {
                        Icon(Icons.Filled.Search, contentDescription = "筛选")
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
            )
        } else {
            OutlinedTextField(
                value = s.query,
                onValueChange = { s.query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                placeholder = { Text("搜索作品（关键词、标题、作者）") },
                singleLine = true,
                trailingIcon = {
                    IconButton(onClick = { submit() }) {
                        Icon(Icons.Filled.Search, contentDescription = "搜索")
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SORT_OPTIONS.forEach { (value, label) ->
                    FilterChip(
                        selected = s.sort == value,
                        onClick = {
                            if (s.sort != value) {
                                s.sort = value
                                if (s.searched && mode != SearchMode.BROWSER) submit()
                            }
                        },
                        label = { Text(label) },
                    )
                }
                FilterChip(
                    selected = s.completeOnly,
                    onClick = {
                        s.completeOnly = !s.completeOnly
                        if (s.searched && mode != SearchMode.BROWSER) submit()
                    },
                    label = { Text("仅完结") },
                )
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                s.error != null || (s.loading && s.works.isEmpty() && s.nextUrl == null) ->
                    ListingActions(s, tag?.url, true, s::startWeb, Modifier.align(Alignment.Center).verticalScroll(rememberScrollState()))

                s.works.isEmpty() && s.nextUrl == null -> Text(
                    if (s.searched) "没有结果" else if (tag != null) "点搜索按钮打开标签页" else "输入关键词开始搜索，\n或从作品详情页点标签浏览",
                    Modifier.align(Alignment.Center),
                    style = MaterialTheme.typography.bodyMedium,
                )

                else -> LazyColumn(Modifier.fillMaxSize(), state = s.listState) {
                    items(visibleWorks, key = { it.id }) { work ->
                        WorkCard(work, progress = progressMap[work.id], onClick = { onOpenWork(work.id) })
                    }
                    item {
                        Column(
                            Modifier.fillMaxWidth().padding(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            if (s.loading || s.pageError != null) {
                                ListingActions(s, tag?.url, false, s::startWeb)
                            } else if (s.nextUrl != null) {
                                Button(onClick = { submit(next = true) }) {
                                    Text("加载下一页")
                                }
                            } else {
                                Text("没有更多了", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
      }
      s.web?.let { target ->
          key(target.url, s.startedAt) {
              ListingBrowser(target, s)
          }
      }
    }
}

@Composable
private fun ListingActions(
    state: BrowseUiState,
    tagUrl: String?,
    firstPage: Boolean,
    openWeb: (WebTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    val url = state.browserUrl(tagUrl)
    if (state.loading) {
        val start = state.startedAt
        var seconds by remember(start) { mutableStateOf(0L) }
        LaunchedEffect(start) {
            if (start == 0L) return@LaunchedEffect
            while (true) {
                seconds = (System.nanoTime() - start) / 1_000_000_000
                delay(1000)
            }
        }
        Column(modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            if (seconds >= 3) {
                Text("正在等待 AO3，已用 $seconds 秒", Modifier.padding(top = 12.dp))
            }
            if (seconds >= 15) {
                Text("单页请求最多等待 90 秒，无需重复搜索", style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = state::cancel) { Text("取消加载") }
            if (seconds >= 5 && url != null && state.web == null) {
                Button(onClick = { openWeb(WebTarget(url, !firstPage, false)) }) { Text("切换到内置网页") }
            }
            BrowserButton(url, onOpened = state::cancel)
        }
    } else {
        LoadErrorActions(
            message = (if (firstPage) state.error else state.pageError).orEmpty(),
            issue = state.issue,
            onWeb = if (state.webRetry != null) null else url?.let { { openWeb(WebTarget(it, !firstPage, false)) } },
            url = url,
            modifier = modifier,
            retryLabel = if (firstPage) "重试" else "重试下一页",
            onRetry = {
                val retry = state.webRetry
                if (retry != null) openWeb(retry)
                else if (firstPage) state.retryFirst() else state.nextPage()
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkCard(work: WorkSummary, progress: Float?, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                work.title,
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            RatingBadge(work.rating)
            // 进度小字跟在 NSFW 徽章之后，无底色、语义色，不抢标题视觉重心
            progress?.let(::progressLabel)?.let { label ->
                Text(
                    label,
                    Modifier.padding(start = 8.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        Text(
            "by ${work.author} · ${work.updated}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val badge = listOfNotNull(
            work.rating.ifEmpty { null },
            if (work.isComplete) "完结" else "连载中",
        ).joinToString(" · ")
        Text(
            badge,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (work.fandoms.isNotEmpty()) {
            Text(
                work.fandoms.joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val shownTags = previewTags(work.tags)
        if (shownTags.isNotEmpty()) {
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                shownTags.forEach { tag ->
                    val c = tagColors(tag.category)
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = c.container,
                        contentColor = c.content,
                    ) {
                        Text(
                            tag.name,
                            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                if (work.tags.size > shownTags.size) {
                    Text(
                        "+${work.tags.size - shownTags.size}",
                        Modifier.padding(vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (work.summary.isNotEmpty()) {
            Text(
                work.summary,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val statsLine = buildList {
            work.stats["words"]?.let { add("$it 词") }
            work.stats["chapters"]?.let { add("$it 章") }
            work.stats["kudos"]?.let { add("Kudos $it") }
            work.stats["comments"]?.let { add("评论 $it") }
        }.joinToString(" · ")
        if (statsLine.isNotEmpty()) {
            Text(
                statsLine,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    HorizontalDivider()
}
