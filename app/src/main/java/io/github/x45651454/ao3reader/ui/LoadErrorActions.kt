package io.github.x45651454.ao3reader.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.x45651454.ao3reader.data.AO3_BASE
import io.github.x45651454.ao3reader.data.CloudflareChallenge
import io.github.x45651454.ao3reader.data.CooldownException
import io.github.x45651454.ao3reader.data.NetworkIssue
import kotlinx.coroutines.delay

@Composable
internal fun BrowserButton(url: String?, verify: Boolean = false, onOpened: () -> Unit = {}) {
    if (url == null || !url.startsWith("$AO3_BASE/")) return
    val context = LocalContext.current
    val handler = LocalUriHandler.current
    val open = {
        try {
            handler.openUri(url)
            onOpened()
        } catch (_: IllegalArgumentException) {
            Toast.makeText(context, "无法打开链接，请检查浏览器设置", Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            Toast.makeText(context, "系统不允许打开浏览器", Toast.LENGTH_SHORT).show()
        }
    }
    if (verify) {
        Button(onClick = open) { Text("前往浏览器验证") }
    } else {
        TextButton(onClick = open) { Text("在浏览器中打开") }
    }
}

@Composable
internal fun WorkErrorActions(error: Exception, workId: Long, modifier: Modifier, onRetry: () -> Unit) {
    LoadErrorActions(
        message = error.message ?: "加载失败",
        issue = error as? NetworkIssue,
        url = "$AO3_BASE/works/$workId?view_full_work=true",
        modifier = modifier.verticalScroll(rememberScrollState()),
        onRetry = onRetry,
    )
}

@Composable
internal fun LoadErrorActions(
    message: String,
    issue: NetworkIssue?,
    url: String?,
    modifier: Modifier,
    retryLabel: String = "重试",
    onWeb: (() -> Unit)? = null,
    onRetry: () -> Unit,
) {
    val cooldown = issue as? CooldownException
    var remaining by remember(cooldown) { mutableStateOf(cooldown?.remainingSeconds ?: 0L) }
    LaunchedEffect(cooldown) {
        while (cooldown != null && remaining > 0) {
            delay(1000)
            remaining = cooldown.remainingSeconds
        }
    }
    var showDetails by remember(issue) { mutableStateOf(false) }
    Column(
        modifier.widthIn(max = 440.dp).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val title = when {
            cooldown == null -> message
            remaining > 0 -> cooldown.message
            else -> "等待结束，可以重试"
        }
        Text(title, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        if (cooldown?.botOverload == true) {
            Text(
                "AO3 提示，VPN 或浏览器隐私设置可能影响判断。倒计时结束后仍可能过载。",
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (issue is CloudflareChallenge) {
            Text(
                "请在浏览器中完成验证并继续浏览。验证状态不会同步到 App。",
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
            )
            BrowserButton(url, verify = true)
            TextButton(onClick = onRetry) { Text("在 App 内$retryLabel") }
        } else {
            Button(onClick = onRetry, enabled = remaining == 0L) { Text(retryLabel) }
            BrowserButton(url)
        }
        if (onWeb != null) TextButton(onClick = onWeb) { Text("用内置网页打开") }
        if (issue != null) {
            TextButton(onClick = { showDetails = true }) { Text("网络诊断") }
            if (showDetails) {
                AlertDialog(
                    onDismissRequest = { showDetails = false },
                    title = { Text("网络诊断") },
                    text = { Text(issue.diagnostic) },
                    confirmButton = { TextButton(onClick = { showDetails = false }) { Text("关闭") } },
                )
            }
        }
    }
}
