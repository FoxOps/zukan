package fr.zukan.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

// Mirrors of the server API (see /api/docs). Decimals arrive as strings.

/** `GET /api/health`: `maintenance` (server 0.20.0+) is null or an object, never a string. */
@Serializable
data class HealthOut(
    val status: String = "ok",
    val version: String? = null,
    val maintenance: MaintenanceOut? = null,
)

/** `reason` (server 0.29.0+): "sync" (a data sync slows the server, `gameId` set) or
 * "admin" (started by an administrator, no game). */
@Serializable
data class MaintenanceOut(
    val since: String,
    @SerialName("game_id") val gameId: String? = null,
    val reason: String = "sync",
    val by: String? = null,
)

@Serializable
data class ProvidersOut(
    @SerialName("local_login_enabled") val localLoginEnabled: Boolean,
    val providers: List<ProviderOut>,
)

@Serializable
data class ProviderOut(
    val name: String,
    @SerialName("display_name") val displayName: String,
    val issuer: String,
    @SerialName("mobile_client_id") val mobileClientId: String? = null,
    val scopes: List<String> = listOf("openid", "profile", "email"),
)

@Serializable
data class LoginIn(val username: String, val password: String, val mode: String = "token")

@Serializable
data class RefreshIn(@SerialName("refresh_token") val refreshToken: String)

@Serializable
data class OidcExchangeIn(
    @SerialName("id_token") val idToken: String,
    val nonce: String,
    @SerialName("access_token") val accessToken: String? = null,
)

@Serializable
data class TokenOut(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("expires_in") val expiresIn: Int,
)

@Serializable
data class MeOut(
    val id: Int,
    val username: String,
    val role: String,
    val language: String = "en",
    // False until the user picks a language: the app follows the phone's (servers before
    // 0.30: always applied).
    @SerialName("language_chosen") val languageChosen: Boolean = true,
    @SerialName("price_source") val priceSource: String = "cardmarket",
    // Shown price sources, main one first (servers before 0.7: only the main one).
    @SerialName("price_sources") val priceSources: List<String> = emptyList(),
    // Games shown in the catalog (search, scanner), null for all; shared with the web UI.
    @SerialName("catalog_games") val catalogGames: List<String>? = null,
    // Optional modules the user has on ("decks", "binder").
    val modules: List<String> = emptyList(),
    // Modules the user may turn on, and those an administrator decides (servers 0.30+).
    @SerialName("available_modules") val availableModules: List<String> = emptyList(),
    @SerialName("managed_modules") val managedModules: List<String> = emptyList(),
    val email: String? = null,
    // A local password is set (SSO accounts may have none).
    @SerialName("has_password") val hasPassword: Boolean = true,
    // Signed in through an identity provider: it owns the email and password.
    val sso: Boolean = false,
    @SerialName("sso_account") val ssoAccount: SsoAccountOut? = null,
) {
    val shownPriceSources get() = priceSources.ifEmpty { listOf(priceSource) }
}

/** The identity provider of an SSO account, and its profile page. */
@Serializable
data class SsoAccountOut(
    val provider: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("account_url") val accountUrl: String? = null,
)

/** Fields left null are not changed. */
@Serializable
data class SettingsIn(
    // Interface language ("en", "fr", "de", "es"); card names and pictures follow it.
    val language: String? = null,
    // False: follow the phone's language again (the server takes it from Accept-Language).
    @SerialName("language_chosen") val languageChosen: Boolean? = null,
    // Makes this source the main one.
    @SerialName("price_source") val priceSource: String? = null,
    @SerialName("price_sources") val priceSources: List<String>? = null,
    // Optional modules turned on (the whole list).
    val modules: List<String>? = null,
)

@Serializable
data class PasswordChangeIn(@SerialName("current_password") val currentPassword: String? = null, @SerialName("new_password") val newPassword: String)

@Serializable
data class PriceSourceOut(val id: String, val name: String, val currency: String)

@Serializable
data class ColorOut(val code: String, val name: String, val hex: String, val icon: String? = null)

@Serializable
data class FinishOut(val code: String, val name: String)

/** A rarity of the game (lowest first) and its pictogram, servers 0.10+. `icons`: other
 * pictograms of cards printed in some languages (Japanese "RR" letters), servers 0.16+. */
@Serializable
data class RarityOut(
    val code: String,
    val name: String,
    val icon: String? = null,
    val icons: Map<String, String> = emptyMap(),
)

