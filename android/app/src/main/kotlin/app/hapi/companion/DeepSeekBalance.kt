package app.hapi.companion

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.hapi.companion.ui.components.ActionGlyph
import app.hapi.companion.ui.components.ActionIcon
import app.hapi.companion.ui.components.PeakLandscape
import app.hapi.companion.ui.theme.TintTile
import app.hapi.companion.ui.theme.Wash
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal data class Wallet(val currency: String, val total: BigDecimal, val paid: BigDecimal, val gift: BigDecimal) {
    fun amount(value: BigDecimal = total): String {
        val symbol = if (currency == "CNY") "¥" else "US$"
        val display = value.setScale(2, RoundingMode.DOWN)
        return symbol + (if (display.signum() == 0 && value.signum() != 0) value.stripTrailingZeros() else display).toPlainString()
    }
}

internal data class AccountBalance(val wallets: List<Wallet>, val available: Boolean, val fetched: Long) {
    val low get() = available && wallets.size == 1 && wallets.first().currency == "CNY" &&
        wallets.first().total < BigDecimal("5")
    val label get() = when {
        !available -> "余额不足"
        low -> "余额偏低"
        else -> "可用"
    }
    fun updated() = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(fetched * 1000))
}

internal fun parseBalance(snapshot: JSONObject): AccountBalance {
    val accounts = snapshot.getJSONObject("balances")
    val wallets = listOf("CNY", "USD").filter { accounts.has(it) }.map { currency ->
        val item = accounts.getJSONObject(currency)
        Wallet(currency, item.getString("total").toBigDecimal(), item.getString("paid").toBigDecimal(),
            item.getString("gift").toBigDecimal())
    }
    require(wallets.isNotEmpty() && wallets.size == accounts.length())
    return AccountBalance(wallets, snapshot.getBoolean("available"), snapshot.getLong("fetched"))
}

/** Scoped to the active Hub. Never persist an account balance in Android preferences. */
class DeepSeekBalance(private val fetch: suspend (Boolean) -> String) {
    private val gate = Mutex()
    internal var last by mutableStateOf<AccountBalance?>(null)
        private set
    internal var failed by mutableStateOf(false)
        private set
    internal var loading by mutableStateOf(false)
        private set

    internal suspend fun load(refresh: Boolean) = gate.withLock {
        loading = true
        try {
            val body = JSONObject(fetch(refresh))
            val snapshot = body.optJSONObject("snapshot")?.let(::parseBalance)
            if (snapshot != null) last = snapshot
            failed = !body.getBoolean("ok") || snapshot == null
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BalanceRow(balance: DeepSeekBalance) {
    var details by remember(balance) { mutableStateOf(false) }
    var refresh by remember(balance) { mutableIntStateOf(0) }
    LaunchedEffect(balance, refresh) { balance.load(refresh > 0) }
    val colors = MaterialTheme.colorScheme
    val account = balance.last
    val unavailable = balance.failed || account == null
    val tint = when {
        unavailable -> colors.onSurfaceVariant
        !account.available -> colors.error
        account.low -> if (colors.surface.luminance() < .4f) Color(0xFFFFC374) else Color(0xFF995000)
        else -> colors.onSurface
    }
    val hint = when {
        balance.loading -> "正在查询…"
        unavailable -> "查询失败"
        account.low || !account.available -> account.label
        else -> "记忆整理 · 账户共享"
    }
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { details = true }
        .padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TintTile(Wash.Sky, Modifier.size(38.dp)) { ActionIcon(ActionGlyph.Wallet, Modifier.size(24.dp)) }
        Column(Modifier.weight(1f)) {
            Text("DeepSeek 余额", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(hint, style = MaterialTheme.typography.bodySmall,
                color = if (!unavailable && (account.low || !account.available)) tint else colors.onSurfaceVariant)
        }
        Column(horizontalAlignment = Alignment.End) {
            if (unavailable) Text(if (balance.loading) "…" else "暂未获取", color = tint, style = MaterialTheme.typography.bodySmall)
            else account.wallets.forEach { Text(it.amount(), color = tint, fontWeight = FontWeight.SemiBold) }
        }
    }
    if (!details) return
    ModalBottomSheet(onDismissRequest = { details = false }, containerColor = colors.surfaceContainerLow,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)
            .navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("DeepSeek 余额", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text("记忆整理 · DeepSeek Flash", style = MaterialTheme.typography.bodySmall)
            if (balance.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (balance.failed) Text(if (account == null) "暂时无法获取余额，请稍后重试。"
                else "查询失败，以下为 ${account.updated()} 的余额。", color = colors.onSurfaceVariant)
            account?.wallets?.forEach { wallet ->
                Surface(shape = RoundedCornerShape(22.dp), color = colors.surface) {
                    Column {
                        Box(Modifier.fillMaxWidth().heightIn(min = 120.dp)) {
                            PeakLandscape(Modifier.matchParentSize())
                            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                                0f to colors.surface, .42f to colors.surface.copy(alpha = .94f),
                                1f to colors.surface.copy(alpha = .05f))))
                            Column(Modifier.padding(16.dp)) {
                                Text(if (unavailable) "上次查询余额" else "账户可用余额", style = MaterialTheme.typography.labelMedium)
                                Text(wallet.amount(), color = tint, style = MaterialTheme.typography.headlineLarge,
                                    fontWeight = FontWeight.Bold)
                                if (!unavailable) Text(account.label, color = tint, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(16.dp)) {
                            listOf("充值余额" to wallet.paid, "可用赠金" to wallet.gift).forEach { (title, value) ->
                                Column(Modifier.weight(1f)) {
                                    Text(title, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                    Text(wallet.amount(value), fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
            if (!unavailable && !account.available) Text("DeepSeek 暂无可用余额，本地记忆检索仍可用。", color = tint)
            else if (!unavailable && account.low) Text("低于提醒值 ¥5，仍可调用。", color = tint)
            Text("Flash 错峰整理记忆，检索在 Mac 本地完成。余额由整个 DeepSeek API 账户共享，其他应用的调用也会影响余额。",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (unavailable) "" else "${account.updated()} 更新", modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                TextButton(onClick = { refresh++ }, enabled = !balance.loading) {
                    ActionIcon(ActionGlyph.Reopen, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (balance.failed) "重试" else "刷新余额")
                }
            }
        }
    }
}
