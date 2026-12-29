package io.github.x45651454.ao3reader

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.x45651454.ao3reader.data.CloudflareChallenge
import io.github.x45651454.ao3reader.ui.WorkErrorActions
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ChallengeScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun verificationOpensOriginalWorkAndDoesNotRetryAutomatically() {
        val opened = mutableListOf<String>()
        val handler = object : UriHandler {
            override fun openUri(uri: String) { opened += uri }
        }
        var retries = 0
        val challenge = CloudflareChallenge(403)
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides handler) {
                WorkErrorActions(challenge, 123L, Modifier) { retries++ }
            }
        }
        compose.onNodeWithText("需要 Cloudflare 验证").assertIsDisplayed()
        compose.onNodeWithText("网络诊断").performScrollTo().performClick()
        compose.onNodeWithText("cf-mitigated: challenge", substring = true).assertIsDisplayed()
        compose.onNodeWithText("关闭").performClick()
        compose.onNodeWithText("前往浏览器验证").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf("https://archiveofourown.org/works/123?view_full_work=true"), opened)
            assertEquals(0, retries)
        }
        compose.onNodeWithText("在 App 内重试").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }
}