@Serializable
data class GameOut(
    val id: String,
    val name: String,
    val colors: List<ColorOut>,
    val finishes: List<FinishOut>,
    val languages: List<String>,
    @SerialName("has_prices") val hasPrices: Boolean,
    // Markets with prices, the game's main one first.
    @SerialName("price_sources") val priceSources: List<PriceSourceOut> = emptyList(),
    // Cardmarket URL segment ("Magic"), null when the game has no Cardmarket links.
    val cardmarket: String? = null,
    val rarities: List<RarityOut> = emptyList(),
    // Pictograms of the tokens in card texts ("{R}", "{exhaust}"), servers 0.19+.
    val symbols: List<SymbolOut> = emptyList(),
    // Attribute filters of the catalog (`GET /api/games/{id}/filters` gives their values).
    val filters: List<FilterOut> = emptyList(),
    // Trademark notice of the game (About).
    @SerialName("legal_notice") val legalNotice: String? = null,
)

@Serializable
data class SymbolOut(val token: String, val name: String, val icon: String? = null)

@Serializable
data class FilterOut(val key: String, val label: String)

@Serializable
data class OcrLineIn(
    val text: String,
    val left: Float? = null,
    val top: Float? = null,
    val width: Float? = null,
    val height: Float? = null,
)

@Serializable
data class IdentifyIn(
    val game: String?,
    val lines: List<OcrLineIn>,
    // Grayscale JPEG (base64) around the text and where it lies in the lines' frame, to
    // compare the set symbol of cards without a set code.
    val image: String? = null,
    @SerialName("image_box") val imageBox: List<Float>? = null,
)

@Serializable
data class HintsOut(
    val name: String? = null,
    @SerialName("set_code") val setCode: String? = null,
    @SerialName("collector_number") val collectorNumber: String? = null,
    val lang: String? = null,
)

@Serializable
data class CardRef(
    val id: Int,
    @SerialName("game_id") val gameId: String,
    val name: String,
    val colors: List<String>,
    // Latin name next to a non-Latin one ("ビードル (Aspicot)"), servers 0.6+.
    val translation: String? = null,
)

@Serializable
data class SetOut(
    val id: Int,
    val code: String,
    val name: String,
    val lang: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    // Cards in the set (servers 0.20+), and its symbol.
    val total: Int? = null,
    val icon: String? = null,
)

@Serializable
data class PriceOut(
    val finish: String,
    val trend: String,
    val low: String? = null,
    val date: String,
    // Market (price source id) and its currency; the user's source comes first.
    val source: String = "cardmarket",
    val currency: String = "EUR",
)

/** A product page on a market. */
@Serializable
data class LinkOut(val source: String, val name: String, val url: String)

@Serializable
data class OwnedOut(
    @SerialName("item_id") val itemId: Int,
    val finish: String,
    val condition: String,
    val language: String,
    val quantity: Int,
    // Copies set aside in the user's decks (Decks module).
    val decks: List<OwnedDeckOut> = emptyList(),
)

@Serializable
data class OwnedDeckOut(@SerialName("deck_id") val deckId: Int, val name: String, val quantity: Int)

