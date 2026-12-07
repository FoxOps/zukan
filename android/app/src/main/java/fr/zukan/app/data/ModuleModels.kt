package fr.zukan.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

// Mirrors of the server API for the screens the web had first (Android 0.22): card page
// extras, Overview / Finance, Binder and Decks. Decimals arrive as strings.

// ---- Card page ----

/** One price of a day (`GET /api/printings/{id}/prices`), oldest first. */
@Serializable
data class PriceHistoryOut(
    val date: String,
    val finish: String,
    val source: String,
    val currency: String,
    val trend: String? = null,
    val low: String? = null,
    val avg: String? = null,
)

@Serializable
data class NeighborOut(
    @SerialName("card_id") val cardId: Int,
    @SerialName("printing_id") val printingId: Int,
    val name: String,
    @SerialName("collector_number") val collectorNumber: String? = null,
)

@Serializable
data class NeighborsOut(val previous: NeighborOut? = null, val next: NeighborOut? = null)

// ---- Overview / Finance ----

@Serializable
data class TransactionOut(
    val id: Int,
    @SerialName("item_id") val itemId: Int,
    val delta: Int,
    val source: String,
    val undone: Boolean,
    @SerialName("created_at") val createdAt: String,
    @SerialName("game_id") val gameId: String,
    val name: String,
    val translation: String? = null,
    @SerialName("set_code") val setCode: String,
    val finish: String,
    val condition: String,
    val language: String,
)

@Serializable
data class MoverOut(val item: ItemOut, val change: String)

@Serializable
data class MoversOut(val period: String, val risers: List<MoverOut> = emptyList(), val fallers: List<MoverOut> = emptyList())

@Serializable
data class ValuePointOut(val date: String, val value: String)

@Serializable
data class ValueHistoryOut(val currency: String = "EUR", val points: List<ValuePointOut> = emptyList())

@Serializable
data class ChangeOut(val days: Int, val past: String? = null, val now: String)

@Serializable
data class ShareOut(val key: String, val label: String, val value: String, val quantity: Int)

@Serializable
data class TopItemOut(val item: ItemOut, val unit: String, val value: String)

@Serializable
data class StackOut(val item: ItemOut, val copies: Int, val value: String)

@Serializable
data class FinanceOut(
    val currency: String = "EUR",
    val value: String,
    val quantity: Int,
    val printings: Int = 0,
    val priced: Int = 0,
    val unpriced: Int = 0,
    val average: String? = null,
    val median: String? = null,
    @SerialName("other_currencies") val otherCurrencies: List<String> = emptyList(),
    val changes: List<ChangeOut> = emptyList(),
    val history: List<ValuePointOut> = emptyList(),
    @SerialName("by_game") val byGame: List<ShareOut> = emptyList(),
    @SerialName("by_set") val bySet: List<ShareOut> = emptyList(),
    @SerialName("by_rarity") val byRarity: List<ShareOut> = emptyList(),
    @SerialName("by_condition") val byCondition: List<ShareOut> = emptyList(),
    @SerialName("by_language") val byLanguage: List<ShareOut> = emptyList(),
    @SerialName("by_finish") val byFinish: List<ShareOut> = emptyList(),
    @SerialName("by_band") val byBand: List<ShareOut> = emptyList(),
    val top: List<TopItemOut> = emptyList(),
    @SerialName("top_share") val topShare: Double? = null,
    val stacks: List<StackOut> = emptyList(),
)

// ---- Binder (followed sets) ----

@Serializable
data class BinderOut(
    val id: Int,
    @SerialName("game_id") val gameId: String,
    val set: SetOut,
    // Copies must be in this language / finish to count; null: any.
    val language: String? = null,
    val finish: String? = null,
    val owned: Int,
    val total: Int,
    @SerialName("created_at") val createdAt: String = "",
)

@Serializable
data class BinderIn(@SerialName("set_id") val setId: Int, val language: String? = null, val finish: String? = null)

@Serializable
data class BinderItemOut(val id: Int, val finish: String, val condition: String, val language: String, val quantity: Int)

