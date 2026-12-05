package fr.zukan.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import fr.zukan.app.R
import fr.zukan.app.data.GameOut
import fr.zukan.app.data.PrintingOut
import fr.zukan.app.data.Settings
import java.util.Locale

/** A finish code of [finishes] matching the light's guess ("holo": holo or foil). */
fun guessedFinish(guess: String?, finishes: List<String>): String? = when (guess) {
    "holo" -> listOf("holo", "foil").firstOrNull { it in finishes }
    "reverse" -> "reverse".takeIf { it in finishes }
    else -> null
}

private val LANG_PARAM = Regex("""([?&])lang=[^&]*&?""")

/** A card picture link of the API in [lang]: `lang=` set or replaced. */
fun withImageLanguage(link: String, lang: String): String {
    if (!link.contains("/image")) return link
    val base = link.replace(LANG_PARAM) { it.groupValues[1] }.trimEnd('?', '&')
    return base + (if (base.contains('?')) "&" else "?") + "lang=$lang"
}

fun languageName(code: String): String =
    Locale.forLanguageTag(code).getDisplayName(Locale.getDefault()).ifEmpty { code }

/** Only web pages are opened from links the server sends (no intents, files...). */
fun isWebLink(url: String): Boolean = url.startsWith("https://") || url.startsWith("http://")

/**
 * The identified card: what was read, the card and its price, the copies owned, then
 * the printing, variant and quantity to add or remove.
 */
