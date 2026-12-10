package fr.zukan.app

import fr.zukan.app.data.OcrLineIn
import fr.zukan.app.scan.ScanStabilizer
import org.junit.Assert.assertEquals
import org.junit.Test

class ScanStabilizerTest {
    private val elves = listOf("Elfes de Llanowar", "Créature : elfe et druide", "168/269 C", "DOM • FR")
    private val delver = listOf("Delver of Secrets", "Creature — Human Wizard", "51/264")

    private fun ScanStabilizer.run(vararg frames: List<String>) = frames.map { offer(it) }

    @Test
    fun sendsOnceAfterSteadyFrames() {
        val stabilizer = ScanStabilizer(framesNeeded = 3)
        assertEquals(listOf(false, false, true, false, false), stabilizer.run(elves, elves, elves, elves, elves))
    }

    @Test
    fun noisyFramesStillCountAsTheSameCard() {
        val noisy = listOf("Elfes de Llanowar", "Creature elfe et druide", "168/269 C")
        val stabilizer = ScanStabilizer(framesNeeded = 3)
        assertEquals(listOf(false, false, true), stabilizer.run(elves, noisy, elves))
    }

    @Test
    fun nextCardIsSentAndSameCardNeedsReset() {
        val stabilizer = ScanStabilizer(framesNeeded = 2)
        assertEquals(listOf(false, true, false, true), stabilizer.run(elves, elves, delver, delver))
        assertEquals(listOf(false, true), stabilizer.run(elves, elves))
        assertEquals(listOf(false, false), stabilizer.run(elves, elves)) // already sent
        stabilizer.reset()
        assertEquals(listOf(false, true), stabilizer.run(elves, elves))
    }

    @Test
    fun ignoresFramesWithoutText() {
        val stabilizer = ScanStabilizer(framesNeeded = 2)
        assertEquals(listOf(false, false, false), stabilizer.run(emptyList(), listOf("a"), emptyList()))
    }

    @Test
    fun asianLinesSurviveOneMisreadGlyph() {
        // Unspaced text: one wrong glyph changed the whole line when it was one word.
        val read = listOf("たねトロピウスHP110", "リーフドレイン 20", "SV1a 001/073")
        val misread = listOf("たねトロピワスHP110", "リーフドレイン 20", "SV1a 001/073")
        assertEquals(true, ScanStabilizer.jaccard(ScanStabilizer.words(read), ScanStabilizer.words(misread)) >= 0.6)
        val stabilizer = ScanStabilizer(framesNeeded = 3)
        assertEquals(listOf(false, false, true), stabilizer.run(read, misread, read))
    }

    @Test
    fun gluedAndSpacedNumbersCount() {
        // "JTG FR 032/159" read glued to the set code, or with spaces around the slash.
        assertEquals(true, ScanStabilizer.hasNumber(ScanStabilizer.words(listOf("Artikodin", "IJTGFR032/159"))))
        assertEquals(true, ScanStabilizer.hasNumber(ScanStabilizer.words(listOf("Artikodin", "JTG FR 032 / 159"))))
        assertEquals(false, ScanStabilizer.hasNumber(ScanStabilizer.words(listOf("Artikodin", "1032/1590"))))
        val clear = listOf("Artikodin", "PV 110", "Envol Glacial", "JTGFR032/159")
        val glare = listOf("Arti", "032 / 159")
        val stabilizer = ScanStabilizer(framesNeeded = 3)
        assertEquals(listOf(false, false, true), stabilizer.run(clear, glare, clear))
    }

    @Test
    fun glareFlickerWithoutNumberKeepsTheRun() {
        // Reverse holo: every other frame loses half its words, the number never read.
        val a = listOf("Artikodin", "PV 110", "Envol Glacial", "Blizzard 110", "faiblesse résistance retraite")
        val b = listOf("Artikodin", "PV 110", "Blizzard")
        val stabilizer = ScanStabilizer(framesNeeded = 3)
        // Sent once the number wait is over.
        assertEquals(true, stabilizer.run(a, b, a, b, a, b, a).any { it })
    }

    @Test
    fun glareKeepsTheSameCardWhenTheNumberStays() {
        val clear = listOf("Mega Camerupt ex", "HP 330", "Volcanic Burst 230", "I MEG EN 022/132")
        val glare = listOf("Mega Cam", "Volc", "022/132")
        val stabilizer = ScanStabilizer(framesNeeded = 3)
        assertEquals(listOf(false, false, true, false), stabilizer.run(clear, glare, clear, glare))
    }

    @Test
    fun glareHidingTheNumberDoesNotBreakTheRun() {
        // Reverse holo: the number line comes and goes, the rest of the text changes.
        val clear = listOf("Artikodin PV 120", "Rafale glacée 60", "I JTG FR 032/159")
        val glare = listOf("Artik", "glac 60")
        val stabilizer = ScanStabilizer(framesNeeded = 3)
        assertEquals(listOf(false, false, false, true), stabilizer.run(clear, glare, clear, clear))
    }

    @Test
    fun anotherNumberIsAnotherCard() {
        val articuno = listOf("Artikodin PV 120", "I JTG FR 032/159")
        val drifloon = listOf("Baudrive PV 70", "F 063/189")
        val stabilizer = ScanStabilizer(framesNeeded = 2)
        assertEquals(listOf(false, true, false, true), stabilizer.run(articuno, articuno, drifloon, drifloon))
    }

