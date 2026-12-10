package fr.zukan.app.scan

import fr.zukan.app.data.OcrLineIn

/**
 * Decides when the camera sees one card steadily enough to ask the server.
 *
 * Text read from successive frames is compared as sets of normalized words; a frame is
 * "stable" once [framesNeeded] frames in a row are similar. The same card is not sent
 * twice until something clearly different has been seen.
 *
 * Glare on holo and reverse holo cards changes much of the text from frame to frame: a
 * frame also counts as the same card when it shares the collector number ("022/132") with
 * any of the last [WINDOW] frames, and a frame where glare hid that number neither counts
 * nor breaks the run. A steady card whose number was not read yet waits a few frames
 * ([NUMBER_WAIT]) for a frame that has it, the most telling line.
 *
 * Magic cards since 2023 print no "/" number ("0237 U"), and their small rules text reads
 * differently from frame to frame: frames with the same top lines (name, type line) are
 * the same card too, else the card took some 8 s to be found steady.
 *
 * "The same card" as the one sent is told by its collector number, else by its top lines
 * (the name: lines come sorted top to bottom), never by the whole text: two cards of one set
 * share most of the small print (set code, © line, rarity), and the next card stayed blocked
 * as "already sent" until a frame happened to read enough of its own text. The card sent is
 * forgotten once nothing is in view for a few frames ([FORGET_EMPTY]).
 */