@Composable
fun ResultPanel(
    state: ScanState,
    games: List<GameOut>,
    settings: Settings,
    // The user's price sources, main one first.
    priceSources: List<String>,
    imageUrl: (String?) -> String?,
    imageLoader: ImageLoader,
    onCandidate: (Int) -> Unit,
    onPrinting: (PrintingOut) -> Unit,
    searchPrintings: suspend (cardId: Int, query: String) -> List<PrintingOut>,
    onAdjust: (finish: String, condition: String, language: String, delta: Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    // Scanner: closing goes back to the camera ("Scan next"); a card opened by hand: "Close".
    scanNext: Boolean = true,
    // The card page's sections under the buttons (text, legality, prices over time…),
    // for the printing and finish chosen.
    extra: (@Composable (PrintingOut, String) -> Unit)? = null,
) {
    val result = state.result ?: return
    val candidate = state.current ?: return
    val printing = candidate.printings.getOrNull(state.printing) ?: return
    val game = games.firstOrNull { it.id == candidate.card.gameId }
    val finishes = printing.finishes.ifEmpty { game?.finishes?.map { it.code } ?: emptyList() }
    // Languages the printing exists in (all of the game's when the catalog does not say, or
    // when the user owns it in one the sources miss: "Other language").
    var allLanguages by remember(printing.id) { mutableStateOf(false) }
    val gameLanguages = game?.languages ?: listOf("en")
    val languages = if (allLanguages) gameLanguages else printing.languages.ifEmpty { gameLanguages }
    val hiddenLanguages = gameLanguages.any { it !in languages }
    // Defaults: the copy opened from the collection, else detected language, else
    // preferred, else English, else the printing's first language (its order says nothing:
    // a French card shown as Portuguese or Russian).
    val defaultLanguage = listOfNotNull(state.language, result.detected.lang, settings.language, "en").firstOrNull { it in languages } ?: languages.first()
    // The copy's finish, else the light's guess (experimental), else the finish of the last
    // copies added, else the first.
    val guessed = guessedFinish(state.finishGuess, finishes)
    val defaultFinish = listOfNotNull(state.finish, guessed, state.lastFinish).firstOrNull { it in finishes } ?: finishes.firstOrNull() ?: ""

    var finish by remember(printing.id) { mutableStateOf(defaultFinish) }
    // The copy opened from the collection, else the scan setting.
    var condition by remember(printing.id) { mutableStateOf(state.condition ?: settings.condition) }
    var language by remember(printing.id) { mutableStateOf(defaultLanguage) }
    var quantity by remember(printing.id) { mutableIntStateOf(1) }
    var pickPrinting by remember { mutableStateOf(false) }
    val finishName = { code: String -> game?.finishes?.firstOrNull { it.code == code }?.name ?: code }
    val uriHandler = LocalUriHandler.current
    // Named as printed in its set ("ビードル (Aspicot)"); servers before 0.6 only name the card.
    val name = printing.name.ifEmpty { candidate.card.name }
    val translation = if (printing.name.isNotEmpty()) printing.translation else candidate.card.translation
    // The finish chips also choose the price shown; card-wide prices need every printing.
    // Servers before 0.7 send every market: only the user's are shown.
    val sources = shownSources(game, priceSources)
    val mainSource = sources.firstOrNull()
    val stats = priceStats(candidate.printings, printing, finish, complete = candidate.printings.size >= candidate.printingCount, mainSource = mainSource)

    var sheet by remember { mutableStateOf<ChoiceSheet?>(null) }
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        DetectedRow(result.detected.name, result.detected.lang, result.detected.setCode, result.detected.collectorNumber)
        if (result.candidates.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                result.candidates.forEachIndexed { index, c ->
                    PillChip(shownName(c.card.name, c.card.translation).text, index == state.candidate, { onCandidate(index) })
                }
            }
        }
        // Identity: picture (flips to the back), game, name as printed, reference and set.
        AlbumSurface {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                CardPicture(
                    // In the language chosen below (the server falls back to another one).
                    printing.image?.let { withImageLanguage(it, language) },
                    imageUrl,
                    imageLoader,
                    Modifier.width(104.dp),
                    back = printing.backImage,
                    landscape = printing.orientation == "landscape",
                    contentDescription = name,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    game?.let { Text(it.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Text(shownName(name, translation), style = MaterialTheme.typography.titleLarge)
                    printing.names[language]?.takeIf { it != name && it != translation }?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(
                        listOfNotNull(listOfNotNull(printing.set.code, printing.collectorNumber).joinToString(" ").ifEmpty { null }, printing.set.name).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        ColorSymbols(game, candidate.card.colors, imageUrl, imageLoader)
                        RarityBadge(game, printing.rarity, printing.rarityCode, imageUrl, imageLoader, lang = printing.set.lang)
                    }
                }
            }
        }
        OwnedSummary(game, printing)
        PricesByFinish(game, printing, sources, finishName)
        printing.links.filter { isWebLink(it.url) && (game == null || it.source in sources) }.takeIf { it.isNotEmpty() }?.let { links ->
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                links.forEach { link -> OutlineAction(link.name, { uriHandler.openUri(link.url) }, icon = R.drawable.ic_open_in_new) }
            }
        }
        PriceStatsGrid(stats, finishName)

        // The copy to add: printing, finish, language and condition, each from a picker.
        SettingsGroup {
            AlbumValueRow(
                stringResource(R.string.album_printing),
                listOfNotNull(printing.set.code, printing.collectorNumber).joinToString(" ").ifEmpty { printing.set.name } +
                    if (candidate.printingCount > 1) " (" + stringResource(R.string.printing_position, state.printing + 1, maxOf(candidate.printingCount, candidate.printings.size)) + ")" else "",
                if (candidate.printings.size > 1) ({ pickPrinting = true }) else null,
                divider = true,
            )
            if (finishes.isNotEmpty()) AlbumValueRow(stringResource(R.string.finish), finishName(finish), { sheet = ChoiceSheet.FINISH }, divider = true)
            AlbumValueRow(
                stringResource(R.string.language), languageName(language),
                if (languages.size > 1 || hiddenLanguages) ({ sheet = ChoiceSheet.LANGUAGE }) else null, divider = true,
            )
            AlbumValueRow(stringResource(R.string.condition), CONDITION_NAMES[condition] ?: condition, { sheet = ChoiceSheet.CONDITION })
        }
        if (guessed != null && finish == guessed && state.finish == null) {
            Text(stringResource(R.string.finish_guessed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.copies), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            QuantityStepper(
                quantity, onMinus = { if (quantity > 1) quantity-- }, onPlus = { if (quantity < 99) quantity++ },
                canDecrease = quantity > 1, canIncrease = quantity < 99,
            )
        }
        // Value of what is about to be added, at the main market's trend for that finish.
        val unit = printing.prices.firstOrNull { it.source == mainSource && it.finish == finish }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.album_add_value), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(
                addedValue(unit?.trend, quantity)?.let { money(it, unit?.currency) } ?: stringResource(R.string.album_unavailable),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        GoldButton(
            stringResource(R.string.add_to_collection),
            { onAdjust(finish, condition, language, quantity) },
            enabled = !state.busy && finish.isNotEmpty(),
            icon = R.drawable.ic_plus,
        )
        // Copies of the variant chosen above: what Remove takes from (never another condition
        // or language of the printing).
        val ownedHere = printing.owned.filter { it.finish == finish && it.condition == condition && it.language == language }.sumOf { it.quantity }
        OutlineAction(
            stringResource(R.string.remove_from_collection),
            { onAdjust(finish, condition, language, -minOf(quantity, ownedHere)) },
            Modifier.fillMaxWidth(),
            icon = R.drawable.ic_minus,
            enabled = !state.busy && ownedHere > 0,
        )
        if (printing.owned.isNotEmpty()) {
            Text(
                stringResource(R.string.owned_variant, ownedHere),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        extra?.invoke(printing, finish)
        TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            if (scanNext) ZIcon(R.drawable.ic_scan, null, Modifier.padding(end = 8.dp))
            Text(stringResource(if (scanNext) R.string.scan_next else R.string.close), style = MaterialTheme.typography.titleMedium)
        }
    }

    if (pickPrinting) {
        PrintingPicker(
            printings = candidate.printings,
            total = candidate.printingCount,
            selectedId = printing.id,
            mainSource = mainSource,
            search = { q -> searchPrintings(candidate.card.id, q) },
            imageUrl = imageUrl,
            imageLoader = imageLoader,
            onPick = { onPrinting(it); pickPrinting = false },
            onDismiss = { pickPrinting = false },
            game = game,
        )
    }
    when (sheet) {
        ChoiceSheet.FINISH -> ZukanSheet(stringResource(R.string.finish), onDismiss = { sheet = null }) {
            Column { finishes.forEach { f -> ChoiceRow(finishName(f), f == finish, { finish = f; sheet = null }) } }
        }
        ChoiceSheet.LANGUAGE -> ZukanSheet(stringResource(R.string.language), onDismiss = { sheet = null }) {
            Column {
                languages.forEach { l -> ChoiceRow(languageName(l), l == language, { language = l; sheet = null }) }
                if (hiddenLanguages) ChoiceRow(stringResource(R.string.other_language), false, { allLanguages = true })
            }
        }
        ChoiceSheet.CONDITION -> ZukanSheet(stringResource(R.string.condition), onDismiss = { sheet = null }) {
            Column {
                CONDITIONS.forEach { c -> ChoiceRow("$c · ${CONDITION_NAMES[c] ?: c}", c == condition, { condition = c; sheet = null }) }
            }
        }
        null -> Unit
    }
}

/** Picker sheets of the copy to add. */
private enum class ChoiceSheet { FINISH, LANGUAGE, CONDITION }

/** Value of [quantity] copies at [unitPrice] ("0.11" × 2 = "0.22"); null when there is no price. */
internal fun addedValue(unitPrice: String?, quantity: Int): String? =
    unitPrice?.toBigDecimalOrNull()?.multiply(java.math.BigDecimal(quantity))?.toPlainString()

/** "Prices by finish": the main market's trend per finish ("from" the lowest offer), the
 * other markets on one line each; a missing price says "Unavailable". */
@Composable
private fun PricesByFinish(game: GameOut?, printing: PrintingOut, sources: List<String>, finishName: (String) -> String) {
    val sourceName = { id: String -> game?.priceSources?.firstOrNull { it.id == id }?.name ?: id }
    val shown = printing.prices
        .filter { game == null || it.source in sources }
        .sortedBy { sources.indexOf(it.source).let { i -> if (i < 0) Int.MAX_VALUE else i } }
        .groupBy { it.source }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AlbumSectionHeading(stringResource(R.string.album_prices_by_finish))
        if (shown.isEmpty()) {
            MessageCard(stringResource(R.string.album_unavailable), stringResource(R.string.no_price), icon = R.drawable.ic_finance)
            return@Column
        }
        SettingsGroup {
            shown.entries.forEachIndexed { index, (source, prices) ->
                if (index == 0) {
                    if (shown.size > 1) Text(sourceName(source), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 16.dp, top = 12.dp))
                    prices.forEachIndexed { i, price ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(finishName(price.finish), style = MaterialTheme.typography.bodyLarge)
                                price.low?.let {
                                    Text(stringResource(R.string.price_from, money(it, price.currency)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text(money(price.trend, price.currency), style = MaterialTheme.typography.titleMedium)
                        }
                        if (i < prices.lastIndex || shown.size > 1) GroupDivider()
                    }
                } else {
                    Text(
                        "${sourceName(source)} : " + prices.joinToString(" · ") { "${finishName(it.finish)} ${money(it.trend, it.currency)}" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }
        }
    }
}

/** This version | Cheapest version, Most expensive version | Lowest offer. */
@Composable
private fun PriceStatsGrid(stats: PriceStats, finishName: (String) -> String) {
    if (stats.thisVersion == null && stats.cheapest == null) return
    val label = { o: Offer -> "${o.printing.set.name} · ${finishName(o.price.finish)}" }
    val cells = listOfNotNull(
        stats.thisVersion?.let {
            Triple(stringResource(R.string.this_version), money(it.price.trend, it.price.currency),
                listOfNotNull(finishName(it.price.finish), it.price.low?.let { low -> stringResource(R.string.price_from, money(low, it.price.currency)) }).joinToString(" · "))
        },
        stats.cheapest?.let { Triple(stringResource(R.string.cheapest_version), money(it.price.trend, it.price.currency), label(it)) },
        stats.dearest?.let { Triple(stringResource(R.string.most_expensive_version), money(it.price.trend, it.price.currency), label(it)) },
        stats.lowestOffer?.let { Triple(stringResource(R.string.lowest_offer), money(it.price.low, it.price.currency), label(it)) },
    )
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        cells.chunked(2).forEachIndexed { row, pair ->
            Row(Modifier.fillMaxWidth()) {
                pair.forEachIndexed { column, (title, value, desc) ->
                    val highlight = row == 0 && column == 0 && stats.thisVersion != null
                    // Gold cell: chocolate text (sand on gold was unreadable in dark mode).
                    val label = if (highlight) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                    val text = if (highlight) MaterialTheme.colorScheme.onPrimaryContainer else androidx.compose.ui.graphics.Color.Unspecified
                    Column(
                        Modifier.weight(1f)
                            .then(if (highlight) Modifier.background(MaterialTheme.colorScheme.primaryContainer) else Modifier)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(title, style = MaterialTheme.typography.labelSmall, color = label)
                        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = text)
                        Text(desc, style = MaterialTheme.typography.bodySmall, maxLines = 2, color = text)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** What the camera read: name always, language and set when found. */
@Composable
private fun DetectedRow(name: String?, lang: String?, setCode: String?, number: String?) {
    if (name == null && lang == null && setCode == null) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.detected), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        name?.let { Text(it, style = MaterialTheme.typography.labelMedium, maxLines = 1, modifier = Modifier.weight(1f, fill = false)) }
        lang?.let { LangFlag(it, size = 14) }
        listOfNotNull(setCode, number).takeIf { it.isNotEmpty() }?.let {
            Text(it.joinToString(" "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "My copies" of this printing: finish · language, condition, ×quantity per lot. */
@Composable
private fun OwnedSummary(game: GameOut?, printing: PrintingOut) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AlbumSectionHeading(stringResource(R.string.album_my_copies))
        if (printing.owned.isEmpty()) {
            Text(stringResource(R.string.not_owned), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        SettingsGroup {
            printing.owned.forEachIndexed { i, lot ->
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        val finish = game?.finishes?.firstOrNull { it.code == lot.finish }?.name ?: lot.finish
                        Text("$finish · ${languageName(lot.language)}", style = MaterialTheme.typography.bodyLarge)
                        Text(CONDITION_NAMES[lot.condition] ?: lot.condition, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("×${lot.quantity}", style = MaterialTheme.typography.titleMedium)
                }
                if (i < printing.owned.lastIndex) GroupDivider()
            }
        }
    }
}

@Composable
fun ConditionChoice(code: String, selected: Boolean, onClick: () -> Unit) {
    val color = CONDITION_COLORS[code] ?: MaterialTheme.colorScheme.secondary
    Box(
        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(RoundedCornerShape(12.dp))
            .background(if (selected) color else color.copy(alpha = 0.45f))
            .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(12.dp)) else Modifier)
            // Selected state told to TalkBack too, not only drawn.
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(code, color = conditionTextColor(code), fontWeight = FontWeight.Bold) }
}
