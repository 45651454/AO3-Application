package io.github.x45651454.ao3reader.ui

import android.widget.Toast
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.x45651454.ao3reader.data.Repo
import io.github.x45651454.ao3reader.data.WorkDetail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun DownloadButton(
    repo: Repo,
    detail: WorkDetail,
    downloaded: Boolean,
    onDownloadedChange: (Boolean) -> Unit,
) {
    var busy by remember(detail.id) { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    fun changeDownload(save: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (save) repo.db.saveDownload(detail) else repo.db.removeDownload(detail.id)
                }
                onDownloadedChange(save)
                val message = when {
                    !save -> "已删除下载"
                    detail.hasMetadata -> "已下载正文和作品详情"
                    else -> "已下载正文，联网后打开作品可补齐详情"
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, if (save) "下载失败，请重试" else "删除失败，请重试", Toast.LENGTH_SHORT).show()
            } finally {
                busy = false
            }
        }
    }

    TextButton(
        onClick = {
            if (downloaded) confirmDelete = true else changeDownload(true)
        },
        enabled = !busy,
    ) {
        Text(
            when {
                busy -> if (downloaded) "删除中…" else "下载中…"
                downloaded -> "已下载"
                else -> "下载"
            },
            style = MaterialTheme.typography.labelLarge,
            color = if (downloaded) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除下载") },
            text = { Text("删除后需要联网重新下载才能离线阅读。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        changeDownload(false)
                    },
                ) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("取消") }
            },
        )
    }
}
