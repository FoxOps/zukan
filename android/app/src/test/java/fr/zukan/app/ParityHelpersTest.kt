package fr.zukan.app

import fr.zukan.app.data.BinderRowOut
import fr.zukan.app.data.DeckDetailOut
import fr.zukan.app.data.DeckOut
import fr.zukan.app.data.PriceHistoryOut
import fr.zukan.app.data.ValuePointOut
import fr.zukan.app.data.json
import fr.zukan.app.ui.ChartBounds
import fr.zukan.app.ui.ChartSeries
import fr.zukan.app.ui.Legal
import fr.zukan.app.ui.SearchQuery
import fr.zukan.app.ui.attributeLabel
import fr.zukan.app.ui.binderRows
import fr.zukan.app.ui.deckBlocks
import fr.zukan.app.ui.fileSafe
import fr.zukan.app.ui.formatName
import fr.zukan.app.ui.inlineText
import fr.zukan.app.ui.knownPoints
import fr.zukan.app.ui.lastDays
import fr.zukan.app.ui.legalities
import fr.zukan.app.ui.percentChange
import fr.zukan.app.ui.priceSeries
import fr.zukan.app.ui.shownAttributes
import fr.zukan.app.ui.valueChange
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Helpers of the screens the web had first (Android 0.22). */
class ParityHelpersTest {
    private fun obj(text: String): JsonObject = json.parseToJsonElement(text).jsonObject

    @Test
    fun legalityPerGame() {
        // Magic / Lorcana words, Pokémon booleans, Yu-Gi-Oh! ban lists (left out = legal).
        assertEquals(
            listOf("modern" to Legal.LEGAL, "legacy" to Legal.BANNED, "vintage" to Legal.RESTRICTED, "standard" to Legal.OUT),
            legalities(obj("""{"legalities":{"modern":"legal","legacy":"banned","vintage":"restricted","standard":"not_legal"}}""")),
        )
        assertEquals(listOf("standard" to Legal.LEGAL, "expanded" to Legal.OUT), legalities(obj("""{"legal":{"standard":true,"expanded":false}}""")))
        assertEquals(
            listOf("tcg" to Legal.BANNED, "ocg" to Legal.RESTRICTED, "goat" to Legal.LEGAL),
            legalities(obj("""{"banlist":{"tcg":"Forbidden","ocg":"Semi-Limited"}}""")),
        )
        assertEquals("TCG", formatName("tcg"))
        assertEquals("Pauper Commander", formatName("paupercommander"))
        assertEquals("Pauper commander", formatName("pauper_commander"))
    }

    @Test
    fun attributesShown() {
        val shown = shownAttributes(
            obj("""{"oracle_text":"Deal 3","oracle_text_symbols":"{R}: Deal 3","scryfall_id":"x","legalities":{},"hp":"","types":[],"power":"3"}"""),
        )
        // The symbol text in place of the plain one; hidden, legality and empty fields left out.
        assertEquals(listOf("oracle_text", "power"), shown.map { it.first })
        assertEquals("{R}: Deal 3", inlineText(shown[0].second))
        assertEquals("Fire, Colorless", inlineText(json.parseToJsonElement("""["Fire","Colorless"]""")))
        assertEquals("Power 3 · Toughness 2", inlineText(obj("""{"power":"3","toughness":"2","loyalty":null}""")))
        assertEquals("Hit points", attributeLabel("hit_points"))
        assertEquals("Trainer Type", attributeLabel("trainerType"))
    }

    @Test
    fun chartBounds() {
        val day = LocalDate.of(2026, 12, 1)
        val bounds = ChartBounds.of(listOf(ChartSeries("a", listOf(day to 2.0, day.plusDays(10) to 4.0))))!!
        assertEquals(0f, bounds.x(day))
        assertEquals(1f, bounds.x(day.plusDays(10)))
        assertEquals(0.5f, bounds.y(3.0))
        // One flat value: some room above and below, the line in the middle.
        val flat = ChartBounds.of(listOf(ChartSeries("b", listOf(day to 5.0))))!!
        assertEquals(0.5f, flat.y(5.0))
        assertNull(ChartBounds.of(listOf(ChartSeries("c", emptyList()))))
    }