@Serializable
data class PrintingOut(
    val id: Int,
    val set: SetOut,
    @SerialName("collector_number") val collectorNumber: String? = null,
    val rarity: String? = null,
    // The game's rarity (GameOut.rarities) for its pictogram, servers 0.10+.
    @SerialName("rarity_code") val rarityCode: String? = null,
    val finishes: List<String>,
    val languages: List<String>,
    val image: String? = null,
    // Back of double-faced cards.
    @SerialName("back_image") val backImage: String? = null,
    // "landscape": picture wider than tall (Riftbound battlefields), shown turned (0.10+).
    val orientation: String = "portrait",
    // Named as printed in its set, with a Latin translation of non-Latin names (servers 0.6+).
    val name: String = "",
    val translation: String? = null,
    val names: Map<String, String> = emptyMap(),
    val links: List<LinkOut> = emptyList(),
    val prices: List<PriceOut> = emptyList(),
    val owned: List<OwnedOut> = emptyList(),
    val artist: String? = null,
    // Printing-level attributes (flavor text, legality of this printing...).
    val attributes: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class CandidateOut(
    val score: Double,
    val match: String,
    val card: CardRef,
    // At most 30; `printingCount` tells how many the card has (search the others).
    val printings: List<PrintingOut>,
    @SerialName("printing_count") val printingCount: Int = printings.size,
)

@Serializable
data class IdentifyOut(
    @SerialName("game_id") val gameId: String? = null,
    val detected: HintsOut,
    val candidates: List<CandidateOut>,
    // The card was missing from the server catalog and was fetched from its source.
    val fetched: Boolean = false,
    // found, not_found (looks like a card, none matches), other_game (a card of
    // `detectedGame`, not of the chosen game; server 0.8) or not_a_card; "" before 0.7.
    val status: String = "",
    @SerialName("detected_game") val detectedGame: String? = null,
) {
    val notACard get() = status == "not_a_card"
    val otherGame get() = detectedGame?.takeIf { status == "other_game" }
}

@Serializable
data class AdjustIn(
    @SerialName("printing_id") val printingId: Int,
    val finish: String,
    val condition: String,
    val language: String,
    val delta: Int,
    val source: String = "scan",
)

@Serializable
data class ItemSetOut(val id: Int, val code: String, val name: String)

/** Market price trend over a period: direction up / down / flat, `change` 0.1 = +10 %. */
@Serializable
data class TrendOut(val direction: String, val change: Double = 0.0)

@Serializable
data class TrendsOut(val d1: TrendOut? = null, val d7: TrendOut? = null, val d30: TrendOut? = null)

@Serializable
data class ItemOut(
    val id: Int,
    val name: String,
    val translation: String? = null,
    val quantity: Int,
    val colors: List<String> = emptyList(),
    val rarity: String? = null,
    @SerialName("rarity_code") val rarityCode: String? = null,
    @SerialName("back_image") val backImage: String? = null,
    val orientation: String = "portrait",
    val trends: TrendsOut = TrendsOut(),
    @SerialName("printing_id") val printingId: Int = 0,
    @SerialName("card_id") val cardId: Int = 0,
    @SerialName("game_id") val gameId: String = "",
    val set: ItemSetOut? = null,
    @SerialName("collector_number") val collectorNumber: String? = null,
    val image: String? = null,
    val finish: String = "",
    val condition: String = "",
    val language: String = "",
    @SerialName("unit_price") val unitPrice: String? = null,
    val currency: String = "EUR",
    val total: String? = null,
)

@Serializable
data class ItemPageOut(val items: List<ItemOut>, val total: Int, val page: Int, @SerialName("page_size") val pageSize: Int)

@Serializable
data class GameValueOut(
    @SerialName("game_id") val gameId: String,
    val total: String,
    val quantity: Int,
    val currency: String = "EUR",
    // Cards with and without a price.
    val priced: Int = 0,
    val unpriced: Int = 0,
)

@Serializable
data class CurrencyTotalOut(val currency: String, val total: String)

@Serializable
data class ValueOut(
    val currency: String = "EUR",
    val total: String,
    val quantity: Int,
    val games: List<GameValueOut> = emptyList(),
    // Total per currency (games priced in another one are never added up).
    val totals: List<CurrencyTotalOut> = emptyList(),
)

@Serializable
data class AdjustOut(val item: ItemOut, @SerialName("transaction_id") val transactionId: Int)

@Serializable
data class CardSummaryOut(
    val id: Int,
    @SerialName("game_id") val gameId: String,
    val name: String,
    val translation: String? = null,
    val colors: List<String>,
    @SerialName("printing_count") val printingCount: Int,
    val image: String? = null,
    // Printing whose image is shown: the card opens on it (servers 0.6+).
    @SerialName("printing_id") val printingId: Int? = null,
    // Of that printing (servers 0.10+).
    @SerialName("back_image") val backImage: String? = null,
    val rarity: String? = null,
    @SerialName("rarity_code") val rarityCode: String? = null,
    val orientation: String = "portrait",
    @SerialName("price_min") val priceMin: String? = null,
    @SerialName("price_max") val priceMax: String? = null,
    val currency: String? = null,
    val set: SetOut? = null,
    @SerialName("collector_number") val collectorNumber: String? = null,
    // Copies the user owns (servers 0.25+).
    @SerialName("owned_copies") val ownedCopies: Int = 0,
)

@Serializable
data class CardPageOut(val items: List<CardSummaryOut>, val total: Int, val page: Int = 1)

@Serializable
data class CardOut(
    val id: Int,
    @SerialName("game_id") val gameId: String,
    val name: String,
    val translation: String? = null,
    val colors: List<String>,
    // Printing the catalog shows for the card (servers 0.6+).
    @SerialName("default_printing_id") val defaultPrintingId: Int? = null,
    val printings: List<PrintingOut>,
    // Rules text, types, stats, legality: per game (see the web's Attributes).
    val attributes: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class ErrorOut(val detail: kotlinx.serialization.json.JsonElement? = null)

/** A shopping list, for every account (servers 0.33+; before, Decks module only): the
 * user's own list, or one made on the web from a deck or a followed set. Ticked while
 * buying; ticking does not change the collection. */
@Serializable
data class ShoppingListOut(
    val id: Int,
    val name: String,
    // "deck", "binder" (a followed set), or null: the user's own list (servers 0.33+).
    val source: String? = null,
    @SerialName("deck_id") val deckId: Int? = null,
    @SerialName("binder_id") val binderId: Int? = null,
    @SerialName("game_id") val gameId: String,
    @SerialName("created_at") val createdAt: String,
    // Copies to get, and those ticked as bought.
    val copies: Int,
    val bought: Int,
    val items: List<ShoppingItemOut> = emptyList(),
) {
    val own get() = source == null

    val complete get() = copies > 0 && bought >= copies

    /** Item [itemId] with [count] copies bought, the others as they are. */
    fun withBought(itemId: Int, count: Int) = withItems(items.map { if (it.id == itemId) it.withBought(count) else it })

    /** Only item [itemId] as [answer] has it: an answer about one item never undoes newer
     * ticks of the others still on their way. */
    fun withItemOf(answer: ShoppingListOut, itemId: Int): ShoppingListOut {
        val fresh = answer.items.firstOrNull { it.id == itemId } ?: return this
        return withItems(items.map { if (it.id == itemId) fresh else it })
    }

    private fun withItems(next: List<ShoppingItemOut>) = copy(items = next, bought = next.sumOf { it.boughtCount })
}

@Serializable
data class ShoppingItemOut(
    val id: Int,
    @SerialName("card_id") val cardId: Int? = null,
    @SerialName("printing_id") val printingId: Int? = null,
    val name: String,
    // Name in the account's language, when it differs.
    val translation: String? = null,
    @SerialName("set_code") val setCode: String? = null,
    @SerialName("collector_number") val collectorNumber: String? = null,
    // Accepted editions, empty: any (servers 0.33+; before, only the fields above).
    val editions: List<ShoppingEditionOut> = emptyList(),
    // Copies must be in this language / finish (followed sets); null: any.
    val language: String? = null,
    val finish: String? = null,
    val quantity: Int,
    // All copies bought; servers before 0.31 send only this.
    val bought: Boolean,
    // Added by hand to a deck's or a set's list (goes at its next update).
    val manual: Boolean = false,
    // Copies ticked as bought, one box per copy.
    @SerialName("bought_count") private val boughtCopies: Int? = null,
) {
    val boughtCount get() = boughtCopies ?: if (bought) quantity else 0

    /** "M10 146 / 2X2 117", empty for any edition. */
    val editionsLabel: String
        get() = if (editions.isNotEmpty()) {
            editions.map { listOfNotNull(it.setCode, it.collectorNumber).joinToString(" ") }.filter { it.isNotEmpty() }.joinToString(" / ")
        } else {
            listOfNotNull(setCode, collectorNumber).joinToString(" ")
        }

    fun withBought(count: Int) = copy(bought = count >= quantity, boughtCopies = count)
}

@Serializable
data class ShoppingEditionOut(
    @SerialName("printing_id") val printingId: Int? = null,
    @SerialName("set_code") val setCode: String? = null,
    @SerialName("collector_number") val collectorNumber: String? = null,
)

/** Fields left null are not changed. */
@Serializable
data class ShoppingItemIn(
    @SerialName("bought_count") val boughtCount: Int? = null,
    // All copies bought, for servers before 0.31 (they ignore `bought_count`).
    val bought: Boolean? = null,
    // Copies wanted, and the accepted editions (empty: any edition).
    val quantity: Int? = null,
    @SerialName("printing_ids") val printingIds: List<Int>? = null,
)

@Serializable
data class ShoppingListIn(val name: String, @SerialName("game_id") val gameId: String)

@Serializable
data class ShoppingListRenameIn(val name: String)

@Serializable
data class ShoppingItemAddIn(
    @SerialName("card_id") val cardId: Int,
    val quantity: Int = 1,
    @SerialName("printing_ids") val printingIds: List<Int> = emptyList(),
)

/** Answer of "Create / Update shopping list" from a deck or a followed set. */
@Serializable
data class ShoppingSyncOut(val status: String, val list: ShoppingListOut? = null)
