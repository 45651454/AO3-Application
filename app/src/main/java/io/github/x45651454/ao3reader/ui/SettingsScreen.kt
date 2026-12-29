package io.github.x45651454.ao3reader.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.x45651454.ao3reader.data.ExportImport
import io.github.x45651454.ao3reader.data.Rating
import io.github.x45651454.ao3reader.data.Repo
import io.github.x45651454.ao3reader.data.ThemeMode
import io.github.x45651454.ao3reader.data.SearchMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val THEME_LABELS = mapOf(
    ThemeMode.SYSTEM to "跟随系统",
    ThemeMode.LIGHT to "浅色",
    ThemeMode.DARK to "深色",
)

@Composable
fun SettingsScreen(
    repo: Repo,
    themeMode: ThemeMode,
    searchMode: SearchMode,
    onSearchModeChange: (SearchMode) -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    ratingVisibility: Rating.Visibility,
    onRatingVisibilityChange: (Rating.Visibility) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(ExportImport.exportFrom(repo.db).toByteArray(Charsets.UTF_8))
                    }
                }.isSuccess
            }
            Toast.makeText(context, if (ok) "导出完成" else "导出失败", Toast.LENGTH_SHORT).show()
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val text = context.contentResolver.openInputStream(uri)?.use {
                        it.readBytes().toString(Charsets.UTF_8)
                    } ?: error("无法读取文件")
                    ExportImport.importInto(repo.db, text)
                }
            }
            result.onSuccess { (favCount, histCount, tagCount) ->
                Toast.makeText(
                    context,
                    "导入完成：收藏 $favCount 条，新增历史 $histCount 条，标签 $tagCount 条",
                    Toast.LENGTH_LONG,
                ).show()
            }.onFailure {
                Toast.makeText(context, "导入失败：${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(
            "设置",
            Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
            style = MaterialTheme.typography.titleLarge,
        )

        SectionTitle("外观")
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemeMode.entries.forEach { mode ->
                FilterChip(
                    selected = themeMode == mode,
                    onClick = { onThemeModeChange(mode) },
                    label = { Text(THEME_LABELS.getValue(mode)) },
                )
            }
        }

        SectionTitle("访问方式")
        SearchModePicker(searchMode, onSearchModeChange)
        Text(
            "内置网页自动导入搜索结果、作品详情和正文。需要验证或确认时会显示网页。系统浏览器仅用于搜索，网页内容不受下方分级过滤限制。",
            Modifier.padding(horizontal = 16.dp),
            style = MaterialTheme.typography.bodySmall,
        )

        SectionTitle("内容")
        Text(
            "按分级控制浏览列表显示哪些作品，五级独立开关，关闭即隐藏。书库中已收藏的内容不受影响。",
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        RatingRow(
            title = "Explicit（露骨）",
            detail = "18+，露骨的性或暴力描写",
            checked = ratingVisibility.explicit,
            onCheckedChange = { onRatingVisibilityChange(ratingVisibility.copy(explicit = it)) },
        )
        RatingRow(
            title = "Mature（成熟）",
            detail = "18+，明显的成人内容但非露骨描写",
            checked = ratingVisibility.mature,
            onCheckedChange = { onRatingVisibilityChange(ratingVisibility.copy(mature = it)) },
        )
        RatingRow(
            title = "Teen（青少年）",
            detail = "13+，轻度暴力或暗示性内容",
            checked = ratingVisibility.teen,
            onCheckedChange = { onRatingVisibilityChange(ratingVisibility.copy(teen = it)) },
        )
        RatingRow(
            title = "General（全年龄）",
            detail = "适合所有人",
            checked = ratingVisibility.general,
            onCheckedChange = { onRatingVisibilityChange(ratingVisibility.copy(general = it)) },
        )
        RatingRow(
            title = "Not Rated（未分级）",
            detail = "作者未选择分级——不代表内容安全",
            checked = ratingVisibility.notRated,
            onCheckedChange = { onRatingVisibilityChange(ratingVisibility.copy(notRated = it)) },
        )

        SectionTitle("数据")
        BackupAction(
            title = "导出备份",
            detail = "把收藏（含标签）、阅读历史和收藏的标签保存成 JSON 文件。",
            action = "导出",
            onClick = { exportLauncher.launch("ao3-backup.json") },
        )
        HorizontalDivider(Modifier.padding(vertical = 12.dp))
        BackupAction(
            title = "导入备份",
            detail = "从 JSON 文件恢复。同 id 的收藏会被文件里的内容覆盖。",
            action = "导入",
            onClick = {
                importLauncher.launch(
                    arrayOf("application/json", "text/plain", "application/octet-stream", "*/*")
                )
            },
        )
        HorizontalDivider(Modifier.padding(top = 24.dp))
        Text(
            "本应用是个人制作的第三方非官方应用，与 AO3（Archive of Our Own）及其运营方 OTW 无任何关联，" +
                "也未获得其授权或认可。应用中的作品信息均来自 AO3 公开页面，仅供个人阅读与收藏使用。" +
                "应用不提供登录功能，不会收集或上传任何个人数据。",
            Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 6.dp),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun RatingRow(
    title: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun BackupAction(title: String, detail: String, action: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onClick) { Text(action) }
    }
}