    @Test
    fun priceLines() {
        val today = LocalDate.now()
        val history = listOf(
            PriceHistoryOut(today.minusDays(400).toString(), "nonfoil", "cardmarket", "EUR", "1.00"),
            PriceHistoryOut(today.minusDays(10).toString(), "nonfoil", "cardmarket", "EUR", "2.00"),
            PriceHistoryOut(today.minusDays(10).toString(), "foil", "cardmarket", "EUR", "5.00"),
            PriceHistoryOut(today.minusDays(10).toString(), "nonfoil", "tcgplayer", "USD", "3.00"),
            PriceHistoryOut(today.toString(), "nonfoil", "cardmarket", "EUR", null),
        )
        val year = priceSeries(history, "cardmarket", null, { it.uppercase() }, 365)
        assertEquals(listOf("NONFOIL", "FOIL"), year.map { it.name })
        assertEquals(listOf(2.0), year[0].points.map { it.second })
        val all = priceSeries(history, "cardmarket", "nonfoil", { it }, null)
        assertEquals(listOf(listOf(1.0, 2.0)), all.map { s -> s.points.map { it.second } })
    }

    @Test
    fun valueHistory() {
        val points = listOf(ValuePointOut("2026-11-01", "0"), ValuePointOut("2026-11-02", "10.00"), ValuePointOut("2026-12-01", "12.50"))
        assertEquals(2, knownPoints(points).size)
        assertEquals("2.50", valueChange(points)!!.toPlainString())
        assertNull(valueChange(points.take(2)))
        // The last day and the 29 before it.
        assertEquals(listOf("2026-11-02", "2026-12-01"), lastDays(points, 30).map { it.date })
        assertEquals(listOf("2026-12-01"), lastDays(points, 29).map { it.date })
        assertEquals("+25 %", percentChange(10.0, 12.5))
        assertEquals("", percentChange(0.0, 3.0))
    }

    @Test
    fun binderTabsAndSearch() {
        fun row(n: String, name: String, q: Int) = BinderRowOut(printingId = n.toInt(), cardId = 1, collectorNumber = n, name = name, quantity = q)
        val rows = listOf(row("1", "Pikachu", 2), row("2", "Évoli", 0), row("3", "Salamèche", 0))
        assertEquals(listOf("1"), binderRows(rows, "owned", "").map { it.collectorNumber })
        assertEquals(listOf("2", "3"), binderRows(rows, "missing", "").map { it.collectorNumber })
        // Accents and case ignored, numbers searched too.
        assertEquals(listOf("2"), binderRows(rows, "all", "evoli").map { it.collectorNumber })
        assertEquals(listOf("3"), binderRows(rows, "all", "3 sala").map { it.collectorNumber })
    }

    @Test
    fun deckBlocksInOrder() {
        val detail = json.decodeFromString<DeckDetailOut>(
            """{"deck":{"id":1,"game_id":"mtg","name":"Burn","format":"modern","card_count":5},
               "groups":["Creature","Instant","Land"],
               "entries":[
                 {"card_id":1,"name":"Bolt","group":"Instant","requested":4,
                  "lines":[{"section":"main","printing_id":null,"quantity":3},{"section":"sideboard","printing_id":9,"quantity":1}]},
                 {"card_id":2,"name":"Mountain","group":"Land","requested":1,"lines":[{"section":"main","quantity":1}]},
                 {"card_id":3,"name":"Krenko","group":"Creature","requested":1,"lines":[{"section":"commander","quantity":1}]}]}""",
        )
        val blocks = deckBlocks(detail, listOf("main" to "Main deck", "sideboard" to "Sideboard")) { "[$it]" }
        // Main deck by type (empty groups gone), then the sideboard, then a section the format lacks.
        assertEquals(listOf("Instant", "Land", "sideboard", "commander"), blocks.map { it.key })
        assertEquals(listOf("[Instant]", "[Land]", "Sideboard", "commander"), blocks.map { it.title })
        assertEquals(listOf(3, 1), blocks[0].rows.map { it.line.quantity } + blocks[2].rows.map { it.line.quantity })
    }

    @Test
    fun searchFilters() {
        val q = SearchQuery(game = "mtg", attrs = mapOf("types" to "Creature"), sort = "number_asc")
        assertTrue(q.filtered)
        assertTrue(q.searching)
        assertEquals(listOf("types:Creature"), q.attrParams)
        assertNull(SearchQuery().attrParams)
        assertFalse(SearchQuery(text = "a").searching)
        assertTrue(SearchQuery(owned = true).filtered)
    }

    @Test
    fun deckDefaults() {
        // Older servers leave out the newer counts.
        val deck = json.decodeFromString<DeckOut>("""{"id":1,"game_id":"mtg","name":"x","format":"modern","card_count":0}""")
        assertEquals(0, deck.copies)
        assertNull(deck.value)
        assertEquals("My-deck", fileSafe("My deck!"))
        assertEquals("zukan", fileSafe("!!!"))
    }
}
