package io.github.x45651454.ao3reader

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import io.github.x45651454.ao3reader.data.*
import io.github.x45651454.ao3reader.ui.DetailScreen
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class OfflineDetailTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val work = WorkDetail(
        id = -803012, title = "本地测试", author = "作者", rating = "General Audiences",
        summary = "离线简介", tags = listOf(Tag("星空", "/tags/Star/works", "freeform")),
        stats = mapOf("words" to "1234", "chapters" to "2/2"),
        chapters = listOf(Chapter("一", "<p>正文</p>"), Chapter("二", "<p>第二章</p>")),
    )
    private val db = LibraryDb(context)

    @After fun cleanup() {
        db.removeDownload(work.id)
        db.close()
    }

    @Test fun reopenedDownloadDisplaysDetailsWithoutNetwork() {
        LibraryDb(context).use { it.saveDownload(work) }
        assertEquals(work, db.downloadedWork(work.id))
        val calls = AtomicInteger()
        val client = Ao3Client(OkHttpClient.Builder().addInterceptor {
            calls.incrementAndGet()
            throw IOException("offline")
        })
        val repo = Repo(client, db)
        compose.setContent {
            DetailScreen(repo, false, work.id, {}, {}, {}, { _, _, _, _, _ -> })
        }
        compose.waitUntil(5000) {
            compose.onAllNodes(androidx.compose.ui.test.hasText("离线简介")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("字数 1234", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("离线简介").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("星空").performScrollTo().assertIsDisplayed()
        assertEquals(0, calls.get())
    }

    @Test fun backfillPreservesOldChaptersAndDoesNotRecreateDeletedDownload() {
        val legacy = work.copy(summary = "", tags = emptyList(), stats = emptyMap(), hasMetadata = false)
        db.saveDownload(legacy, 12345)
        assertEquals(legacy, db.downloadedWork(work.id))
        db.backfillMetadata(work.copy(chapters = listOf(Chapter("", "online"))))
        assertEquals(work, db.downloadedWork(work.id))
        assertEquals(12345L, db.downloads().single { it.id == work.id }.savedAt)
        db.removeDownload(work.id)
        db.backfillMetadata(work)
        assertNull(db.downloadedWork(work.id))
    }
}
