package fr.zukan.app.data

import kotlinx.serialization.json.JsonObject
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

interface ZukanApi {
    @GET("api/shopping-lists")
    suspend fun shoppingLists(): List<ShoppingListOut>

    @GET("api/shopping-lists/{id}")
    suspend fun shoppingList(@Path("id") id: Int): ShoppingListOut

    @PATCH("api/shopping-lists/{id}/items/{item}")
    suspend fun updateShoppingItem(@Path("id") id: Int, @Path("item") itemId: Int, @Body body: ShoppingItemIn): ShoppingListOut

    @DELETE("api/shopping-lists/{id}")
    suspend fun deleteShoppingList(@Path("id") id: Int)

    @POST("api/shopping-lists")
    suspend fun createShoppingList(@Body body: ShoppingListIn): ShoppingListOut

    @PATCH("api/shopping-lists/{id}")
    suspend fun renameShoppingList(@Path("id") id: Int, @Body body: ShoppingListRenameIn): ShoppingListOut

    @POST("api/shopping-lists/{id}/items")
    suspend fun addShoppingItem(@Path("id") id: Int, @Body body: ShoppingItemAddIn): ShoppingListOut

    @DELETE("api/shopping-lists/{id}/items/{item}")
    suspend fun removeShoppingItem(@Path("id") id: Int, @Path("item") itemId: Int): ShoppingListOut

    /** txt, md or pdf. */
    @Streaming
    @GET("api/shopping-lists/{id}/download")
    suspend fun downloadShoppingList(@Path("id") id: Int, @Query("format") format: String): ResponseBody

    @GET("api/health")
    suspend fun health(): HealthOut

    @GET("api/app/android")
    suspend fun androidRelease(): AndroidReleaseOut

    @GET("api/auth/providers")
    suspend fun providers(): ProvidersOut

    @POST("api/auth/login")
    suspend fun login(@Body body: LoginIn): TokenOut

    @POST("api/auth/refresh")
    suspend fun refresh(@Body body: RefreshIn): TokenOut

    @POST("api/auth/logout")
    suspend fun logout(@Body body: RefreshIn)

    @POST("api/auth/oidc/{provider}/exchange")
    suspend fun exchange(@Path("provider") provider: String, @Body body: OidcExchangeIn): TokenOut

    @GET("api/auth/me")
    suspend fun me(): MeOut

    @PATCH("api/auth/me")
    suspend fun updateMe(@Body body: SettingsIn): MeOut

    /** For fields where null means something (`catalog_games: null`: every game). */
    @PATCH("api/auth/me")
    suspend fun updateMeJson(@Body body: JsonObject): MeOut

    /** `{"email": null}` removes it; `current_password` when the account has one. */
    @POST("api/auth/email")
    suspend fun changeEmail(@Body body: JsonObject): MeOut

    @POST("api/auth/password")
    suspend fun changePassword(@Body body: PasswordChangeIn)

    @GET("api/games")
    suspend fun games(): List<GameOut>

    /** Attribute filters of a game: name -> values ("type" -> ["Creature", ...]). */
    @GET("api/games/{game}/filters")
    suspend fun gameFilters(@Path("game") game: String): Map<String, List<String>>

    @POST("api/scan/identify")
    suspend fun identify(@Body body: IdentifyIn): IdentifyOut

    @POST("api/collection/adjust")
    suspend fun adjust(@Body body: AdjustIn): AdjustOut

    @POST("api/collection/transactions/{id}/undo")
    suspend fun undo(@Path("id") transactionId: Int): ItemOut

    @GET("api/cards")
    suspend fun searchCards(
        @Query("q") query: String?,
        @Query("game") game: String?,
        @Query("set_id") setId: Int? = null,
        @Query("color") colors: List<String>? = null,
        @Query("lang") lang: String? = null,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 30,
        // "name=value" pairs (game filters).
        @Query("attr") attrs: List<String>? = null,
        @Query("color_mode") colorMode: String? = null,
        @Query("owned") owned: Boolean? = null,
        // relevance, name or number; asc or desc.
        @Query("sort") sort: String? = null,
        @Query("order") order: String? = null,
    ): CardPageOut

    @GET("api/games/{game}/sets")
    suspend fun sets(@Path("game") game: String): List<SetOut>

    @GET("api/collection")
    suspend fun collection(
        @Query("game") game: String? = null,
        @Query("q") query: String? = null,
        @Query("set_id") setId: Int? = null,
        @Query("color") colors: List<String>? = null,
        @Query("color_mode") colorMode: String = "include",
        @Query("finish") finish: String? = null,
        @Query("condition") condition: String? = null,
        @Query("language") language: String? = null,
        @Query("sort") sort: String = "name",
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 50,
    ): ItemPageOut