class ScanStabilizer(
    private val framesNeeded: Int = 3,
    private val similar: Double = 0.6,
    private val minWords: Int = 2,
) {
    private val window = ArrayDeque<Set<String>>()
    // Words of each frame's top lines, alongside [window].
    private val tops = ArrayDeque<Set<String>>()
    private var streak = 0
    private var waited = 0
    private var lastSent: Set<String> = emptySet()
    private var lastSentTop: Set<String> = emptySet()
    private var empty = 0

    /** Why the last frame offered was not sent (null: it was), for the debug log. */
    var hold: Hold? = null
        private set

    enum class Hold { NO_TEXT, NOT_STEADY, SAME_AS_SENT, WAITING_NUMBER }

    /** Returns true when this frame should be identified. */
    fun offer(lines: List<String>): Boolean {
        val words = words(lines)
        if (words.size < minWords) {
            hold = Hold.NO_TEXT
            streak = 0
            waited = 0
            window.clear()
            tops.clear()
            // The card was taken away: the same one shown again is sent again.
            if (++empty >= FORGET_EMPTY) forgetSent()
            return false
        }
        empty = 0
        val top = words(lines.take(TOP_LINES))
        val numbers = numbers(words)
        val seen = window.flatMapTo(HashSet(), ::numbers)
        // Another collector number: another card, older frames no longer count.
        val otherCard = numbers.isNotEmpty() && seen.isNotEmpty() && numbers.none { it in seen }
        if (otherCard) {
            window.clear()
            tops.clear()
        }
        // Similar to any recent frame: glare flicker on one frame does not break the run.
        val sameCard = window.isNotEmpty() && (
            numbers.any { it in seen } ||
                window.any { jaccard(words, it) >= similar } ||
                (top.size >= minWords && tops.any { jaccard(top, it) >= similar })
            )
        streak = when {
            sameCard -> streak + 1
            // Glare hid the number of the card seen so far: this frame neither counts nor
            // breaks the run.
            numbers.isEmpty() && seen.isNotEmpty() -> streak
            else -> 1
        }
        window.addLast(words)
        tops.addLast(top)
        while (window.size > WINDOW) window.removeFirst()
        while (tops.size > WINDOW) tops.removeFirst()
        if (streak < framesNeeded) {
            hold = Hold.NOT_STEADY
            return false
        }
        if (lastSent.isNotEmpty() && sameCard(words, top)) {
            hold = Hold.SAME_AS_SENT
            return false
        }
        if (window.none(::hasNumber) && waited < NUMBER_WAIT) {
            waited++
            hold = Hold.WAITING_NUMBER
            return false
        }
        waited = 0
        hold = null
        lastSent = words
        lastSentTop = top
        return true
    }

    /** The card already sent: same collector number, else (no number to compare) the same
     * top lines. Another number is another card, whatever the rest of the text. */
    private fun sameCard(words: Set<String>, top: Set<String>): Boolean {
        if (hasNumber(words) && hasNumber(lastSent)) return sameNumber(words, lastSent)
        return jaccard(top, lastSentTop) >= similar
    }

    private fun forgetSent() {
        lastSent = emptySet()
        lastSentTop = emptySet()
    }

    /** Back to the camera after a result: the frames before it no longer count towards a
     * steady card (the next one starts its own run); the card sent is still known. */
    fun restart() {
        streak = 0
        waited = 0
        window.clear()
        tops.clear()
    }

    /** Forget the last card, e.g. when the user wants to scan the same card again. */
    fun reset() {
        forgetSent()
        empty = 0
        streak = 0
        waited = 0
        window.clear()
        tops.clear()
    }

    companion object {
        /** Frames compared with the current one. */
        const val WINDOW = 4
        /** Steady frames waited for the collector number before sending without it (games
         * that print none, Yu-Gi-Oh! or Sorcery, only wait this long). */
        const val NUMBER_WAIT = 3
        /** Lines from the top (the card's name) telling the card apart from another one. */
        const val TOP_LINES = 2
        /** Frames with nothing in view after which the card sent is forgotten (a few, so a
         * glare blink on the same card does not send it again). */
        const val FORGET_EMPTY = 4

        private val cjk = Regex("""[\p{IsHan}\p{IsHiragana}\p{IsKatakana}\p{IsHangul}]""")

        /** Normalized words; unspaced Japanese, Korean and Chinese text is cut into pairs
         * of characters, so one misread glyph does not change the whole line. Collector
         * numbers are added as read in the line, whether glued to the set code
         * ("FR032/159") or spaced ("032 / 159"). */
        fun words(lines: List<String>): Set<String> = (
            lines
                .flatMap { it.lowercase().split(Regex("""[^\p{L}\p{N}/]+""")) }
                .flatMap { if (it.length > 2 && cjk.containsMatchIn(it)) it.windowed(2) else listOf(it) }
                .filter { it.length >= 2 } +
                lines.flatMap { line -> numberInText.findAll(line).map { "${it.groupValues[1]}/${it.groupValues[2]}" } }
            ).toSet()

        private val number = Regex("""\d{1,3}/\d{2,3}""")
        private val numberInLine = Regex("""\d{1,3}\s*/\s*\d{2,3}""")
        private val numberInText = Regex("""(?<!\d)(\d{1,3})\s*/\s*(\d{2,3})(?!\d)""")

        fun hasNumber(words: Set<String>): Boolean = words.any { number.matches(it) }

        private fun numbers(words: Set<String>): List<String> = words.filter { number.matches(it) }

        fun sameNumber(a: Set<String>, b: Set<String>): Boolean =
            a.any { number.matches(it) && it in b }

        fun jaccard(a: Set<String>, b: Set<String>): Double {
            if (a.isEmpty() || b.isEmpty()) return 0.0
            return a.intersect(b).size.toDouble() / a.union(b).size
        }

        /** [lines], plus the collector number lines of the latest of [recent] frames that
         * read one, when [lines] has none (glare hid it in this frame). */
        fun withNumberLine(lines: List<OcrLineIn>, recent: List<List<OcrLineIn>>): List<OcrLineIn> {
            if (lines.any { numberInLine.containsMatchIn(it.text) }) return lines
            val found = recent.asReversed()
                .firstNotNullOfOrNull { frame -> frame.filter { numberInLine.containsMatchIn(it.text) }.ifEmpty { null } }
                ?: return lines
            return lines + found
        }
    }
}
