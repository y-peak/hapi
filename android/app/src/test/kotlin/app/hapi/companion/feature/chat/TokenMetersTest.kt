package app.hapi.companion.feature.chat

import android.app.Application
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.ui.theme.HapiTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w378dp-h820dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TokenMetersTest {
    @get:Rule val compose = createComposeRule()

    private fun data(now: Long) = """{"ok":true,"fetched":$now,"windows":[
        {"minutes":300,"remaining":84,"reset":${now + 1000}},
        {"minutes":10080,"remaining":12,"reset":${now + 2000}}]}"""

    @Test fun handlesMultipleWindowsAndExpiry() {
        val limits = quotaWindows(data(1000), 1000)
        assertEquals("每周额度", limits.first().label)
        assertEquals("5 小时额度", limits.last().label)
        assertTrue(quotaWindows(data(1000), 1200).isEmpty())
        assertTrue(quotaWindows("""{"ok":true,"fetched":99,"windows":[{"remaining":56,"reset":97}]}""", 100).isEmpty())
    }

    @Test fun showsRemainingNotTotalAndSeparateQuota() {
        val usage = ContextUsage.indicator(226315.0, 258400.0)
        compose.setContent {
            HapiTheme { TokenMeters(usage, { data(System.currentTimeMillis() / 1000) }, true) }
        }
        compose.onNodeWithText("32k").assertIsDisplayed()
        compose.onNodeWithText("12%").assertIsDisplayed().performClick()
        compose.onNodeWithText("每周额度").assertIsDisplayed()
        compose.onNodeWithText("5 小时额度").assertIsDisplayed()
    }

    @Test fun exactTokenReadout() {
        val usage = ContextUsage.indicator(226315.0, 258400.0)
        assertEquals(32085L, usage.freeTokens())
        assertEquals(0L, ContextUsage.indicator(300000.0, 258400.0).freeTokens())
        assertEquals(null, ContextUsage.indicator(120.0, null).freeTokens())
        compose.setContent { HapiTheme { TokenMeters(usage, null, true) } }
        compose.onNodeWithText("32k").performClick()
        compose.onNodeWithText("剩余 32,085 tokens").assertIsDisplayed()
        compose.onNodeWithText("已用 226,315  /  总量 258,400").assertIsDisplayed()
    }

    @Test fun subscriptionIsSeparateFromQuotaReset() {
        fun parse(end: Long, now: Long = 1000) =
            subscriptionPeriod("""{"fetched":1000,"subscriptionUntil":$end}""", now)
        assertEquals(null, subscriptionPeriod(data(1000), 1000))
        assertEquals(null, parse(1000))
        assertEquals(null, parse(5000, 1200))
        assertEquals(1, parse(1001)?.days)
        assertEquals(1, parse(87400)?.days)
        assertEquals(2, parse(87401)?.days)
        val weekly = QuotaWindow(37.0, 10080, 2000)
        assertEquals(weekly, listOf(QuotaWindow(8.0, 300, 2000), weekly).headline())
    }

    @Test fun planCanBeKnownWithoutACutoff() {
        val raw = """{"fetched":1000,"subscriptionPlan":"Plus"}"""
        assertEquals("Plus", subscriptionPlan(raw, 1000))
        assertEquals(null, subscriptionPeriod(raw, 1000))
        assertEquals(null, subscriptionPlan(raw, 1200))
        assertEquals(null, subscriptionPlan(data(1000), 1000))
    }

    @Test fun subscriptionLight() = checkPeriod(false, 17)

    @Config(qualifiers = "zh-rCN-w360dp-h740dp-xhdpi")
    @Test fun subscriptionDark() = checkPeriod(true, 2)

    private fun checkPeriod(dark: Boolean, days: Int) {
        val now = System.currentTimeMillis() / 1000
        val end = now + days * 86400 - 60
        val plan = if (dark) "Plus" else "Pro"
        val raw = """{"ok":true,"fetched":$now,"subscriptionUntil":$end,"subscriptionPlan":"$plan",
            "windows":[{"minutes":10080,"remaining":37,"reset":${now + 3600}}]}"""
        val balance = app.hapi.companion.DeepSeekBalance {
            """{"ok":true,"snapshot":{"fetched":$now,"available":true,
            "balances":{"CNY":{"total":"98.08","paid":"98.08","gift":"0"}}}}"""
        }
        compose.setContent {
            HapiTheme(darkTheme = dark, dynamicColor = false) {
                TokenMeters(ContextUsage.indicator(181400.0, 258400.0), { raw }, true, balance)
            }
        }
        val quota = compose.onNodeWithContentDescription("每周额度剩余 37%，订阅剩余 $days 天")
        compose.onNodeWithText("37%").assertIsDisplayed()
        val before = quota.getUnclippedBoundsInRoot()
        assertTrue(before.right - before.left < 70.dp)
        val context = compose.onNodeWithText("77k")
        val contextBefore = context.getUnclippedBoundsInRoot()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/meter-quota-$days.png")
        compose.mainClock.advanceTimeBy(5200)
        compose.onNodeWithText("${days}天").assertIsDisplayed()
        assertEquals(before, quota.getUnclippedBoundsInRoot())
        assertEquals(contextBefore, context.getUnclippedBoundsInRoot())
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/meter-days-$days.png")
        quota.performClick()
        compose.onNodeWithText("ChatGPT $plan").assertIsDisplayed()
        compose.onNodeWithText("本期截至 " + SubscriptionPeriod(end, days).date).assertIsDisplayed()
        compose.onNodeWithText("每周额度").assertIsDisplayed()
        compose.onNodeWithText("DeepSeek 余额").assertIsDisplayed()
        compose.onNodeWithText("ChatGPT $plan").onAncestors().onLast()
            .captureRoboImage("build/outputs/roborazzi/subscription-$days.png")
    }
}