    @Test
    fun waitsAWhileForTheNumber() {
        val nameOnly = listOf("Surfer", "Supporter", "Draw cards until you have 5")
        val stabilizer = ScanStabilizer(framesNeeded = 2)
        val waited = List(ScanStabilizer.NUMBER_WAIT) { false }
        assertEquals(listOf(false) + waited + true, stabilizer.run(*Array(ScanStabilizer.NUMBER_WAIT + 2) { nameOnly }))
    }

    @Test
    fun numberLineTakenFromARecentFrame() {
        val now = listOf(OcrLineIn("Surfer", 0f, 0f))
        val earlier = listOf(OcrLineIn("Surfer", 0f, 0f), OcrLineIn("SSP EN 187/191", 0f, 0.95f))
        val sent = ScanStabilizer.withNumberLine(now, listOf(earlier, now))
        assertEquals(listOf("Surfer", "SSP EN 187/191"), sent.map { it.text })
        // Already there: unchanged.
        assertEquals(earlier, ScanStabilizer.withNumberLine(earlier, listOf(now)))
    }

    // Two modern Magic cards of one set: no "/" number, the small print is the same.
    private val flask = listOf("Bottle of Ink", "Artifact", "0015 U", "BRR • EN", "Illus. Jane Doe", "™ & © 2022 Wizards of the Coast")
    private val golem = listOf("Copper Golem", "Artifact Creature — Golem", "0016 U", "BRR • EN", "Illus. Jane Doe", "™ & © 2022 Wizards of the Coast")

    // Without a "/" number a steady card waits NUMBER_WAIT frames more: sent on the 5th.
    private val untilSent = listOf(false, false, false, false, true)

    @Test
    fun nextCardOfTheSameSetIsSent() {
        val stabilizer = ScanStabilizer(framesNeeded = 2)
        assertEquals(untilSent, stabilizer.run(flask, flask, flask, flask, flask))
        // Over 0.6 of the words shared with the card sent: that alone kept it from being sent.
        assertEquals(true, ScanStabilizer.jaccard(ScanStabilizer.words(flask), ScanStabilizer.words(golem)) >= 0.6)
        assertEquals(listOf(false, false, false, true), stabilizer.run(golem, golem, golem, golem))
        assertEquals(null, stabilizer.hold)
    }

    @Test
    fun sameCardLeftInViewIsNotSentAgain() {
        val stabilizer = ScanStabilizer(framesNeeded = 2)
        assertEquals(untilSent, stabilizer.run(flask, flask, flask, flask, flask))
        assertEquals(listOf(false, false, false), stabilizer.run(flask, flask, flask))
        assertEquals(ScanStabilizer.Hold.SAME_AS_SENT, stabilizer.hold)
    }

    @Test
    fun cardTakenAwayIsForgotten() {
        val stabilizer = ScanStabilizer(framesNeeded = 2)
        assertEquals(untilSent, stabilizer.run(flask, flask, flask, flask, flask))
        // A blink of glare does not forget it...
        assertEquals(listOf(false, false, false), stabilizer.run(emptyList(), flask, flask))
        // ...nothing in view for a while does.
        repeat(ScanStabilizer.FORGET_EMPTY) { stabilizer.offer(emptyList()) }
        assertEquals(untilSent, stabilizer.run(flask, flask, flask, flask, flask))
    }

    @Test
    fun noisyRulesTextOfAModernCardStillSteady() {
        // Reported video: ECL cards ("0237 U", no "/" number), small French rules text read
        // differently each frame, the name and type line the same: ~8 s before being sent.
        fun frame(vararg rules: String) =
            listOf("Voleuse neugle 1BG", "Créature : neugle et gredin") + rules + listOf("0237 U", "ECL • FR")
        val frames = listOf(
            frame("Quand cette créature arrive", "ciblez un joueur", "perd deux points"),
            frame("Ouand cete creature arive", "cibiez un jouer", "pard deux pnts"),
            frame("Quard cette créatare arrlve", "ciblez nn joueur", "perd dcux points"),
        )
        assertEquals(true, ScanStabilizer.jaccard(ScanStabilizer.words(frames[0]), ScanStabilizer.words(frames[1])) < 0.6)
        val stabilizer = ScanStabilizer(framesNeeded = 3)
        // Steady on the 3rd frame, then the number wait.
        assertEquals(listOf(false, false, false, false, false, true), stabilizer.run(*(frames + frames).toTypedArray()))
    }

    @Test
    fun nextCardBuildsItsOwnRun() {
        val stabilizer = ScanStabilizer(framesNeeded = 3)
        assertEquals(listOf(false, false, true), stabilizer.run(elves, elves, elves))
        stabilizer.restart()
        // Without the earlier frames' run, the next card's first frame is not sent at once.
        val half = listOf("Faucon estafette", "TLA • FR")
        assertEquals(listOf(false, false), stabilizer.run(half, half))
        // The card sent is still known.
        assertEquals(listOf(false, false, false), stabilizer.run(elves, elves, elves))
    }

    @Test
    fun anotherNumberIsSentEvenWithTheSameName() {
        val stabilizer = ScanStabilizer(framesNeeded = 2)
        assertEquals(listOf(false, true), stabilizer.run(elves, elves))
        val reprint = listOf("Elfes de Llanowar", "Créature : elfe et druide", "196/280 C", "M19 • FR")
        assertEquals(listOf(false, true), stabilizer.run(reprint, reprint))
    }
}
