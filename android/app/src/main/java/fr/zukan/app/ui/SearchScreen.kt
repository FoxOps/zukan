package fr.zukan.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import fr.zukan.app.R
import fr.zukan.app.data.CardSummaryOut
import fr.zukan.app.data.GameOut
import fr.zukan.app.data.SetOut
import fr.zukan.app.data.ZukanApi
import fr.zukan.app.data.runCatchingCancellable
import fr.zukan.app.data.userMessage
import kotlinx.coroutines.delay


/**
 * Find a card when it cannot be scanned (damaged, foil glare, unusual layout): name in
 * any language (accents and case ignored) or "set number" codes, with optional game,
 * set, color and printed language filters.
 */
@Composable
fun SearchScreen(
    model: SearchViewModel,
    api: ZukanApi?,
    defaultGame: String?,
    games: List<GameOut>,
    imageUrl: (String?) -> String?,
    imageLoader: ImageLoader,
    onScan: () -> Unit,
    onPick: (CardSummaryOut) -> Unit,
) {
    val current by model.query.collectAsStateWithLifecycle()
    val rows by model.pager.state.collectAsStateWithLifecycle()
    val query = current.text
    val game = current.game
    val set = current.set
    val colors = current.colors
    val lang = current.lang
    var showFilters by rememberSaveable { mutableStateOf(false) }
    val results = rows.items
    val total = rows.total
    val loading = rows.loading
    // A failed first page replaces the list; a failed next page shows under it.
    val error = rows.error?.takeIf { !rows.loaded }
    val filtered = current.filtered
    val searching = current.searching

    LaunchedEffect(api) { if (api != null) model.start(defaultGame) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
    ) {
        // Rows form one continuous panel: the spacing lives in the other items.
        val gap = Modifier.padding(bottom = 16.dp)
        item { ScreenHeader(stringResource(R.string.search_title), stringResource(R.string.search_subtitle), gap) }
        item { PillSearchField(query, model::setText, stringResource(R.string.search_hint), gap.fillMaxWidth()) }
        item {
            // Game and the other filters share the sheet; the button names the chosen game.
            val filtersOn = stringResource(R.string.filters_on)
            OutlineAction(
                games.firstOrNull { it.id == game }?.name ?: stringResource(R.string.album_filter_game), { showFilters = true },
                gap.semantics { if (filtered) stateDescription = filtersOn }, icon = R.drawable.ic_filter,
            )
        }
        when {
            !searching -> item { SearchIntro(onScan) }
            error != null -> item { ErrorCard(error, model.pager::retry) }
            results.isEmpty() && loading -> item { Loading() }
            results.isEmpty() -> item {
                MessageCard(
                    stringResource(R.string.search_no_result), stringResource(R.string.search_no_result_help), icon = R.drawable.ic_search,
                    action = { OutlineAction(stringResource(R.string.scan_a_card), onScan, icon = R.drawable.ic_scan) },
                )
            }
            else -> item { AlbumSectionHeading(stringResource(R.string.album_catalog_cards), gap) }
        }
        itemsIndexed(results, key = { _, it -> it.id }) { index, card ->
            ResultCard(card, games, imageUrl, imageLoader, onPick, Modifier.groupSegment(index == 0, index == results.lastIndex))
        }
        if (rows.loaded && rows.error != null) {
            item {
                Text(rows.error.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (rows.more) {
            item {
                // After a failure: the same page again (never skipped).
                TextButton(onClick = { if (rows.error != null) model.pager.retry() else model.pager.more() }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !loading) {
                    Text(stringResource(if (rows.error != null) R.string.try_again else R.string.load_more, total - results.size))
                }
            }
        }
    }

    if (showFilters) {
        SearchFilters(api, games, current, onApply = {
            model.setFilters(it)
            showFilters = false
        }, onDismiss = { showFilters = false })
    }
}

/** Before typing: what the tab is for, the scanner button and two steps. */
@Composable
private fun SearchIntro(onScan: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(20.dp)) {
        MessageCard(
            stringResource(R.string.search_intro_title),
            stringResource(R.string.search_intro_text),
            icon = R.drawable.ic_search,
        )
        GoldButton(stringResource(R.string.scan_a_card), onScan, icon = R.drawable.ic_scan)
        Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionLabel(stringResource(R.string.how_it_works))
            listOf(R.string.search_step_game, R.string.search_step_filters).forEachIndexed { i, step ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(Modifier.size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outlineVariant), contentAlignment = Alignment.Center) {
                        Text("${i + 1}", style = MaterialTheme.typography.labelLarge)
                    }
                    Text(stringResource(step), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun ResultCard(
    card: CardSummaryOut,
    games: List<GameOut>,
    imageUrl: (String?) -> String?,
    imageLoader: ImageLoader,
    onPick: (CardSummaryOut) -> Unit,
    modifier: Modifier = Modifier,
) {
    val game = games.firstOrNull { it.id == card.gameId }
    val name = shownName(card.name, card.translation)
    Row(
        modifier.fillMaxWidth().clickable(onClickLabel = name.text) { onPick(card) }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
            CardIdentityRow(
                name = name,
                modifier = Modifier.weight(1f),
                thumbnail = { CardPicture(thumbLink(card.image), imageUrl, imageLoader, Modifier.width(44.dp), landscape = card.orientation == "landscape") },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ColorSymbols(game, card.colors, imageUrl, imageLoader, size = 14)
                    RarityBadge(game, card.rarity, card.rarityCode, imageUrl, imageLoader)
                }
                Text(
                    pluralStringResource(R.plurals.printing_count, card.printingCount, game?.name ?: card.gameId, card.printingCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            card.priceMin?.let {
                Text(stringResource(R.string.price_from, money(it, card.currency)), style = MaterialTheme.typography.titleSmall)
            }
            ZIcon(R.drawable.ic_chevron, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Game, set (and order inside it), colours, game attributes, printed language and owned
 * cards only, applied together. */
@Composable
private fun SearchFilters(
    api: ZukanApi?,
    games: List<GameOut>,
    current: SearchQuery,
    onApply: (SearchQuery) -> Unit,
    onDismiss: () -> Unit,
) {
    var draftGame by remember { mutableStateOf(current.game) }
    var draftSet by remember { mutableStateOf(current.set) }
    var draftColors by remember { mutableStateOf(current.colors) }
    var draftLang by remember { mutableStateOf(current.lang) }
    var draftExact by remember { mutableStateOf(current.exactColors) }
    var draftAttrs by remember { mutableStateOf(current.attrs) }
    var draftOwned by remember { mutableStateOf(current.owned) }
    var draftSort by remember { mutableStateOf(current.sort) }
    var pickSet by remember { mutableStateOf(false) }
    var pickLang by remember { mutableStateOf(false) }
    var pickAttr by remember { mutableStateOf<String?>(null) }
    var attrValues by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    val gameInfo = games.firstOrNull { it.id == draftGame }
    LaunchedEffect(draftGame) {
        attrValues = emptyMap()
        val g = gameInfo ?: return@LaunchedEffect
        if (g.filters.isNotEmpty()) runCatchingCancellable { api?.gameFilters(g.id).orEmpty() }.onSuccess { attrValues = it }
    }
    ZukanSheet(
        stringResource(R.string.filter_search),
        onDismiss,
        subtitle = stringResource(R.string.filter_collection_help),
        footer = {
            FilterFooter(
                onReset = {
                    draftGame = null; draftSet = null; draftColors = emptyList(); draftLang = null
                    draftExact = false; draftAttrs = emptyMap(); draftOwned = false; draftSort = null
                },
                onApply = {
                    onApply(
                        SearchQuery(
                            game = draftGame,
                            set = draftSet,
                            colors = draftColors,
                            lang = draftLang,
                            exactColors = draftExact,
                            attrs = draftAttrs,
                            owned = draftOwned,
                            sort = draftSort.takeIf { draftSet != null },
                        ),
                    )
                },
            )
        },
    ) {
        SheetSection(stringResource(R.string.game)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val choose = { g: String? ->
                    if (g != draftGame) {
                        draftGame = g
                        draftSet = null
                        draftColors = emptyList()
                        draftAttrs = emptyMap()
                        draftSort = null
                    }
                }
                PillChip(stringResource(R.string.all), draftGame == null, { choose(null) })
                games.forEach { g -> PillChip(g.name, draftGame == g.id, { choose(g.id) }) }
            }
        }
        if (gameInfo != null) {
            SheetSection(stringResource(R.string.set)) {
                PickerRow(draftSet?.let { "${it.code} · ${it.name}" } ?: stringResource(R.string.any_set), { pickSet = true })
            }
            if (draftSet != null) {
                SheetSection(stringResource(R.string.sort_by)) {
                    Column {
                        listOf(
                            null to R.string.sort_best,
                            "number_asc" to R.string.sort_number_asc,
                            "number_desc" to R.string.sort_number_desc,
                            "name_asc" to R.string.sort_name_asc,
                            "name_desc" to R.string.sort_name_desc,
                        ).forEach { (value, label) -> ChoiceRow(stringResource(label), draftSort == value, { draftSort = value }) }
                    }
                }
            }
            if (gameInfo.colors.isNotEmpty()) {
                SheetSection(stringResource(R.string.colors)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        gameInfo.colors.forEach { c ->
                            val selected = c.code in draftColors
                            PillChip(
                                c.name,
                                selected,
                                { draftColors = if (selected) draftColors - c.code else draftColors + c.code },
                                leading = { Box(Modifier.size(12.dp).clip(CircleShape).background(colorOf(c.hex))) },
                            )
                        }
                    }
                    if (draftColors.isNotEmpty()) {
                        Column {
                            ChoiceRow(stringResource(R.string.colors_include), !draftExact, { draftExact = false })
                            ChoiceRow(stringResource(R.string.colors_exact), draftExact, { draftExact = true })
                        }
                    }
                }
            }
            if (gameInfo.filters.isNotEmpty()) {
                SheetSection(stringResource(R.string.game_attributes)) {
                    gameInfo.filters.forEach { f ->
                        val chosen = draftAttrs[f.key]
                        Text(attributeFilterLabel(f.label), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        PickerRow(chosen ?: stringResource(R.string.any_value), { pickAttr = if (pickAttr == f.key) null else f.key }, expanded = pickAttr == f.key)
                        if (pickAttr == f.key) {
                            Column {
                                ChoiceRow(stringResource(R.string.any_value), chosen == null, { draftAttrs = draftAttrs - f.key; pickAttr = null })
                                attrValues[f.key].orEmpty().forEach { v ->
                                    ChoiceRow(v, chosen == v, { draftAttrs = draftAttrs + (f.key to v); pickAttr = null })
                                }
                            }
                        }
                    }
                }
            }
        }
        SheetSection(stringResource(R.string.owned_only)) {
            ChoiceRow(stringResource(R.string.owned_only), draftOwned, { draftOwned = !draftOwned }, role = androidx.compose.ui.semantics.Role.Checkbox)
        }
        SheetSection(stringResource(R.string.language)) {
            PickerRow(draftLang?.let { languageName(it) } ?: stringResource(R.string.any_language), { pickLang = !pickLang }, R.drawable.ic_globe, pickLang)
            if (pickLang) {
                val languages = (gameInfo?.let { listOf(it) } ?: games).flatMap { it.languages }.distinct()
                Column {
                    ChoiceRow(stringResource(R.string.any_language), draftLang == null, { draftLang = null; pickLang = false })
                    languages.forEach { l ->
                        ChoiceRow("${languageFlag(l) ?: ""} ${languageName(l)}".trim(), draftLang == l, { draftLang = l; pickLang = false })
                    }
                }
            }
        }
    }
    if (pickSet && draftGame != null) {
        SetPicker(api, draftGame!!, onPick = { draftSet = it; pickSet = false }, onDismiss = { pickSet = false })
    }
}

/** A game filter's name in the app's language (the server sends English labels). */
@Composable
private fun attributeFilterLabel(label: String): String = when (label) {
    "Rarity" -> stringResource(R.string.attr_rarity)
    "Type" -> stringResource(R.string.attr_type)
    "Subtype" -> stringResource(R.string.attr_subtype)
    "Category" -> stringResource(R.string.attr_category)
    "Trainer type" -> stringResource(R.string.attr_trainer_type)
    "Stage" -> stringResource(R.string.attr_stage)
    "Supertype" -> stringResource(R.string.attr_supertype)
    "Tag" -> stringResource(R.string.attr_tag)
    "Classification" -> stringResource(R.string.attr_classification)
    "Story" -> stringResource(R.string.attr_story)
    "Inkwell" -> stringResource(R.string.attr_inkwell)
    "Monster type" -> stringResource(R.string.attr_monster_type)
    "Archetype" -> stringResource(R.string.attr_archetype)
    else -> label
}

/** Sets of a game, newest first, filtered by name or code. */
@Composable
fun SetPicker(api: ZukanApi?, game: String, onPick: (SetOut?) -> Unit, onDismiss: () -> Unit) {
    // null: loading; a failure is said (not shown as a game without sets).
    var sets by remember { mutableStateOf<List<SetOut>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var filter by remember { mutableStateOf("") }
    val context = LocalContext.current
    LaunchedEffect(game, retry) {
        sets = null
        error = null
        runCatchingCancellable { api?.sets(game).orEmpty() }
            .onSuccess { sets = it }
            .onFailure { error = it.userMessage(context) }
    }
    val shown = sets.orEmpty().filter { filter.isBlank() || it.name.contains(filter, true) || it.code.contains(filter, true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { onPick(null) }) { Text(stringResource(R.string.any_set)) } },
        title = {
            OutlinedTextField(value = filter, onValueChange = { filter = it }, label = { Text(stringResource(R.string.filter_sets)) }, singleLine = true)
        },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                when {
                    error != null -> item {
                        Column {
                            Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = { retry++ }) { Text(stringResource(R.string.try_again)) }
                        }
                    }
                    sets == null -> item { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                }
                items(shown, key = { it.id }) { s ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(s) }.padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(s.code, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(56.dp))
                        Text(s.name, Modifier.weight(1f), maxLines = 2)
                        s.lang?.let { LangFlag(it, size = 14) }
                    }
                }
            }
        },
    )
}
