package fr.zukan.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import coil3.compose.AsyncImage
import fr.zukan.app.R
import fr.zukan.app.data.CardOut
import fr.zukan.app.data.GameOut
import fr.zukan.app.data.NeighborsOut
import fr.zukan.app.data.PriceHistoryOut
import fr.zukan.app.data.PrintingOut
import fr.zukan.app.data.runCatchingCancellable
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.time.LocalDate

// The card page's sections under the card's tray (like the web's card page): previous /
// next card of the set, decks holding the copies, add to a list, prices over time, card
// text and legality.

/** Provider fields not worth showing (same list as the web's `lib/attributes.ts`). */
private val HIDDEN = setOf(
    "slugs", "scryfall_id", "cardmarket_id", "market_ids", "back_image_url", "back",
    "finishes_guessed", "finishes_confirmed", "languages_guessed", "domains",
    "konami_id", "frame", "numbers",
)

/** Attributes holding a card's legality: `legalities` (Magic, Lorcana), `legal` (Pokémon
 * printings: format -> true / false), `banlist` (Yu-Gi-Oh!: a list left out = unlimited). */
private val LEGALITY_KEYS = listOf("legalities", "legal", "banlist")
private val BANLISTS = listOf("tcg", "ocg", "goat")
private const val SYMBOLS = "_symbols"

enum class Legal { LEGAL, RESTRICTED, BANNED, OUT }

/** Legality of one format from a source's word ("legal", "Forbidden", "Semi-Limited", true). */
fun legalStatus(attribute: String, value: JsonElement): Legal {
    if (attribute == "legal") return if ((value as? JsonPrimitive)?.booleanOrNull == true) Legal.LEGAL else Legal.OUT
    return when ((value as? JsonPrimitive)?.content?.lowercase()) {
        "legal" -> Legal.LEGAL
        "banned", "forbidden" -> Legal.BANNED
        "restricted", "limited", "semi-limited" -> Legal.RESTRICTED
        else -> Legal.OUT
    }
}

/** Format id as a name ("pauper_commander" -> "Pauper commander", ban lists in capitals). */
fun formatName(format: String): String = when {
    format in BANLISTS -> format.uppercase()
    else -> mapOf(
        "paupercommander" to "Pauper Commander", "competitivebrawl" to "Competitive Brawl", "standardbrawl" to "Standard Brawl",
        "historicbrawl" to "Historic Brawl", "oldschool" to "Old School", "predh" to "PreDH", "tlr" to "TLR",
    )[format] ?: format.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/** Legality badges of a card: one per format, or the three Yu-Gi-Oh! ban lists. */
fun legalities(attributes: JsonObject): List<Pair<String, Legal>> = LEGALITY_KEYS.flatMap { key ->
    val value = attributes[key] as? JsonObject ?: return@flatMap emptyList()
    if (key == "banlist") {
        BANLISTS.map { list -> list to (value[list]?.takeIf { it !is JsonNull }?.let { legalStatus(key, it) } ?: Legal.LEGAL) }
    } else {
        value.entries.map { (format, v) -> format to legalStatus(key, v) }
    }
}

/** Field name as a label ("hit_points" -> "Hit points"). */
fun attributeLabel(key: String): String =
    key.replace('_', ' ').replace(Regex("([a-z])([A-Z])"), "$1 $2").replaceFirstChar { it.uppercase() }

/** Fields to show, `<key>_symbols` (text with symbol tokens) in place of `<key>`. */
fun shownAttributes(attributes: JsonObject): List<Pair<String, JsonElement>> = attributes.entries
    .filter { (k, _) -> !k.endsWith(SYMBOLS) && k !in HIDDEN && k !in LEGALITY_KEYS }
    .map { (k, v) -> k to (attributes[k + SYMBOLS] ?: v) }
    .filter { (_, v) -> v !is JsonNull && !(v is JsonPrimitive && v.content.isEmpty()) && !(v is JsonArray && v.isEmpty()) }

/** A value on one line ("Fire, Colorless", "Power 3 · Toughness 2"). */
fun inlineText(value: JsonElement): String = when (value) {
    is JsonPrimitive -> value.content
    is JsonArray -> value.joinToString(", ") { inlineText(it) }
    is JsonObject -> value.entries
        .filter { (k, v) -> !k.endsWith(SYMBOLS) && v !is JsonNull && !(v is JsonPrimitive && (v.content.isEmpty() || v.content == "0")) }
        .joinToString(" · ") { (k, v) -> "${attributeLabel(k)} ${inlineText(value[k + SYMBOLS] ?: v)}" }
    else -> ""
}

private val TOKEN = Regex("\\{[^{}\\s]{1,16}\\}")

/** Card text with the game's symbol tokens ("{2}{R}") drawn as its pictograms; unknown
 * tokens stay as written. */
@Composable
fun SymbolText(text: String, game: GameOut?, env: Env, style: TextStyle = MaterialTheme.typography.bodyMedium) {
    val symbols = game?.symbols.orEmpty().filter { it.icon != null }.associateBy { it.token }
    if (symbols.isEmpty() || !TOKEN.containsMatchIn(text)) {
        Text(text, style = style)
        return
    }
    val used = mutableMapOf<String, InlineTextContent>()
    val annotated: AnnotatedString = buildAnnotatedString {
        var last = 0
        TOKEN.findAll(text).forEach { match ->
            append(text.substring(last, match.range.first))
            val symbol = symbols[match.value]
            if (symbol != null) {
                appendInlineContent(match.value, match.value)
                used.getOrPut(match.value) {
                    InlineTextContent(Placeholder(1.15.em, 1.15.em, PlaceholderVerticalAlign.TextCenter)) {
                        AsyncImage(model = env.imageUrl(symbol.icon), contentDescription = symbol.name, imageLoader = env.imageLoader)
                    }
                }
            } else {
                append(match.value)
            }
            last = match.range.last + 1
        }
        append(text.substring(last))
    }
    Text(annotated, style = style, inlineContent = used)
}

@Composable
private fun LegalBadge(format: String, status: Legal) {
    val (color, mark, label) = when (status) {
        Legal.LEGAL -> Triple(Color(0xFF3DA35D), "✓", R.string.legal_legal)
        Legal.RESTRICTED -> Triple(Color(0xFFE09B1B), "!", R.string.legal_restricted)
        Legal.BANNED -> Triple(MaterialTheme.colorScheme.error, "✕", R.string.legal_banned)
        Legal.OUT -> Triple(MaterialTheme.colorScheme.error, "✕", R.string.legal_not)
    }
    val said = stringResource(label)
    Surface(shape = CircleShape, color = color.copy(alpha = 0.15f), border = BorderStroke(1.dp, color), contentColor = color) {
        Text(
            "$mark ${formatName(format)}",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp).semantics { contentDescription = "${formatName(format)}: $said" },
        )
    }
}

