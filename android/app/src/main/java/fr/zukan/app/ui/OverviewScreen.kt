package fr.zukan.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import fr.zukan.app.R
import fr.zukan.app.data.ItemOut
import fr.zukan.app.data.MoversOut
import fr.zukan.app.data.TransactionOut
import fr.zukan.app.data.ValueHistoryOut
import fr.zukan.app.data.ValueOut
import fr.zukan.app.data.ValuePointOut
import fr.zukan.app.data.runCatchingCancellable
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate

// Overview (the web's dashboard): value, its change over 30 days, cards with a price, the
// most valuable cards, value over time, price movers, games and recent changes with Undo.

/** Days before the first known value carry no information. */
fun knownPoints(points: List<ValuePointOut>): List<ValuePointOut> {
    val first = points.indexOfFirst { (it.value.toBigDecimalOrNull() ?: BigDecimal.ZERO) > BigDecimal.ZERO }
    return if (first < 0) emptyList() else points.drop(first)
}

fun valueSeries(name: String, points: List<ValuePointOut>): List<ChartSeries> =
    listOf(ChartSeries(name, knownPoints(points).mapNotNull { p -> runCatching { LocalDate.parse(p.date) to p.value.toDouble() }.getOrNull() }))

/** Change of the value between the first and last known day, null with fewer than two. */
fun valueChange(points: List<ValuePointOut>): BigDecimal? {
    val known = knownPoints(points)
    if (known.size < 2) return null
    return known.last().value.toBigDecimal() - known.first().value.toBigDecimal()
}

private val RANGES = listOf(30, 90, 365)

