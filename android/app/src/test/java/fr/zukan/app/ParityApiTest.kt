package fr.zukan.app

import fr.zukan.app.data.ApiClient
import fr.zukan.app.data.BinderIn
import fr.zukan.app.data.DeckAllocationIn
import fr.zukan.app.data.DeckCardIn
import fr.zukan.app.data.PasswordChangeIn
import fr.zukan.app.data.SettingsIn
import fr.zukan.app.data.ShoppingItemAddIn
import fr.zukan.app.data.ShoppingItemIn
import fr.zukan.app.data.ShoppingListIn
import fr.zukan.app.data.TokenSessions
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Calls of the screens the web had first (Android 0.22): what is sent, what is read. */
class ParityApiTest {
    private val server = MockWebServer()
    private val store = TokenSessions(null)

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    private fun api() = ApiClient(server.url("/").toString(), store) {}.api

    private fun json(body: String, code: Int = 200) =
        server.enqueue(MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build())

    private val list = """{"id":3,"name":"Burn","game_id":"mtg","created_at":"2026-12-01T10:00:00Z","copies":1,"bought":0,"items":[]}"""

    @Test
    fun shoppingEdits() = runTest {
        val api = api()
        json(list)
        api.createShoppingList(ShoppingListIn("Burn", "mtg"))
        assertEquals("""{"name":"Burn","game_id":"mtg"}""", server.takeRequest().body?.utf8())

        json(list)
        api.addShoppingItem(3, ShoppingItemAddIn(1, 2, listOf(9)))
        server.takeRequest().let {
            assertEquals("/api/shopping-lists/3/items", it.url.encodedPath)
            assertEquals("""{"card_id":1,"quantity":2,"printing_ids":[9]}""", it.body?.utf8())
        }

        // Only the field changed is sent: copies, or editions (none: any edition).
        json(list)
        api.updateShoppingItem(3, 7, ShoppingItemIn(quantity = 3))
        assertEquals("""{"quantity":3}""", server.takeRequest().body?.utf8())
        json(list)
        api.updateShoppingItem(3, 7, ShoppingItemIn(printingIds = emptyList()))
        assertEquals("""{"printing_ids":[]}""", server.takeRequest().body?.utf8())

        json(list)
        api.removeShoppingItem(3, 7)
        server.takeRequest().let {
            assertEquals("DELETE", it.method)
            assertEquals("/api/shopping-lists/3/items/7", it.url.encodedPath)
        }
    }

    @Test
    fun cardSearchFilters() = runTest {
        json("""{"items":[],"total":0,"page":1}""")
        api().searchCards("bolt", "mtg", attrs = listOf("types:Instant"), colorMode = "exact", owned = true, sort = "number", order = "desc", colors = listOf("R"))
        val url = server.takeRequest().url
        assertEquals("types:Instant", url.queryParameter("attr"))
        assertEquals("exact", url.queryParameter("color_mode"))
        assertEquals("true", url.queryParameter("owned"))
        assertEquals("number", url.queryParameter("sort"))
        assertEquals("desc", url.queryParameter("order"))
    }

    @Test
    fun binderFilterCleared() = runTest {
        val binder = """{"id":2,"game_id":"pokemon","set":{"id":5,"code":"SV1","name":"Scarlet"},"owned":1,"total":3}"""
        json(binder)
        api().followSet(BinderIn(5, language = "ja"))
        assertEquals("""{"set_id":5,"language":"ja"}""", server.takeRequest().body?.utf8())
        // Null clears a filter: sent as null, not left out.
        json(binder)
        api().updateBinder(2, JsonObject(mapOf("language" to JsonNull, "finish" to JsonPrimitive("holo"))))
        assertEquals("""{"language":null,"finish":"holo"}""", server.takeRequest().body?.utf8())
    }

    @Test
    fun deckChanges() = runTest {
        val detail = """{"deck":{"id":1,"game_id":"mtg","name":"Burn","format":"modern","card_count":4},"entries":[]}"""
        json(detail)
        api().setDeckCard(1, DeckCardIn(10, null, null, 1, add = true))
        server.takeRequest().let {
            assertEquals("PUT", it.method)
            assertEquals("""{"card_id":10,"quantity":1,"add":true}""", it.body?.utf8())
        }
        json(detail)
        api().allocate(1, DeckAllocationIn(10, 1, 33))
        assertEquals("""{"card_id":10,"quantity":1,"item_id":33}""", server.takeRequest().body?.utf8())
    }

    @Test
    fun accountChanges() = runTest {
        val me = """{"id":1,"username":"ana","role":"user","modules":["decks"],"available_modules":["decks","binder"],"has_password":false,"sso":false}"""
        json(me)
        val out = api().updateMe(SettingsIn(modules = listOf("decks")))
        assertEquals("""{"modules":["decks"]}""", server.takeRequest().body?.utf8())
        assertEquals(listOf("decks", "binder"), out.availableModules)
        assertTrue(!out.hasPassword)
        // No current password yet: only the new one.
        server.enqueue(MockResponse.Builder().code(204).build())
        api().changePassword(PasswordChangeIn(null, "longenough"))
        assertEquals("""{"new_password":"longenough"}""", server.takeRequest().body?.utf8())
    }
}
