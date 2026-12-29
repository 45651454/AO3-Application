package io.github.x45651454.ao3reader

import com.sun.net.httpserver.HttpServer
import io.github.x45651454.ao3reader.data.Ao3Client
import io.github.x45651454.ao3reader.data.CloudflareChallenge
import io.github.x45651454.ao3reader.data.GuestCookies
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import io.github.x45651454.ao3reader.data.CooldownException
import io.github.x45651454.ao3reader.data.NetworkFailure
import io.github.x45651454.ao3reader.data.retryDelayMs
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class Ao3ClientTest {
    private fun withServer(block: (HttpServer, String) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.start()
        try {
            block(server, "http://127.0.0.1:${server.address.port}/")
        } finally {
            server.stop(0)
        }
    }

    @Test fun challengePrecedesHttpErrorsAndSuccessWithoutRetry() = withServer { server, url ->
        val calls = AtomicInteger()
        server.createContext("/") {
            calls.incrementAndGet()
            it.responseHeaders.add("CF-Mitigated", "challenge")
            it.responseHeaders.add("Retry-After", "30")
            it.sendResponseHeaders(it.requestURI.path.drop(1).toInt(), -1)
            it.close()
        }
        for (status in listOf(200, 403, 429, 503)) {
            val client = Ao3Client(OkHttpClient.Builder())
            val failure = assertThrows(CloudflareChallenge::class.java) {
                runBlocking {
                    if (status == 503) client.getHtml("$url$status")
                    else client.getListingHtml("$url$status")
                }
            }
            assertTrue(failure.diagnostic.contains("HTTP $status"))
        }
        assertEquals(4, calls.get())
    }

    @Test fun cloudflareServerAloneDoesNotMeanChallenge() = withServer { server, url ->
        server.createContext("/") {
            it.responseHeaders.add("Server", "cloudflare")
            it.sendResponseHeaders(403, -1)
            it.close()
        }
        val failure = assertThrows(NetworkFailure::class.java) {
            runBlocking { Ao3Client(OkHttpClient.Builder()).getListingHtml(url) }
        }
        assertTrue(failure.diagnostic.contains("HTTP 403"))
        assertTrue(failure.diagnostic.contains("未检测到"))
    }

    @Test fun diagnosticsNeverIncludeRawNetworkErrorsOrQueries() {
        val client = Ao3Client(OkHttpClient.Builder().addInterceptor {
            throw UnknownHostException(it.request().url.toString())
        })
        val failure = assertThrows(NetworkFailure::class.java) {
            runBlocking { client.getListingHtml("https://example.org/?q=private") }
        }
        assertTrue(failure.message.orEmpty().contains("DNS"))
        assertFalse(failure.message.orEmpty().contains("private"))
        assertFalse(failure.diagnostic.contains("private"))
    }

    @Test fun rateLimitBlocksNewSearchesAndWorkRequestsLocally() = withServer { server, url ->
        val calls = AtomicInteger()
        server.createContext("/") {
            calls.incrementAndGet()
            it.responseHeaders.add("Retry-After", "42")
            it.sendResponseHeaders(429, -1)
            it.close()
        }
        val client = Ao3Client(OkHttpClient.Builder())
        val failure = assertThrows(CooldownException::class.java) {
            runBlocking { client.getListingHtml(url) }
        }
        assertTrue(failure.remainingSeconds in 1..42)
        assertThrows(CooldownException::class.java) {
            runBlocking { client.getListingHtml(url + "other") }
        }
        assertThrows(CooldownException::class.java) {
            runBlocking { client.getHtml(url + "work") }
        }
        assertEquals(1, calls.get())
    }

    @Test fun botServerNoticeIsNotAnEmptyListingOrGeneric429() = withServer { server, url ->
        val body = "The bot servers are currently overloaded, please try again later.".toByteArray()
        server.createContext("/") {
            it.sendResponseHeaders(it.requestURI.path.drop(1).toInt(), body.size.toLong())
            it.responseBody.use { out -> out.write(body) }
        }
        for (code in listOf(429, 200, 503)) {
            val client = Ao3Client(OkHttpClient.Builder())
            val error = assertThrows(CooldownException::class.java) {
                runBlocking { client.getListingHtml("$url$code") }
            }
            assertTrue(error.botOverload)
            assertTrue(error.diagnostic.contains("HTTP $code"))
        }
    }

    @Test fun guestCookiesRespectOriginPathAndExpiry() {
        val jar = GuestCookies()
        val url = "https://archiveofourown.org/works/search".toHttpUrl()
        fun save(value: String) = jar.saveFromResponse(url, listOf(Cookie.parse(url, value)!!))
        save("session=a; Path=/works; Secure")
        save("session=b; Path=/works; Secure")
        assertEquals(listOf("b", "true"), jar.loadForRequest(url).map { it.value })
        assertEquals(1, jar.loadForRequest(url.resolve("/tags")!!).size)
        assertTrue(jar.loadForRequest("https://example.org/works".toHttpUrl()).isEmpty())
        save("session=; Path=/works; Max-Age=0")
        assertEquals(listOf("view_adult"), jar.loadForRequest(url).map { it.name })
    }

    @Test fun missingRetryAfterUsesShortLocalBackoffFor429() = withServer { server, url ->
        server.createContext("/") {
            it.sendResponseHeaders(429, -1)
            it.close()
        }
        val client = Ao3Client(OkHttpClient.Builder())
        val failure = assertThrows(CooldownException::class.java) {
            runBlocking { client.getListingHtml(url) }
        }
        assertTrue(failure.remainingSeconds in 8..10)
        assertTrue(failure.diagnostic.contains("App 暂停"))
    }

    @Test fun listingDeadlineEndsStalledRequestWithoutRetry() = withServer { server, url ->
        val calls = AtomicInteger()
        val release = CountDownLatch(1)
        server.createContext("/") {
            calls.incrementAndGet()
            release.await(5, TimeUnit.SECONDS)
            it.close()
        }
        val client = Ao3Client(OkHttpClient.Builder(), listingTimeoutMs = 800)
        try {
            val failure = assertThrows(IOException::class.java) {
                runBlocking { client.getListingHtml(url) }
            }
            assertTrue(failure.message.orEmpty().contains("超时"))
            assertEquals(1, calls.get())
        } finally {
            release.countDown()
        }
    }

    @Test fun retryAfterAcceptsHttpDatesAndIgnoresInvalidValues() {
        val builder = Response.Builder()
            .request(Request.Builder().url("https://example.org").build())
            .protocol(Protocol.HTTP_1_1).code(429).message("Too Many Requests")
        fun delay(value: String) = retryDelayMs(builder.header("Retry-After", value).build(), 1000L)
        assertEquals(9000L, delay("Thu, 01 Jan 1970 00:00:10 GMT"))
        assertNull(delay("invalid"))
        assertNull(delay("-2"))
    }
}