@Composable
fun OverviewScreen(env: Env) {
    val api = env.api
    var value by remember { mutableStateOf<ValueOut?>(null) }
    var history by remember { mutableStateOf<ValueHistoryOut?>(null) }
    var month by remember { mutableStateOf<ValueHistoryOut?>(null) }
    var top by remember { mutableStateOf<List<ItemOut>?>(null) }
    var transactions by remember { mutableStateOf<List<TransactionOut>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var days by rememberSaveable { mutableIntStateOf(90) }
    var game by rememberSaveable { mutableStateOf<String?>(null) }
    val message = errorText()
    val scope = rememberCoroutineScope()
    val undoneText = stringResource(R.string.change_undone)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reload++ }
    LaunchedEffect(api, reload, env.stockVersion) {
        if (api == null) return@LaunchedEffect
        runCatchingCancellable {
            value = api.collectionValue()
            month = api.valueHistory(days = 30)
            top = api.collection(sort = "price_desc", pageSize = 6).items.filter { it.unitPrice != null }
            transactions = api.transactions(15)
        }.onSuccess { error = null }.onFailure { error = message(it) }
    }
    LaunchedEffect(api, reload, env.stockVersion, days, game) {
        if (api == null) return@LaunchedEffect
        runCatchingCancellable { api.valueHistory(game, days) }.onSuccess { history = it }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { ScreenHeader(stringResource(R.string.overview_title), stringResource(R.string.overview_subtitle)) }
        error?.let { e -> item { ErrorCard(e) { reload++ } } }
        val v = value
        if (v == null && error == null) item { Loading() }
        if (v != null && v.quantity == 0 && transactions?.isEmpty() == true) {
            item { MessageCard(stringResource(R.string.overview_empty), null) }
        } else if (v != null) {
            item {
                Panel(stringResource(R.string.collection_value) + " · " + v.currency) {
                    Text(money(v.total, v.currency), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                    val change = month?.takeIf { it.currency == v.currency }?.let { valueChange(it.points) }
                    if (change != null && change.signum() != 0) {
                        val up = change.signum() > 0
                        Text(
                            stringResource(R.string.over_30_days, (if (up) "↑ +" else "↓ ") + money(change.toPlainString(), v.currency)),
                            color = if (up) RISE else MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    v.totals.filter { it.currency != v.currency }.forEach {
                        Text(stringResource(R.string.other_currency, money(it.total, it.currency)), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val priced = v.games.sumOf { it.priced }
                    val unpriced = v.games.sumOf { it.unpriced }
                    Panel(stringResource(R.string.cards_in_collection), Modifier.weight(1f)) {
                        Text("${v.quantity}", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    }
                    Panel(stringResource(R.string.cards_with_price), Modifier.weight(1f)) {
                        Text(
                            if (priced + unpriced > 0) "${priced * 100 / (priced + unpriced)} %" else "—",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            if (unpriced > 0) pluralStringResource(R.plurals.without_price_count, unpriced, unpriced) else stringResource(R.string.every_card_priced),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item {
                Panel(stringResource(R.string.most_valuable)) {
                    val items = top
                    when {
                        items == null -> Loading()
                        items.isEmpty() -> Muted(stringResource(R.string.no_priced_cards))
                        else -> Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items.forEach { item ->
                                Column(
                                    Modifier.width(96.dp).clickable(role = Role.Button) { env.openCard(item.cardId, item.printingId) },
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    CardPicture(thumbLink(item.image), env.imageUrl, env.imageLoader, Modifier.fillMaxWidth(), landscape = item.orientation == "landscape", contentDescription = item.name)
                                    Text(shownName(item.name, item.translation), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 2)
                                    Text(
                                        if (item.quantity > 1) stringResource(R.string.unit_times, money(item.unitPrice, item.currency), item.quantity) else money(item.unitPrice, item.currency),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            item {
                Panel(stringResource(R.string.value_over_time), subtitle = stringResource(R.string.value_over_time_help)) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillChip(stringResource(R.string.all_games), game == null, { game = null })
                        v.games.forEach { g -> PillChip(env.gameName(g.gameId), game == g.gameId, { game = g.gameId }) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RANGES.forEach { r -> PillChip(stringResource(R.string.days_short, r), days == r, { days = r }) }
                    }
                    val h = history
                    val series = h?.let { valueSeries(stringResource(R.string.value), it.points) }
                    when {
                        series == null -> Loading()
                        series.all { it.points.isEmpty() } -> Muted(stringResource(R.string.no_history_back))
                        else -> LineChart(series, h.currency, description = stringResource(R.string.value_over_time))
                    }
                }
            }
            item { MoversPanel(env) }
            item {
                Panel(stringResource(R.string.your_games)) {
                    v.games.forEach { g ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(env.gameName(g.gameId), style = MaterialTheme.typography.titleSmall)
                                Text(
                                    listOfNotNull(
                                        pluralStringResource(R.plurals.cards_count, g.quantity, g.quantity),
                                        pluralStringResource(R.plurals.without_price_count, g.unpriced, g.unpriced).takeIf { g.unpriced > 0 },
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(money(g.total, g.currency), style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
            }
            item {
                Panel(stringResource(R.string.recent_changes)) {
                    val list = transactions
                    when {
                        list == null -> Loading()
                        list.isEmpty() -> Muted(stringResource(R.string.nothing_yet))
                        else -> list.forEach { tr ->
                            TransactionRow(env, tr) {
                                // Struck out at once; put back if the server refuses.
                                transactions = transactions?.map { if (it.id == tr.id) it.copy(undone = true) else it }
                                scope.launch {
                                    runCatchingCancellable { api!!.undo(tr.id) }
                                        .onSuccess {
                                            env.onStockChanged()
                                            env.snackbar.showSnackbar(undoneText)
                                        }
                                        .onFailure {
                                            transactions = transactions?.map { t -> if (t.id == tr.id) t.copy(undone = false) else t }
                                            error = message(it)
                                        }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Green of a rising value (the theme's error red is the falling one). */
val RISE = Color(0xFF2E8B57)

@Composable
private fun TransactionRow(env: Env, tr: TransactionOut, onUndo: () -> Unit) {
    val done = if (tr.undone) TextDecoration.LineThrough else null
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            (if (tr.delta > 0) "+" else "") + tr.delta,
            style = MaterialTheme.typography.titleSmall,
            color = if (tr.delta > 0) RISE else MaterialTheme.colorScheme.error,
            modifier = Modifier.width(36.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(shownName(tr.name, tr.translation), style = MaterialTheme.typography.bodyMedium, textDecoration = done)
            Text(
                listOf(tr.setCode, tr.condition, languageName(tr.language), tr.createdAt.take(10)).filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (tr.undone) {
            Text(stringResource(R.string.undone), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            TextButton(onClick = onUndo) { Text(stringResource(R.string.undo)) }
        }
    }
}

/** Owned cards whose price moved most over 24 h / 7 d / 30 d, by value of the copies held. */
@Composable
fun MoversPanel(env: Env) {
    var period by rememberSaveable { mutableStateOf("d7") }
    var movers by remember { mutableStateOf<MoversOut?>(null) }
    LaunchedEffect(env.api, period, env.stockVersion) {
        movers = null
        runCatchingCancellable { env.api?.movers(period, 5) }.onSuccess { movers = it }
    }
    Panel(stringResource(R.string.price_movers)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("d1" to R.string.period_24h, "d7" to R.string.period_7d, "d30" to R.string.period_30d).forEach { (p, label) ->
                PillChip(stringResource(label), period == p, { period = p })
            }
        }
        val m = movers
        if (m == null) {
            Loading()
        } else {
            MoverList(env, stringResource(R.string.rising), m.risers, up = true)
            MoverList(env, stringResource(R.string.falling), m.fallers, up = false)
        }
    }
}

@Composable
private fun MoverList(env: Env, title: String, movers: List<fr.zukan.app.data.MoverOut>, up: Boolean) {
    Text((if (up) "↑ " else "↓ ") + title, style = MaterialTheme.typography.titleSmall, color = if (up) RISE else MaterialTheme.colorScheme.error)
    if (movers.isEmpty()) Muted(stringResource(R.string.no_change))
    movers.forEach { (item, change) -> ItemLine(env, item, (if ((change.toBigDecimalOrNull() ?: BigDecimal.ZERO).signum() > 0) "+" else "") + money(change, item.currency)) }
}

/** A collection item on one line (opens its card): name, set, copies and an amount. */
@Composable
fun ItemLine(env: Env, item: ItemOut, amount: String, detail: String? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { env.openCard(item.cardId, item.printingId) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(shownName(item.name, item.translation), style = MaterialTheme.typography.bodyMedium)
            Text(
                detail ?: listOfNotNull(item.set?.code, item.collectorNumber, "× ${item.quantity}".takeIf { item.quantity > 1 }).joinToString(" "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(amount, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** Bordered 20 dp panel with a title (the web's panels). */
@Composable
fun Panel(title: String, modifier: Modifier = Modifier, subtitle: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = CardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.semantics { heading() })
            subtitle?.let { Muted(it) }
            content()
        }
    }
}

@Composable
fun Muted(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