@Serializable
data class BinderRowOut(
    @SerialName("printing_id") val printingId: Int,
    @SerialName("card_id") val cardId: Int,
    @SerialName("collector_number") val collectorNumber: String? = null,
    val name: String,
    val translation: String? = null,
    val rarity: String? = null,
    @SerialName("rarity_code") val rarityCode: String? = null,
    val image: String? = null,
    val orientation: String = "portrait",
    val finishes: List<String> = emptyList(),
    val languages: List<String> = emptyList(),
    val quantity: Int,
    val items: List<BinderItemOut> = emptyList(),
)

@Serializable
data class BinderDetailOut(
    val binder: BinderOut,
    val rows: List<BinderRowOut>,
    @SerialName("shopping_list_id") val shoppingListId: Int? = null,
)

// ---- Decks ----

@Serializable
data class DeckSectionOut(val id: String, val name: String)

@Serializable
data class DeckFormatOut(
    val id: String,
    val name: String,
    val size: Int,
    @SerialName("exact_size") val exactSize: Boolean = false,
    @SerialName("sideboard_max") val sideboardMax: Int? = null,
    val copies: Int = 4,
    val commander: Boolean = false,
    val leader: String? = null,
    val rules: String = "",
    val sections: List<DeckSectionOut> = emptyList(),
    val counted: List<String> = emptyList(),
)

@Serializable
data class DeckGameOut(@SerialName("game_id") val gameId: String, val formats: List<DeckFormatOut>)

@Serializable
data class DeckValueOut(val currency: String, val allocated: String, val rest: String, val total: String, val unpriced: Int = 0)