/** Legality, facts ("Hit points 120"), long texts (rules, flavor) and lists (attacks). */
@Composable
fun AttributesView(attributes: JsonObject, game: GameOut?, env: Env) {
    val legal = legalities(attributes)
    val entries = shownAttributes(attributes)
    val texts = entries.filter { (_, v) -> v is JsonPrimitive && v.isString && v.content.length > 40 }
    val facts = entries.filter { (k, v) ->
        texts.none { it.first == k } && (v is JsonPrimitive || (v is JsonArray && v.all { it is JsonPrimitive }) || k == "thresholds")
    }
    val lists = entries.filter { (k, _) -> texts.none { it.first == k } && facts.none { it.first == k } }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (legal.isNotEmpty()) {
            Text(stringResource(R.string.legality), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                legal.forEach { (format, status) -> LegalBadge(format, status) }
            }
        }
        facts.forEach { (k, v) ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(attributeLabel(k), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.4f))
                Column(Modifier.weight(0.6f)) { SymbolText(inlineText(v), game, env) }
            }
        }
        texts.forEach { (_, v) -> SymbolText((v as JsonPrimitive).content, game, env) }
        lists.forEach { (k, v) ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(attributeLabel(k), style = MaterialTheme.typography.titleSmall)
                if (v is JsonArray) v.forEach { SymbolText("• " + inlineText(it), game, env) } else SymbolText(inlineText(v), game, env)
            }
        }
    }
}

/** Days of price history asked for per period chip (null: all). */
private val PERIODS = listOf(30 to R.string.period_30, 90 to R.string.period_90, 365 to R.string.period_365, null to R.string.period_all)

/** Price lines of a printing from the user's main market, one per finish (only [finish]
 * when the printing has several). */
fun priceSeries(history: List<PriceHistoryOut>, source: String?, finish: String?, finishName: (String) -> String, days: Int?): List<ChartSeries> {
    val since = days?.let { LocalDate.now().minusDays(it.toLong()) }
    return history
        .filter { (source == null || it.source == source) && (finish == null || it.finish == finish) && it.trend != null }
        .mapNotNull { p -> runCatching { LocalDate.parse(p.date) }.getOrNull()?.let { d -> Triple(p.finish, d, p.trend!!.toDouble()) } }
        .filter { since == null || !it.second.isBefore(since) }
        .groupBy { it.first }
        .map { (f, points) -> ChartSeries(finishName(f), points.map { it.second to it.third }) }
}

