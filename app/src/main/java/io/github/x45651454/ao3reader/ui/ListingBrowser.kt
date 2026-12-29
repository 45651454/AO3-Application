package io.github.x45651454.ao3reader.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.x45651454.ao3reader.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

internal data class WebTarget(val url: String, val append: Boolean, val useDraft: Boolean)

@Composable
internal fun SearchModePicker(mode: SearchMode, select: (SearchMode) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SearchMode.entries.forEach { item ->
            FilterChip(mode == item, { select(item) }, { Text(item.label) })
        }
    }
}

internal fun openTab(context: Context, url: String): Boolean {
    if (!url.startsWith("$AO3_BASE/")) return false
    try {
        CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, Uri.parse(url))
        return true
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "找不到可用的浏览器", Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(context, "系统不允许打开浏览器", Toast.LENGTH_SHORT).show()
    }
    return false
}

// 只读取当前页面所需的作品节点。验证和内容确认由用户在原页面完成。
private fun exportPage(work: Boolean) = """
(() => {
  if (location.origin !== 'https://archiveofourown.org') return ['invalid'];
  const main = document.querySelector('#main');
  if ($work && main && main.querySelector('#chapters')) {
    const skin = main.querySelector('#workskin');
    const meta = main.querySelector('dl.work.meta.group');
    const content = skin && skin.querySelector('#chapters')
      ? skin.outerHTML
      : Array.from(main.querySelectorAll('.preface.group, #chapters'), n => n.outerHTML).join('');
    return ['data', location.href, (meta && !skin?.contains(meta) ? meta.outerHTML : '') + content];
  }
  if (!$work && main && main.querySelector('li.work.blurb')) {
    const nodes = main.querySelectorAll('li.work.blurb, ol.pagination');
    return ['data', location.href, Array.from(nodes, n => n.outerHTML).join('')];
  }
  if (document.querySelector('#challenge-form, #challenge-running, #cf-challenge-running, iframe[src*="challenges.cloudflare.com"]')
      || /just a moment|verify you are human|请稍候|checking your browser/i.test(document.title))
    return ['verify'];
  if (/bot servers are currently overloaded/i.test(document.body?.innerText.slice(0,500))) return ['busy'];
  if ($work && main?.querySelector('a[href*="view_adult=true"]')) return ['confirm'];
  if ($work) return ['unknown'];
  if (main && /\b0 (?:works )?found\b|no (?:works|results|matches) (?:were )?found|no results matched|couldn't find any works/i.test(main.innerText))
    return ['empty'];
  return ['unknown'];
})()
"""

@Composable
internal fun ListingBrowser(target: WebTarget, state: BrowseUiState) {
    PageBrowser(
        startUrl = target.url,
        work = false,
        active = { state.web === target },
        onCancel = state::cancel,
        fail = { state.failWeb(target, it) },
        parse = Repo.Companion::importListing,
        onSuccess = { state.finishWeb(target, it) },
        onEmpty = { state.finishWeb(target, ListingPage(emptyList(), null)) },
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun <T> PageBrowser(
    startUrl: String,
    work: Boolean,
    active: () -> Boolean,
    onCancel: () -> Unit,
    fail: (String) -> Unit,
    parse: (String, String) -> T,
    onSuccess: (T) -> Unit,
    onEmpty: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var verifying by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(0) }
    var navigation by remember { mutableStateOf(0) }
    val interactive = verifying || confirming

    LaunchedEffect(interactive) {
        if (!interactive) {
            kotlinx.coroutines.delay(90_000)
            fail("内置网页加载超时，请稍后重试")
        }
    }
    androidx.activity.compose.BackHandler(enabled = interactive, onBack = onCancel)
    Column(if (interactive) Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
           else Modifier.clearAndSetSemantics { }.layout { measurable, constraints ->
               val page = measurable.measure(constraints)
               layout(0, 0) { page.place(-page.width, 0) }
           }) {
        if (interactive) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onCancel) { Text("取消") }
                Text(if (confirming) "请查看 AO3 的内容提示" else "请完成验证，随后将自动加载作品")
            }
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.domStorageEnabled = true
                    settings.javaScriptEnabled = true
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                            val blocked = request.isForMainFrame && !request.url.toString().startsWith("$AO3_BASE/")
                            if (blocked) fail("内置网页仅支持 AO3 链接")
                            return blocked
                        }

                        override fun onPageStarted(v: WebView, link: String, icon: android.graphics.Bitmap?) {
                            navigation++
                            status = 0
                            confirming = false
                            verifying = false
                        }

                        override fun onReceivedHttpError(v: WebView, req: WebResourceRequest, response: android.webkit.WebResourceResponse) {
                            if (!req.isForMainFrame) return
                            status = response.statusCode
                            if (response.responseHeaders?.any {
                                    it.key.equals("cf-mitigated", true) && it.value.equals("challenge", true)
                                } == true) verifying = true
                        }

                        override fun onReceivedError(v: WebView, req: WebResourceRequest, error: android.webkit.WebResourceError) {
                            if (req.isForMainFrame) fail("内置网页连接失败（${error.errorCode}），请检查网络")
                        }

                        override fun onPageFinished(v: WebView, link: String) {
                            if (!active() || link != v.url || !link.startsWith("$AO3_BASE/")) return
                            val ticket = navigation
                            v.evaluateJavascript(exportPage(work)) { json ->
                                scope.launch {
                                    if (!active() || navigation != ticket) return@launch
                                    try {
                                        val result = withContext(Dispatchers.Default) { JSONArray(json) }
                                        if (navigation != ticket) return@launch
                                        when (result.getString(0)) {
                                            "verify" -> verifying = true
                                            "confirm" -> confirming = true
                                            "busy" -> fail("AO3 将请求判为自动访问，服务器繁忙，请稍后再试")
                                            "empty" -> onEmpty()
                                            "data" -> {
                                                val page = withContext(Dispatchers.Default) {
                                                    parse(result.getString(1), result.getString(2))
                                                }
                                                if (active() && navigation == ticket) onSuccess(page)
                                            }
                                            else -> when {
                                                status == 429 -> fail("AO3 限流中（HTTP 429），请稍后重试")
                                                verifying && status == 403 -> Unit
                                                status != 0 -> fail("AO3 网页请求失败（HTTP $status）")
                                                work -> fail("未找到正文，作品可能需要登录或已不可用")
                                                else -> fail("未识别到 AO3 作品列表，请稍后重试或在浏览器中查看")
                                            }
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        if (active() && navigation == ticket) {
                                            fail(if (work) "未能读取完整作品，请在浏览器中查看" else "无法解析 AO3 搜索结果")
                                        }
                                    }
                                }
                            }
                        }
                    }
                    loadUrl(startUrl)
                }
            },
            onRelease = {
                it.webViewClient = WebViewClient()
                it.stopLoading()
                it.destroy()
            },
        )
    }
}