@Serializable
data class DeckOut(
    val id: Int,
    @SerialName("game_id") val gameId: String,
    val name: String,
    val format: String,
    @SerialName("card_count") val cardCount: Int,
    val counts: Map<String, Int> = emptyMap(),
    val errors: Int = 0,
    val copies: Int = 0,
    val owned: Int = 0,
    val allocated: Int = 0,
    val value: DeckValueOut? = null,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class DeckIn(val name: String, @SerialName("game_id") val gameId: String, val format: String)

/** Fields left null are not changed. */
@Serializable
data class DeckUpdateIn(val name: String? = null, val format: String? = null)

@Serializable
data class HeldOut(
    @SerialName("printing_id") val printingId: Int,
    @SerialName("set_code") val setCode: String,
    @SerialName("collector_number") val collectorNumber: String? = null,
    val quantity: Int,
)

@Serializable
data class DeckLineOut(
    val section: String,
    @SerialName("printing_id") val printingId: Int? = null,
    @SerialName("set_code") val setCode: String? = null,
    @SerialName("set_name") val setName: String? = null,
    @SerialName("collector_number") val collectorNumber: String? = null,
    val quantity: Int,
    val image: String? = null,
    val allocated: Int = 0,
    val available: Int? = null,
    // Copies set aside for this line, per printing they really are.
    val held: List<HeldOut> = emptyList(),
)

@Serializable
data class DeckEntryOut(
    @SerialName("card_id") val cardId: Int,
    val name: String,
    val translation: String? = null,
    val image: String? = null,
    val orientation: String = "portrait",
    val colors: List<String> = emptyList(),
    @SerialName("mana_cost") val manaCost: String? = null,
    @SerialName("type_line") val typeLine: String? = null,
    val group: String = "",
    // Copies asked for per section.
    val quantities: Map<String, Int> = emptyMap(),
    val lines: List<DeckLineOut> = emptyList(),
    val requested: Int,
    val owned: Int = 0,
    val allocated: Int = 0,
    val available: Int = 0,
    @SerialName("allocated_elsewhere") val allocatedElsewhere: Int = 0,
    @SerialName("free_items") val freeItems: Int = 0,
    val missing: Int = 0,
    // Of the missing copies: owned but set aside in other decks, and not owned at all.
    @SerialName("held_elsewhere") val heldElsewhere: Int = 0,
    @SerialName("to_get") val toGet: Int = 0,
    val status: String = "missing",
    val legal: String = "unknown",
)

@Serializable
data class DeckIssueOut(
    val level: String,
    val code: String,
    val message: String,
    @SerialName("card_id") val cardId: Int? = null,
    val params: Map<String, JsonElement> = emptyMap(),
)

@Serializable
data class DeckValidationOut(
    val valid: Boolean = true,
    val issues: List<DeckIssueOut> = emptyList(),
    val unverified: List<DeckIssueOut> = emptyList(),
)

@Serializable
data class DeckDetailOut(
    val deck: DeckOut,
    val groups: List<String> = emptyList(),
    val entries: List<DeckEntryOut> = emptyList(),
    val validation: DeckValidationOut = DeckValidationOut(),
    @SerialName("shopping_list_id") val shoppingListId: Int? = null,
)

/** Sets a line to [quantity] copies (0 removes it); `add`: adds them instead. */
@Serializable
data class DeckCardIn(
    @SerialName("card_id") val cardId: Int,
    val section: String? = null,
    @SerialName("printing_id") val printingId: Int? = null,
    val quantity: Int,
    val add: Boolean = false,
)

@Serializable
data class DeckLineMoveIn(
    @SerialName("card_id") val cardId: Int,
    val section: String,
    @SerialName("printing_id") val printingId: Int? = null,
    @SerialName("to_printing_id") val toPrintingId: Int? = null,
    @SerialName("to_section") val toSection: String? = null,
    val quantity: Int? = null,
)

@Serializable
data class DeckAllocationIn(
    @SerialName("card_id") val cardId: Int,
    val quantity: Int = 1,
    @SerialName("item_id") val itemId: Int? = null,
)

@Serializable
data class DeckItemOut(
    val id: Int,
    @SerialName("printing_id") val printingId: Int,
    val image: String? = null,
    @SerialName("set_code") val setCode: String,
    @SerialName("set_name") val setName: String,
    @SerialName("collector_number") val collectorNumber: String? = null,
    val finish: String,
    val condition: String,
    val language: String,
    val quantity: Int,
    val allocated: Int,
    @SerialName("allocated_elsewhere") val allocatedElsewhere: Int,
    val free: Int,
)

@Serializable
data class DeckPrintingOut(
    val id: Int,
    @SerialName("set_code") val setCode: String,
    @SerialName("set_name") val setName: String,
    @SerialName("collector_number") val collectorNumber: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    val image: String? = null,
    val owned: Int = 0,
    val available: Int = 0,
)

@Serializable
data class DeckExportOut(val text: String, val filename: String)

@Serializable
data class DeckImportPreviewIn(val text: String, @SerialName("game_id") val gameId: String)

@Serializable
data class DeckImportPrintingOut(val id: Int, @SerialName("set_code") val setCode: String, @SerialName("collector_number") val collectorNumber: String? = null)

@Serializable
data class DeckCandidateOut(@SerialName("card_id") val cardId: Int, val name: String, @SerialName("type_line") val typeLine: String? = null)

@Serializable
data class DeckImportLineOut(
    val line: Int,
    val text: String,
    val quantity: Int,
    val name: String,
    val section: String,
    @SerialName("set_code") val setCode: String? = null,
    @SerialName("collector_number") val collectorNumber: String? = null,
    val printing: DeckImportPrintingOut? = null,
    // resolved, ambiguous (pick a card in `candidates`) or unknown.
    val status: String,
    val card: DeckCandidateOut? = null,
    val candidates: List<DeckCandidateOut> = emptyList(),
)

@Serializable
data class DeckImportPreviewOut(val lines: List<DeckImportLineOut>, val skipped: List<String> = emptyList())

@Serializable
data class DeckImportEntryIn(
    @SerialName("card_id") val cardId: Int,
    val section: String,
    @SerialName("printing_id") val printingId: Int? = null,
    val quantity: Int,
)

@Serializable
data class DeckImportIn(val entries: List<DeckImportEntryIn>, val replace: Boolean = false)
