package fr.zukan.app

import fr.zukan.app.data.OcrScript
import fr.zukan.app.data.Settings
import fr.zukan.app.data.settingsChanges
import fr.zukan.app.log.Redact
import fr.zukan.app.log.ZLog
import fr.zukan.app.log.ZTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The log never carries secrets or personal data (docs/android-logging.md). */
class LoggingTest {
    private val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIyIiwicm9sZSI6ImFkbWluIn0.c2lnbmF0dXJlLXZhbHVl"

    @Test
    fun headersAndBearerTokens() {
        assertEquals("Authorization: <redacted>", Redact.text("Authorization: Bearer abc.def"))
        assertEquals("Cookie: <redacted>", Redact.text("Cookie: sid=42; theme=dark"))
        assertEquals("sent Bearer <redacted> again", Redact.text("sent Bearer abcDEF123-_.~ again"))
    }

    @Test
    fun jsonWebTokensAnywhere() {
        val out = Redact.text("answer {\"detail\": \"bad\", \"x\": \"$jwt\"}")
        assertFalse(out.contains("eyJ"))
        assertTrue(out.contains("<jwt>"))
    }

    @Test
    fun secretKeysInJsonAndForms() {
        val json = Redact.text("""{"access_token":"a1","refresh_token": "r2","password":"hunter2","username":"bob"}""")
        listOf("a1", "r2", "hunter2").forEach { assertFalse(json, json.contains(it)) }
        // Not a secret: kept.
        assertTrue(json.contains("bob"))
        val form = Redact.text("grant=refresh&client_secret=s3cr3t&api_key=k3y&code=xyz")
        listOf("s3cr3t", "k3y", "xyz").forEach { assertFalse(form, form.contains(it)) }
    }

    @Test
    fun serverAddressesQueriesAndEmails() {
        assertEquals(
            "failed: https://<server>/api/cards?<query>",
            Redact.text("failed: https://zukan.example.org:8443/api/cards?q=pikachu&page=2"),
        )
        assertEquals("Unable to resolve host \"<server>\": No address", Redact.text("Unable to resolve host \"zukan.lan\": No address"))
        assertEquals("account <email> saved", Redact.text("account alice.b+tcg@example.com saved"))
    }

    @Test
    fun ordinaryLinesUnchanged() {
        listOf(
            "GET /api/collection → 200 took=39ms size=812",
            "identify #4 answer: read name=\"Pikachu\" set=SV4 number=057 candidates=2",
            "pictures=25 memory=12 disk=8 network=5 failed=0",
            "home load: client=12 stock=0 reload=1",
        ).forEach { assertEquals(it, Redact.text(it)) }
    }

    @Test
    fun tagsFitLogcat() {
        // Android refuses tags over 23 characters on old versions; all start with "Zukan.".
        listOf(ZTag.APP, ZTag.API, ZTag.AUTH, ZTag.OCR, ZTag.DATABASE, ZTag.CACHE, ZTag.SYNC, ZTag.STOCK, ZTag.UI, ZTag.PERF, ZTag.ERROR)
            .forEach { assertTrue(it, it.length <= 23 && it.startsWith("Zukan.")) }
    }

    @Test
    fun loggingOnTheJvmDoesNotThrow() {
        // Unit tests run the debug variant, where android.util.Log is a throwing stub.
        ZLog.d(ZTag.UI) { "test" }
        ZLog.w(ZTag.ERROR, "test", IllegalStateException("x"))
        assertEquals(3, ZLog.time("test") { 1 + 2 })
    }

    @Test
    fun settingsChangesNameFieldsNotTheServer() {
        val old = Settings(serverUrl = "https://a.example", theme = "system")
        val new = old.copy(serverUrl = "https://b.example", theme = "dark", script = OcrScript.JAPANESE)
        assertEquals(listOf("serverUrl=changed", "script=JAPANESE", "theme=dark"), settingsChanges(old, new))
        assertEquals(emptyList<String>(), settingsChanges(old, old))
    }
}