    @GET("api/collection/value")
    suspend fun collectionValue(): ValueOut

    @Streaming
    @GET("api/collection/export.csv")
    suspend fun exportCsv(@Query("game") game: String? = null): ResponseBody

    @GET("api/cards/{id}")
    suspend fun card(@Path("id") cardId: Int): CardOut

    @GET("api/cards/{id}/printings")
    suspend fun printings(@Path("id") cardId: Int, @Query("q") query: String, @Query("limit") limit: Int = 50): List<PrintingOut>

    @GET("api/printings/{id}/prices")
    suspend fun priceHistory(@Path("id") printingId: Int, @Query("days") days: Int = 365): List<PriceHistoryOut>

    @GET("api/printings/{id}/neighbors")
    suspend fun neighbors(@Path("id") printingId: Int): NeighborsOut

    // ---- Overview / Finance ----

    @GET("api/collection/transactions")
    suspend fun transactions(@Query("limit") limit: Int = 20): List<TransactionOut>

    /** d1, d7 or d30. */
    @GET("api/collection/movers")
    suspend fun movers(@Query("period") period: String = "d7", @Query("limit") limit: Int = 5): MoversOut

    @GET("api/collection/value/history")
    suspend fun valueHistory(@Query("game") game: String? = null, @Query("days") days: Int = 365): ValueHistoryOut

    @GET("api/collection/finance")
    suspend fun finance(@Query("game") game: String? = null): FinanceOut

    // ---- Binder ----

    @GET("api/binder")
    suspend fun binders(): List<BinderOut>

    @POST("api/binder")
    suspend fun followSet(@Body body: BinderIn): BinderOut

    /** `language` / `finish`: null for any (sent as null, not left out). */
    @PATCH("api/binder/{id}")
    suspend fun updateBinder(@Path("id") id: Int, @Body body: JsonObject): BinderOut

    @DELETE("api/binder/{id}")
    suspend fun unfollowSet(@Path("id") id: Int)

    @GET("api/binder/{id}")
    suspend fun binder(@Path("id") id: Int): BinderDetailOut

    @POST("api/binder/{id}/shopping-list")
    suspend fun binderShoppingList(@Path("id") id: Int): ShoppingSyncOut

    // ---- Decks ----

    @GET("api/decks/formats")
    suspend fun deckFormats(): List<DeckGameOut>

    @GET("api/decks")
    suspend fun decks(): List<DeckOut>

    @POST("api/decks")
    suspend fun createDeck(@Body body: DeckIn): DeckDetailOut

    @GET("api/decks/{id}")
    suspend fun deck(@Path("id") id: Int): DeckDetailOut

    @PATCH("api/decks/{id}")
    suspend fun updateDeck(@Path("id") id: Int, @Body body: DeckUpdateIn): DeckDetailOut

    @DELETE("api/decks/{id}")
    suspend fun deleteDeck(@Path("id") id: Int)

    @PUT("api/decks/{id}/cards")
    suspend fun setDeckCard(@Path("id") id: Int, @Body body: DeckCardIn): DeckDetailOut

    @POST("api/decks/{id}/cards/move")
    suspend fun moveDeckLine(@Path("id") id: Int, @Body body: DeckLineMoveIn): DeckDetailOut

    @POST("api/decks/{id}/allocate")
    suspend fun allocate(@Path("id") id: Int, @Body body: DeckAllocationIn): DeckDetailOut

    @POST("api/decks/{id}/release")
    suspend fun release(@Path("id") id: Int, @Body body: DeckAllocationIn): DeckDetailOut

    @GET("api/decks/{id}/cards/{card}/items")
    suspend fun deckCardItems(@Path("id") id: Int, @Path("card") cardId: Int): List<DeckItemOut>

    @GET("api/decks/{id}/cards/{card}/printings")
    suspend fun deckCardPrintings(@Path("id") id: Int, @Path("card") cardId: Int): List<DeckPrintingOut>

    @GET("api/decks/{id}/export")
    suspend fun exportDeck(@Path("id") id: Int, @Query("sets") sets: Boolean = false): DeckExportOut

    @POST("api/decks/{id}/shopping-list")
    suspend fun deckShoppingList(@Path("id") id: Int): ShoppingSyncOut

    @POST("api/decks/import/preview")
    suspend fun previewDeckImport(@Body body: DeckImportPreviewIn): DeckImportPreviewOut

    @POST("api/decks/{id}/import")
    suspend fun importDeck(@Path("id") id: Int, @Body body: DeckImportIn): DeckDetailOut
}
