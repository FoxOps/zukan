package fr.zukan.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import fr.zukan.app.R
import fr.zukan.app.data.ChangeOut
import fr.zukan.app.data.FinanceOut
import fr.zukan.app.data.ShareOut
import fr.zukan.app.data.ValuePointOut
import fr.zukan.app.data.runCatchingCancellable
import java.time.LocalDate

/** Points of the last [days] days of a history (its own window: the last day and before). */
fun lastDays(points: List<ValuePointOut>, days: Int): List<ValuePointOut> {
    val last = points.lastOrNull()?.let { runCatching { LocalDate.parse(it.date) }.getOrNull() } ?: return points
    val from = last.minusDays((days - 1).toLong()).toString()
    return points.filter { it.date >= from }
}

/** "+12 %" of a change against its past value; empty without a past value. */
fun percentChange(past: Double, now: Double): String =
    if (past > 0) "%+.0f %%".format((now - past) / past * 100) else ""

/** What the cards are worth, where the value sits and how it moves (the web's Finance). */
@Composable
fun FinanceScreen(env: Env) {
    val api = env.api
    var report by remember { mutableStateOf<FinanceOut?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var game by rememberSaveable { mutableStateOf<String?>(null) }
    var days by rememberSaveable { mutableIntStateOf(365) }
    val message = errorText()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reload++ }
    LaunchedEffect(api, reload, game, env.stockVersion) {
        if (api == null) return@LaunchedEffect
        runCatchingCancellable { api.finance(game) }
            .onSuccess { report = it; error = null }
            .onFailure { error = message(it) }
    }
    val condition = { code: String -> CONDITION_NAMES[code] ?: code }
    // Rankings open as pages of their own (refs 13–15); Back closes them first.
    var page by rememberSaveable { mutableStateOf<FinancePage?>(null) }
    var dimension by rememberSaveable { mutableStateOf(Dimension.GAME) }
    var pickDimension by remember { mutableStateOf(false) }
    BackHandler(enabled = page != null) { page = null }
    val r0 = report
    if (page != null && r0 != null) {
        RankingPage(env, page!!, r0) { page = null }
        return
    }
    // Per game, the "by game" split has nothing to split.
    val shownDimension = if (game != null && dimension == Dimension.GAME) Dimension.SET else dimension
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { ScreenHeader(stringResource(R.string.nav_finance), stringResource(R.string.finance_subtitle)) }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillChip(stringResource(R.string.all_games), game == null, { game = null })
                env.catalog.forEach { g -> PillChip(g.name, game == g.id, { game = g.id }) }
            }
        }
        error?.let { e -> item { ErrorCard(e) { reload++ } } }
        val r = report
        if (r == null && error == null) item { Loading() }
        if (r != null && r.quantity == 0) item { MessageCard(stringResource(R.string.nothing_yet), null) }
        if (r != null && r.quantity > 0) {
            item {
                Panel((game?.let { stringResource(R.string.game_value, env.gameName(it)) } ?: stringResource(R.string.collection_value)) + " · " + r.currency) {
                    Text(money(r.value, r.currency), style = MaterialTheme.typography.displaySmall)
                    Muted(stringResource(R.string.cards_and_versions, r.quantity, r.printings))
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Panel(stringResource(R.string.average_card), Modifier.weight(1f)) {
                        Text(money(r.average, r.currency), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Muted(stringResource(R.string.median_value, money(r.median, r.currency)))
                    }
                    Panel(stringResource(R.string.priced_cards), Modifier.weight(1f)) {
                        Text(if (r.quantity > 0) "${r.priced * 100 / r.quantity} %" else "—", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Muted(if (r.unpriced > 0) pluralStringResource(R.plurals.without_price_count, r.unpriced, r.unpriced) else stringResource(R.string.all_priced))
                    }
                }
            }
            if (r.otherCurrencies.isNotEmpty()) {
                item { Muted(stringResource(R.string.other_currency_games, r.otherCurrencies.joinToString(", ") { env.gameName(it) })) }
            }
            if (r.changes.isNotEmpty()) {
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        r.changes.forEach { ChangeTile(it, r.currency) }
                    }
                }
            }
            item {
                Panel(stringResource(R.string.value_over_time), subtitle = stringResource(R.string.value_over_time_help)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(30, 90, 365).forEach { d -> PillChip(stringResource(R.string.days_short, d), days == d, { days = d }) }
                    }
                    val series = valueSeries(stringResource(R.string.value), lastDays(r.history, days))
                    if (series.all { it.points.isEmpty() }) Muted(stringResource(R.string.no_history_back))
                    else LineChart(series, r.currency, description = stringResource(R.string.value_over_time))
                }
            }
            // One breakdown at a time, chosen in a picker ("Show: By game ›").
            item { AlbumSectionHeading(stringResource(R.string.album_breakdown)) }
            item {
                Column {
                    AlbumValueRow(stringResource(R.string.album_show), dimensionLabel(shownDimension, r.currency), { pickDimension = true }, inGroup = false, divider = true)
                    val (shares, label) = when (shownDimension) {
                        Dimension.GAME -> r.byGame to { s: ShareOut -> env.gameName(s.key) }
                        Dimension.BAND -> r.byBand to { s: ShareOut -> s.label }
                        Dimension.SET -> r.bySet to { s: ShareOut -> s.label }
                        Dimension.RARITY -> r.byRarity to { s: ShareOut ->
                            // Keys are "<game>:<rarity>": the game named when several are shown.
                            val rest = s.key.substringAfter(':')
                            if (game != null) rest else "${env.gameName(s.key.substringBefore(':'))} · $rest"
                        }
                        Dimension.CONDITION -> r.byCondition to { s: ShareOut -> condition(s.key) }
                        Dimension.LANGUAGE -> r.byLanguage to { s: ShareOut -> languageName(s.key) }
                        Dimension.FINISH -> r.byFinish to { s: ShareOut ->
                            val g = env.game(game) ?: env.games.firstOrNull { gi -> gi.finishes.any { it.code == s.key } }
                            g?.finishes?.firstOrNull { it.code == s.key }?.name ?: s.key
                        }
                    }
                    if (shares.isEmpty()) {
                        Muted(stringResource(R.string.nothing_yet))
                    } else {
                        Box(Modifier.padding(top = 12.dp)) {
                            ShareBars(shares.map { s -> Triple(label(s), money(s.value, r.currency) + " · " + pluralStringResource(R.plurals.cards_count, s.quantity, s.quantity), s.value.toDoubleOrNull() ?: 0.0) })
                        }
                    }
                }
            }
            item { AlbumSectionHeading(stringResource(R.string.album_rankings)) }
            item {
                SettingsGroup {
                    SettingsRow(R.drawable.ic_finance, stringResource(R.string.most_expensive), null, { page = FinancePage.TOP }, divider = true)
                    SettingsRow(R.drawable.ic_collection, stringResource(R.string.multiples), null, { page = FinancePage.MULTIPLES }, divider = true)
                    SettingsRow(R.drawable.ic_trending_up, stringResource(R.string.price_movers), null, { page = FinancePage.MOVERS })
                }
            }
        }
    }
    if (pickDimension) {
        ZukanSheet(stringResource(R.string.album_breakdown), onDismiss = { pickDimension = false }) {
            Column {
                Dimension.entries.filter { game == null || it != Dimension.GAME }.forEach { d ->
                    ChoiceRow(dimensionLabel(d, report?.currency ?: ""), d == shownDimension, { dimension = d; pickDimension = false })
                }
            }
        }
    }
}

