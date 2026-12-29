package io.github.x45651454.ao3reader.data

import android.content.Context
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cache
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.ProtocolException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resumeWithException

const val AO3_BASE = "https://archiveofourown.org"

class Ao3Client internal constructor(
    builder: OkHttpClient.Builder,
    private val listingTimeoutMs: Long = 90_000,
) {
    constructor(context: Context) : this(
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .cache(Cache(File(context.cacheDir, "http_cache"), 64L * 1024 * 1024))
    )

    private val limiter = RateLimitInterceptor()
    private val client = builder
        .cookieJar(GuestCookies())
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    // 诚实标识自己（AO3 要求爬虫声明身份），其余头补齐成常规浏览器形态，
                    // 避免被边缘节点按异常指纹降级/挂起
                    .header("User-Agent", "AO3Application/0.1 (personal reading app; Android)")
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                    .build()
            )
        }
        .addNetworkInterceptor(limiter)
        .build()

    // 与正文共享连接、游客会话和限速器。动态搜索有时要等一分钟以上才收到响应头。
    private val listingClient = client.newBuilder()
        .readTimeout(listingTimeoutMs, TimeUnit.MILLISECONDS)
        .build()

    // 列表只请求一轮，排队、连接和读取共用同一时限。取消协程会同时取消 OkHttp Call。
    suspend fun getListingHtml(url: String): String {
        val request = Request.Builder().url(url).build()
        return try {
            withTimeoutOrNull(listingTimeoutMs) { fetchHtml(request, listingClient) }
                ?: throw NetworkFailure("AO3 列表加载超时", "列表请求超过 ${listingTimeoutMs / 1000} 秒，未能确认是否需要验证。")
        } catch (e: SocketTimeoutException) {
            throw e.connectionFailure()
        }
    }

    // 大篇幅正文仍允许一次自动重试。
    suspend fun getHtml(url: String): String {
        val request = Request.Builder().url(url).build()
        var retried = false
        while (true) {
            try {
                return fetchHtml(request)
            } catch (e: HttpFailure) {
                if (retried || e.code !in 500..599) throw e
            } catch (e: SocketTimeoutException) {
                if (retried) throw e.connectionFailure()
            }
            retried = true
            delay(3_000)
        }
    }

    private class HttpFailure(val code: Int, message: String) :
        NetworkFailure(message, "HTTP $code · 未检测到 Cloudflare 验证页标记。")

    private suspend fun fetchHtml(request: Request, http: OkHttpClient = client): String {
        limiter.checkCooldown()
        return try {
            enqueue(http, request)
        } catch (e: IOException) {
            if (e is NetworkIssue || e is SocketTimeoutException) throw e
            throw e.connectionFailure()
        }
    }

    private suspend fun enqueue(http: OkHttpClient, request: Request): String = suspendCancellableCoroutine { pending ->
        val call = http.newCall(request)
        pending.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = pending.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                pending.resumeWith(runCatching {
                    response.use {
                        // 也检查缓存和应用拦截器返回的响应。
                        it.checkChallenge()
                        if (it.code == 429 || it.code == 503 || it.code == 200) {
                            // 此时 OkHttp 已解压响应。只读取短前缀，不记录网页内容。
                            val prefix = it.peekBody(256).string().trimStart()
                            if (prefix.startsWith("The bot servers are currently overloaded", ignoreCase = true)) {
                                throw limiter.botOverload(it.code)
                            }
                        }
                        if (!it.isSuccessful) {
                            limiter.checkCooldown()
                            throw HttpFailure(it.code, friendlyHttpError(it))
                        }
                        it.body?.string() ?: throw IOException("响应为空")
                    }
                })
            }
        })
    }

    private companion object {
        fun friendlyHttpError(response: Response): String = when (response.code) {
            400 -> "AO3 拒绝了这次请求，请稍后重试"
            403 -> "AO3 拒绝访问，请用浏览器打开"
            429 -> "AO3 限流中，请稍后重试"
            // Cloudflare 专属码：边缘节点到 AO3 源站的连接/SSL 握手失败，
            // 客户端无能为力，只能等源站恢复
            in 520..526 -> "AO3 服务器连接异常（Cloudflare ${response.code}），请稍后重试"
            503 -> "AO3 服务器繁忙，请稍后重试"
            in 500..599 -> "AO3 服务器异常（HTTP ${response.code}），请稍后重试"
            else -> "HTTP ${response.code}"
        }
    }
}

internal interface NetworkIssue {
    val diagnostic: String
}

internal open class NetworkFailure(
    message: String,
    override val diagnostic: String,
    cause: IOException? = null,
) : IOException(message, cause), NetworkIssue

private fun IOException.connectionFailure(): NetworkFailure {
    val message = when (this) {
        is UnknownHostException -> "无法解析 AO3 域名，请检查网络或 DNS 设置"
        is ConnectException -> "无法连接 AO3，请检查网络或代理设置"
        is SocketTimeoutException -> "AO3 连接或读取超时，请稍后重试"
        is SSLException -> "无法与 AO3 建立安全连接，请检查系统时间和网络"
        else -> "AO3 网络连接中断，请稍后重试"
    }
    return NetworkFailure(message, "${javaClass.simpleName} · 未能确认是否需要 Cloudflare 验证。", this)
}

