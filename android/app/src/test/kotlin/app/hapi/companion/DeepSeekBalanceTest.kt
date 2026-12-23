package app.hapi.companion

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.feature.chat.TokenMeters
import app.hapi.companion.ui.theme.HapiTheme
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeepSeekBalanceTest {
    @get:Rule val compose = createComposeRule()
    private val snap = """{"available":true,"fetched":1700000000,"balances":{"CNY":{"total":"3.20","paid":"3.00","gift":"0.20"}}}"""
    private val response = """{"ok":true,"snapshot":$snap}"""

    @Test fun thresholdIsOnlyForCnyAndAvailabilityWins() {
        assertTrue(parseBalance(JSONObject(snap)).low)
        assertFalse(parseBalance(JSONObject(snap.replace("3.20", "5.00"))).low)
        val usd = parseBalance(JSONObject(snap.replace("CNY", "USD")))
        assertFalse(usd.low)
        assertEquals("US\$3.20", usd.wallets.single().amount())
        assertEquals("余额不足", parseBalance(JSONObject(snap.replace("true", "false"))).label)
        assertEquals("¥0.0001", parseBalance(JSONObject(snap.replace("3.20", "0.0001"))).wallets.single().amount())
    }

    @Test fun staleResponseAndNetworkFailureRetainOnlyPreviousBalance() = runBlocking {
        val store = DeepSeekBalance { if (it) error("offline") else """{"ok":false,"snapshot":$snap}""" }
        store.load(false)
        assertTrue(store.failed)
        store.load(true)
        assertTrue(store.failed)
        assertEquals("¥3.20", store.last!!.wallets.single().amount())
        assertFalse(store.loading)
    }

    @Test fun detailsRefreshAndRecovery() {
        val calls = mutableListOf<Boolean>()
        val store = DeepSeekBalance {
            calls += it
            if (calls.size == 2) error("offline")
            response
        }
        compose.setContent { HapiTheme(darkTheme = false) { BalanceRow(store) } }
        compose.onNodeWithText("余额偏低").assertIsDisplayed()
        compose.onNodeWithText("DeepSeek 余额").performClick()
        compose.onNodeWithText("¥0.20").assertIsDisplayed()
        compose.onNodeWithText("刷新余额").performScrollTo().performClick()
        compose.onNodeWithText("查询失败，以下为", substring = true).assertExists()
        compose.onNodeWithText("重试").performScrollTo().performClick()
        compose.waitForIdle()
        assertFalse(store.failed)
        assertEquals(listOf(false,true,true), calls)
    }

    @Test fun darkChatRequestsOnlyWhenQuotaOpened() {
        var calls = 0
        val store = DeepSeekBalance { calls++; response }
        compose.setContent { HapiTheme(darkTheme = true) { TokenMeters(null, null, true, store) } }
        assertEquals(0, calls)
        compose.onNodeWithContentDescription("账号额度", substring = true).performClick()
        compose.onNodeWithText("DeepSeek 余额").performClick()
        compose.onNodeWithText("账户可用余额").assertIsDisplayed()
        assertEquals(1, calls)
    }
}