/** Ways to split the value (one shown at a time). */
private enum class Dimension { GAME, BAND, SET, RARITY, CONDITION, LANGUAGE, FINISH }

/** Ranking pages of Finance. */
private enum class FinancePage { TOP, MULTIPLES, MOVERS }

@Composable
private fun dimensionLabel(d: Dimension, currency: String): String = when (d) {
    Dimension.GAME -> stringResource(R.string.by_game)
    Dimension.BAND -> stringResource(R.string.by_band, currency)
    Dimension.SET -> stringResource(R.string.by_set)
    Dimension.RARITY -> stringResource(R.string.by_rarity)
    Dimension.CONDITION -> stringResource(R.string.by_condition)
    Dimension.LANGUAGE -> stringResource(R.string.by_language)
    Dimension.FINISH -> stringResource(R.string.by_finish)
}

/** Most expensive cards, multiples or price movers on a page of their own. Each line says the
 * unit and the printing; amounts stay in the report's currency. */
@Composable
private fun RankingPage(env: Env, page: FinancePage, r: FinanceOut, onBack: () -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { BackRow(stringResource(R.string.nav_finance), onBack) }
        when (page) {
            FinancePage.TOP -> {
                item {
                    ScreenHeader(
                        stringResource(R.string.most_expensive),
                        r.topShare?.let { stringResource(R.string.most_expensive_help, r.top.size, "${(it * 100).toInt()} %") },
                        mascot = false,
                    )
                }
                item {
                    if (r.top.isEmpty()) MessageCard(stringResource(R.string.no_priced_cards), null, icon = R.drawable.ic_finance)
                    else Panel(stringResource(R.string.most_expensive)) {
                        r.top.forEach { t ->
                            ItemLine(
                                env,
                                t.item,
                                money(t.value, r.currency),
                                detail = listOfNotNull(t.item.set?.code, t.item.collectorNumber).joinToString(" ") + " · " +
                                    stringResource(R.string.unit_times, money(t.unit, r.currency), t.item.quantity),
                            )
                        }
                    }
                }
            }
            FinancePage.MULTIPLES -> {
                item { ScreenHeader(stringResource(R.string.multiples), stringResource(R.string.multiples_help), mascot = false) }
                item {
                    if (r.stacks.isEmpty()) MessageCard(stringResource(R.string.nothing_yet), null, icon = R.drawable.ic_collection)
                    else Panel(stringResource(R.string.multiples)) {
                        r.stacks.forEach { s ->
                            ItemLine(env, s.item, money(s.value, r.currency), detail = listOfNotNull(s.item.set?.code, s.item.collectorNumber, "× ${s.copies}").joinToString(" "))
                        }
                    }
                }
            }
            FinancePage.MOVERS -> {
                item { ScreenHeader(stringResource(R.string.price_movers), null, mascot = false) }
                item { MoversPanel(env) }
            }
        }
    }
}

@Composable
private fun ChangeTile(change: ChangeOut, currency: String) {
    Surface(shape = CardShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(pluralStringResource(R.plurals.change_days, change.days, change.days), style = MaterialTheme.typography.labelLarge)
            val past = change.past?.toDoubleOrNull()
            val now = change.now.toDoubleOrNull() ?: 0.0
            if (past == null) {
                Muted(stringResource(R.string.no_history_back))
            } else {
                val diff = now - past
                Text(
                    (if (diff > 0) "+" else "") + money(diff.toBigDecimal().toPlainString(), currency),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (diff > 0) RISE else if (diff < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                Muted(listOf(percentChange(past, now), stringResource(R.string.change_from, money(change.past, currency))).filter { it.isNotEmpty() }.joinToString(" · "))
            }
        }
    }
}

@Composable
private fun Breakdown(title: String, shares: List<ShareOut>, currency: String, label: (ShareOut) -> String) {
    if (shares.isEmpty()) return
    Panel(title) {
        ShareBars(shares.map { s -> Triple(label(s), money(s.value, currency) + " · " + pluralStringResource(R.plurals.cards_count, s.quantity, s.quantity), s.value.toDoubleOrNull() ?: 0.0) })
    }
}
