package fr.zukan.app.log

/**
 * Removes secrets and personal data from a log line, in every build. A safety net: callers
 * still never pass tokens, passwords or typed text on purpose.
 */
object Redact {
    private val rules: List<Pair<Regex, String>> = listOf(
        // Authorization / cookie headers, as text.
        Regex("""(?i)\b(authorization|proxy-authorization|cookie|set-cookie)\s*[:=]\s*[^\n]*""") to "$1: <redacted>",
        Regex("""(?i)\bbearer\s+[A-Za-z0-9._~+/=-]+""") to "Bearer <redacted>",
        // JSON Web Tokens (access, refresh and identity tokens).
        Regex("""eyJ[A-Za-z0-9_-]{5,}\.[A-Za-z0-9_-]{5,}\.[A-Za-z0-9_-]*""") to "<jwt>",
        // key=value or "key": "value" pairs naming a secret.
        Regex(
            """(?i)("?\b(?:access_token|refresh_token|id_token|token|password|passwd|secret|client_secret|api_key|apikey|code|nonce|sessionid)\b"?\s*[:=]\s*)("[^"]*"|[^\s,&}"]+)""",
        ) to "$1<redacted>",
        // Server addresses (the log may be shared) and query strings (typed searches).
        Regex("""(?i)\b(https?|wss?)://[^\s/"'<>]+""") to "$1://<server>",
        Regex("""(/[^\s?"]*)\?[^\s"']*""") to "$1?<query>",
        Regex("""(?i)(\bhost\s+")[^"]+(")""") to "$1<server>$2",
        // E-mail addresses.
        Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""") to "<email>",
    )

    fun text(input: String): String = rules.fold(input) { s, (regex, replacement) -> regex.replace(s, replacement) }
}
