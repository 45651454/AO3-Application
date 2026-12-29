package io.github.x45651454.ao3reader.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.x45651454.ao3reader.data.Repo
import io.github.x45651454.ao3reader.data.Tag
import io.github.x45651454.ao3reader.data.WorkDetail
import io.github.x45651454.ao3reader.ui.theme.canonicalTagCategory
import io.github.x45651454.ao3reader.ui.theme.tagColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val STAT_LABELS = listOf(
    "published" to "发布于",
    "updated" to "更新于",
    "words" to "字数",
    "chapters" to "章节",
    "language" to "语言",
    "kudos" to "Kudos",
    "comments" to "评论",
    "bookmarks" to "书签",
    "hits" to "点击",
)

private val TAG_GROUPS = listOf(
    setOf("rating") to "分级",
    setOf("warning", "warnings") to "警告",
    setOf("category", "categories") to "分类",
    setOf("fandom", "fandoms") to "同人圈",
    setOf("relationship", "relationships") to "关系",
    setOf("character", "characters") to "角色",
    setOf("freeform", "freeforms") to "标签",
)

@Composable
fun DetailScreen(
    repo: Repo,
    useWeb: Boolean,
    workId: Long,
    onBack: () -> Unit,
    onRead: () -> Unit,
    onOpenTag: (Tag) -> Unit,
    onOpenTagPicker: (workId: Long, title: String, author: String, rating: String, workTags: List<String>) -> Unit,
) {
    var detail by remember { mutableStateOf<WorkDetail?>(null) }
    var error by remember { mutableStateOf<Exception?>(null) }
    var reload by remember { mutableStateOf(0) }
    var isFavorite by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(-1f) }
    var favTagNames by remember { mutableStateOf(emptySet<String>()) }
    var savedTags by remember { mutableStateOf(emptyList<String>()) }
    var downloaded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val loader = remember(repo, workId, useWeb) { WorkLoader(repo, workId, useWeb) }
    LaunchedEffect(loader, reload) {
        error = null
        detail = null
        try {
            val local = withContext(Dispatchers.IO) {
                isFavorite = repo.db.isFavorite(workId)
                progress = repo.db.progressFor(workId)
                favTagNames = repo.db.tagFavorites().map { it.name }.toSet()
                savedTags = repo.db.favoriteTagsFor(workId)
                repo.db.downloadedWork(workId)
            }
            downloaded = local != null
            if (local != null) {
                detail = local
                if (local.hasMetadata) return@LaunchedEffect
            }
            val online = loader.load()
            if (local != null) {
                withContext(Dispatchers.IO) { repo.db.backfillMetadata(online) }
            }
            detail = online
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (detail == null) error = e
        }
    }

    val toggleTagFavorite: (Tag) -> Unit = { tag ->
        scope.launch {
            val removing = tag.name in favTagNames
            val ok = runCatching {
                withContext(Dispatchers.IO) {
                    if (removing) {
                        repo.db.removeTagFavorite(tag.name)
                    } else {
                        repo.db.addTagFavorite(tag.name, tag.href)
                    }
                }
            }.isSuccess
            if (ok) {
                favTagNames = if (removing) favTagNames - tag.name else favTagNames + tag.name
                Toast.makeText(
                    context,
                    if (removing) "已取消收藏：${tag.name}" else "已收藏标签：${tag.name}",
                    Toast.LENGTH_SHORT,
                ).show()
            } else {
                Toast.makeText(context, "操作失败，请重试", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
            Text("作品详情", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            detail?.let { work ->
                DownloadButton(repo, work, downloaded) { downloaded = it }
            }
        }

        val d = detail
        val err = error
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                err != null -> WorkErrorActions(err, workId, Modifier.align(Alignment.Center)) { reload++ }

                d == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))

                else -> LazyColumn(Modifier.fillMaxSize()) {
                    item {
                        Column(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Text(
                                    d.title,
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.headlineSmall,
                                )
                                RatingBadge(d.rating, Modifier.padding(top = 4.dp))
                            }
                            Text(
                                "by ${d.author}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (!d.hasMetadata) {
                                Text(
                                    "本地正文可读，联网后重新打开此页可补齐标签和简介。",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            val statsLine = STAT_LABELS
                                .mapNotNull { (key, label) -> d.stats[key]?.let { "$label $it" } }
                                .joinToString(" · ")
                            if (statsLine.isNotEmpty()) {
                                Text(
                                    statsLine,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (d.summary.isNotEmpty()) {
                                Text(d.summary, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    TAG_GROUPS.forEach { (keys, label) ->
                        val groupTags = d.tags.filter { it.category in keys }
                        if (groupTags.isNotEmpty()) {
                            item(key = label) {
                                TagSection(
                                    label = label,
                                    category = keys.first(),
                                    tags = groupTags,
                                    favNames = favTagNames,
                                    onOpenTag = onOpenTag,
                                    onToggleFavorite = toggleTagFavorite,
                                )
                            }
                        }
                    }
                }
            }
            loader.Browser()
        }

        if (d != null) {
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .combinedClickable(
                            onClick = {
                                scope.launch {
                                    val ok = runCatching {
                                        withContext(Dispatchers.IO) {
                                            if (isFavorite) {
                                                repo.db.removeFavorite(workId)
                                            } else {
                                                repo.db.addFavorite(workId, d.title, d.author, rating = d.rating)
                                            }
                                        }
                                    }.isSuccess
                                    if (ok) {
                                        if (isFavorite) savedTags = emptyList()
                                        isFavorite = !isFavorite
                                    } else {
                                        Toast.makeText(context, "操作失败，请重试", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            onLongClickLabel = "按标签收藏",
                            onLongClick = {
                                onOpenTagPicker(
                                    workId,
                                    d.title,
                                    d.author,
                                    d.rating,
                                    d.tags
                                        .filter { canonicalTagCategory(it.category) == "relationship" }
                                        .map { it.name }
                                        .distinct(),
                                )
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = if (isFavorite) "取消收藏" else "收藏",
                        tint = if (isFavorite) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                if (savedTags.isNotEmpty()) {
                    Text(
                        savedTags.joinToString("、"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = onRead) {
                    Text(if (progress > 0.01f) "继续阅读 ${(progress * 100).toInt()}%" else "开始阅读")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagSection(
    label: String,
    category: String,
    tags: List<Tag>,
    favNames: Set<String>,
    onOpenTag: (Tag) -> Unit,
    onToggleFavorite: (Tag) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = tagColors(category).content)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tags.forEach { tag ->
                TagChip(
                    name = tag.name,
                    category = tag.category.ifEmpty { category },
                    saved = tag.name in favNames,
                    onClick = { onOpenTag(tag) },
                    onLongClick = { onToggleFavorite(tag) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TagChip(
    name: String,
    category: String,
    saved: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val c = tagColors(category)
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (saved) MaterialTheme.colorScheme.secondaryContainer else c.container,
        contentColor = if (saved) MaterialTheme.colorScheme.onSecondaryContainer else c.content,
        border = if (saved) null else BorderStroke(1.dp, c.content.copy(alpha = 0.35f)),
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Text(
            name,
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelLarge,
        )
    }
}