/** Under the card's tray: the card page's own sections. */
@Composable
fun CardExtras(env: Env, cardId: Int, game: GameOut?, printing: PrintingOut, finish: String) {
    var card by remember(cardId) { mutableStateOf<CardOut?>(null) }
    var neighbors by remember(printing.id) { mutableStateOf<NeighborsOut?>(null) }
    var history by remember(printing.id) { mutableStateOf<List<PriceHistoryOut>?>(null) }
    var days by remember { mutableStateOf<Int?>(365) }
    var addToList by remember { mutableStateOf(false) }
    val api = env.api ?: return
    LaunchedEffect(cardId) { runCatchingCancellable { api.card(cardId) }.onSuccess { card = it } }
    LaunchedEffect(printing.id) {
        launch { runCatchingCancellable { api.neighbors(printing.id) }.onSuccess { neighbors = it } }
        launch { runCatchingCancellable { api.priceHistory(printing.id, 3650) }.onSuccess { history = it } }
    }
    val finishName = { code: String -> game?.finishes?.firstOrNull { it.code == code }?.name ?: code }
    val source = shownSources(game, env.priceSources).firstOrNull()
    val currency = game?.priceSources?.firstOrNull { it.id == source }?.currency

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        neighbors?.let { n ->
            if (n.previous != null || n.next != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    n.previous?.let { p ->
                        NeighborButton("‹ ${printing.set.code} ${p.collectorNumber.orEmpty()} ${p.name}", stringResource(R.string.card_previous), Modifier.weight(1f)) {
                            env.openCard(p.cardId, p.printingId)
                        }
                    } ?: Row(Modifier.weight(1f)) {}
                    n.next?.let { p ->
                        NeighborButton("${printing.set.code} ${p.collectorNumber.orEmpty()} ${p.name} ›", stringResource(R.string.card_next), Modifier.weight(1f)) {
                            env.openCard(p.cardId, p.printingId)
                        }
                    } ?: Row(Modifier.weight(1f)) {}
                }
            }
        }

        // Copies set aside in decks (Decks module): where to find them.
        val inDecks = printing.owned.flatMap { it.decks }.groupBy { it.deckId }
        if (inDecks.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionLabel(stringResource(R.string.card_in_decks))
                inDecks.values.forEach { decks ->
                    val d = decks.first()
                    Text(
                        decks.sumOf { it.quantity }.let { n -> pluralStringResource(R.plurals.card_in_deck, n, n, d.name) },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp)
                            .clickable(enabled = env.hasModule("decks"), role = Role.Button) { env.openDeck(d.deckId) }
                            .padding(vertical = 8.dp),
                    )
                }
            }
        }

        OutlinedButton(onClick = { addToList = true }, shape = FieldShape, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            ZIcon(R.drawable.ic_checklist, null)
            Text(stringResource(R.string.shopping_add_to), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp))
        }

        if (game?.hasPrices != false) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel(stringResource(R.string.price_history))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    PERIODS.forEach { (d, label) -> PillChip(stringResource(label), days == d, { days = d }) }
                }
                val series = history?.let { priceSeries(it, source, finish.takeIf { f -> printing.finishes.size > 1 && f.isNotEmpty() }, finishName, days) }
                when {
                    series == null -> Loading()
                    series.isEmpty() -> Text(stringResource(R.string.price_history_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> LineChart(series, currency, description = stringResource(R.string.price_history))
                }
            }
        }

        val attributes = card?.attributes?.let { cardAttrs -> JsonObject(cardAttrs + printing.attributes) }
        val artist = printing.artist
        if (attributes != null && (attributes.isNotEmpty() || artist != null)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel(stringResource(R.string.card_text))
                AttributesView(attributes, game, env)
                artist?.let {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.card_artist), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.4f))
                        Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(0.6f))
                    }
                }
            }
        }
    }
    if (addToList) {
        AddToListSheet(env, cardId, game?.id ?: card?.gameId ?: return, printing) { addToList = false }
    }
}

@Composable
private fun NeighborButton(text: String, label: String, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp).semantics { contentDescription = "$label: $text" },
    ) {
        Text(text, style = MaterialTheme.typography.bodySmall, maxLines = 2, modifier = Modifier.fillMaxWidth())
    }
}