// ProtocolException 会让 OkHttp 停止自动重试。验证应交给用户在浏览器中完成。
internal class CloudflareChallenge(code: Int) : ProtocolException("需要 Cloudflare 验证"), NetworkIssue {
    override val diagnostic = "HTTP $code · 检测到验证页响应头 cf-mitigated: challenge"
}

private fun Response.checkChallenge() {
    if (header("cf-mitigated").equals("challenge", ignoreCase = true)) {
        close()
        throw CloudflareChallenge(code)
    }
}

// 仅保留本进程的 AO3 游客会话，不读取系统浏览器的 Cookie。
internal class GuestCookies : CookieJar {
    private val origin = AO3_BASE.toHttpUrl()
    private val cookies = mutableListOf<Cookie>()
    private val preference = Cookie.Builder().hostOnlyDomain(origin.host).secure()
        .name("view_adult").value("true").build()

    private fun accepts(url: HttpUrl) = url.isHttps && url.host == origin.host && url.port == origin.port

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!accepts(url)) return
        for (cookie in cookies) {
            if (cookie.name == preference.name) continue
            this.cookies.removeAll { it.name == cookie.name && it.path == cookie.path && it.domain == cookie.domain }
            if (cookie.expiresAt > System.currentTimeMillis()) this.cookies.add(cookie)
        }
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (!accepts(url)) return emptyList()
        cookies.removeAll { it.expiresAt <= System.currentTimeMillis() }
        return cookies.filter { it.matches(url) }.sortedByDescending { it.path.length } + preference
    }
}

internal class CooldownException(private val untilMs: Long, code: Int, source: String, val botOverload: Boolean = false) :
    NetworkFailure(
        when {
            botOverload -> "AO3 将请求判为自动访问，相关服务器已过载"
            code == 429 -> "请求受到限流"
            else -> "AO3 服务器繁忙"
        },
        "HTTP $code · $source",
    ) {
    val remainingSeconds: Long
        get() = (untilMs - monotonicMs() + 999).coerceAtLeast(0) / 1000
    override val message get() = "${super.message}，请 ${remainingSeconds} 秒后重试"
}

private fun monotonicMs() = System.nanoTime() / 1_000_000

internal fun retryDelayMs(response: Response, nowMs: Long = System.currentTimeMillis()): Long? {
    val value = response.header("Retry-After")?.trim() ?: return null
    value.toLongOrNull()?.takeIf { it > 0 }?.let { return TimeUnit.SECONDS.toMillis(it) }
    val date = response.headers.getDate("Retry-After") ?: return null
    return (date.time - nowMs).takeIf { it > 0 }
}

private class RateLimitInterceptor : Interceptor {
    private var lastAt: Long? = null
    private var untilMs = Long.MIN_VALUE
    private var cooldownCode = 0
    private var source = ""
    private var fallbackSeconds = 10L
    private var overloaded = false

    @Synchronized
    fun botOverload(code: Int): CooldownException {
        if (monotonicMs() >= untilMs) {
            untilMs = monotonicMs() + 10_000
            cooldownCode = code
            source = "App 暂停 10 秒。"
        }
        overloaded = true
        return CooldownException(untilMs, code, source, true)
    }

    @Synchronized
    fun checkCooldown() {
        if (monotonicMs() < untilMs) throw CooldownException(untilMs, cooldownCode, source, overloaded)
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        // 限速等待不能持有冷却状态的锁，其他请求可能在等待期间返回 429。
        synchronized(pacingLock) {
            lastAt?.let {
                val waitMs = 1000 - (monotonicMs() - it)
                if (waitMs > 0) Thread.sleep(waitMs)
            }
            if (chain.call().isCanceled()) throw IOException("请求已取消")
            checkCooldown()
            lastAt = monotonicMs()
        }
        return chain.proceed(chain.request()).also { response ->
            // 在缓存、自动重试及普通限流判断前截住验证页，包括 200、429 和 503。
            response.checkChallenge()
            synchronized(this) {
                if (response.isSuccessful) fallbackSeconds = 10L
                if (response.code != 429 && response.code != 503) return@also
                val specified = retryDelayMs(response)
                if (specified == null && response.code != 429) return@also
                val delay = specified ?: (fallbackSeconds * 1000)
                val deadline = monotonicMs() + delay.coerceAtMost(Long.MAX_VALUE / 2)
                if (deadline > untilMs) {
                    untilMs = deadline
                    cooldownCode = response.code
                    overloaded = false
                    source = if (specified != null) {
                        "服务器通过 Retry-After 指定等待 ${(delay - 1) / 1000 + 1} 秒。"
                    } else {
                        "服务器未提供有效的 Retry-After，App 暂停 $fallbackSeconds 秒。"
                    }
                    if (specified == null) fallbackSeconds = minOf(60L, fallbackSeconds * 2)
                }
            }
        }
    }

    private val pacingLock = Any()
}
