package xyz.cmplx.recall

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.random.Random

class RoundsTest {
    private val today = LocalDate.parse("2026-11-17")
    private fun d(s: String) = LocalDate.parse(s)

    private fun card(
        id: String, deck: String = "maths", type: String = "self", box: Int = 1,
        due: String = "2026-11-17", flagged: Boolean = false,
    ) = Card(id = id, deck = deck, type = type, prompt = id, state = CardState(box, d(due), flagged))

    private fun review(card: String, grade: Grade, day: String = "2026-11-16", practice: Boolean = false) =
        Review(id = "$card-$grade-$day", card = card, grade = grade, practice = practice, day = d(day), at = "${day}T10:00:00.000Z")

    // --- deck sessions ---------------------------------------------------------------------------

    @Test fun deckSessionTakesEveryUnflaggedCardWeakestFirst() {
        val cards = listOf(
            card("c", box = 2, due = "2026-11-18"),
            card("b", box = 1, due = "2026-11-20"),
            card("a", box = 1, due = "2026-11-20"),
            card("z", box = 1, due = "2026-11-10"),
            card("flagged", box = 1, flagged = true),
            card("other", deck = "cryptopals"),
        )
        assertEquals(listOf("z", "a", "b", "c"), DeckSession.order(cards, "maths").map { it.id })
    }

    @Test fun tallyCountsGradesAndListsMissedCardsOnce() {
        val a = card("a"); val b = card("b"); val c = card("c"); val e = card("e")
        val t = Tally.of(
            listOf(
                Answer(a, Grade.GOOD, false), Answer(b, Grade.WRONG, false), Answer(c, Grade.HARD, false),
                Answer(b, Grade.AGAIN, false), Answer(e, Grade.SEEN, false), Answer(e, Grade.FLAG, false),
                Answer(c, Grade.RIGHT, false),
            ),
        )
        assertEquals(6, t.answered)
        assertEquals(2, t.recalled)
        assertEquals(1, t.hard)
        assertEquals(2, t.missed)
        assertEquals(listOf("b"), t.missedCards.map { it.id })
    }

    // --- stats text ------------------------------------------------------------------------------

    private fun stats(known: Int = 5, cards: Int = 41, answers: Int = 20, recalled: Int = 13, last: Long? = null) =
        DeckStats("maths", "Maths", cards, 12, known, listOf(30, 6, 3, 2, 0), answers, recalled, 4, last)

    @Test fun statsShowCountsNotPercentages() {
        assertEquals("Known 5 of 41", StatsText.known(stats()))
        assertEquals("Recall, last 14 days: 13 of 20", StatsText.recall(stats()))
        assertEquals("Recall, last 14 days: no answers yet", StatsText.recall(stats(answers = 0, recalled = 0)))
    }

    @Test fun lastReviewedReadsAsTodayYesterdayOrADate() {
        val z = ZoneOffset.UTC
        fun at(s: String) = java.time.Instant.parse(s).toEpochMilli()
        assertEquals("Not reviewed yet", StatsText.lastReviewed(null, today, z))
        assertEquals("Last reviewed today, 18:02", StatsText.lastReviewed(at("2026-11-17T18:02:11Z"), today, z))
        assertEquals("Last reviewed yesterday, 09:00", StatsText.lastReviewed(at("2026-11-16T09:00:00Z"), today, z))
        assertEquals("Last reviewed Nov 2", StatsText.lastReviewed(at("2026-11-02T09:00:00Z"), today, z))
        assertEquals("Last reviewed Dec 30 2025", StatsText.lastReviewed(at("2025-12-30T09:00:00Z"), today, z))
    }

    // --- the game rule: real only when due -----------------------------------------------------------

    @Test fun gameAnswersCountOnlyForDueCards() {
        val due = card("due", due = "2026-11-17")
        val later = card("later", due = "2026-11-20")
        assertFalse(Games.practice(GameKind.HAND, due, today))
        assertTrue(Games.practice(GameKind.HAND, later, today))
        assertFalse(Games.practice(GameKind.SPRINT, due, today))
        assertTrue(Games.practice(GameKind.SPRINT, later, today))
        // Patience never moves the schedule.
        assertTrue(Games.practice(GameKind.PATIENCE, due, today))
    }

    @Test fun onlyGoodAndRightWin() {
        assertEquals(setOf(Grade.GOOD, Grade.RIGHT), Grade.entries.filter { Games.won(it) }.toSet())
    }

    // --- Hand ------------------------------------------------------------------------------------

    @Test fun handDealsFiveDueCardsWithoutInfoCards() {
        val cards = (1..7).map { card("m$it", due = "2026-11-10") } + card("info", type = "info")
        val deal = Games.hand(cards, today, emptyMap())
        assertEquals(5, deal.cards.size)
        assertEquals(0, deal.extra)
        assertTrue(deal.cards.none { it.type == "info" })
    }

    @Test fun handFillsWithPracticeCardsWhenFewAreDue() {
        val cards = listOf(
            card("due1"), card("due2"),
            card("p1", due = "2026-11-25"), card("p2", due = "2026-11-25"), card("p3", due = "2026-11-25"), card("p4", due = "2026-11-25"),
        )
        val deal = Games.hand(cards, today, mapOf("p1" to 5L))
        assertEquals(listOf("due1", "due2", "p2", "p3", "p4"), deal.cards.map { it.id })
        assertEquals(3, deal.extra)
        assertEquals(
            "Only 2 cards are due, so 3 of these are practice and won't change the schedule.",
            Games.fallbackNote(GameKind.HAND, deal),
        )
    }

    @Test fun botAccuracyComesFromStatsThenLocalReviewsThenDefault() {
        val cards = listOf(card("a"), card("b"), card("x", deck = "squares"))
        val reply = StatsReply(listOf(stats(answers = 20, recalled = 13)), stats(), 0L)
        assertEquals(0.65, Games.botAccuracy("maths", reply, cards, emptyList(), today), 1e-9)
        val history = listOf(review("a", Grade.GOOD), review("b", Grade.WRONG), review("a", Grade.RIGHT), review("a", Grade.HARD))
        assertEquals(0.5, Games.botAccuracy("maths", null, cards, history, today), 1e-9)
        // Reviews older than 14 days don't count.
        assertEquals(Games.DEFAULT_BOT, Games.botAccuracy("maths", null, cards, listOf(review("a", Grade.GOOD, "2026-11-01")), today), 1e-9)
        assertEquals(Games.DEFAULT_BOT, Games.botAccuracy("squares", reply, cards, history, today), 1e-9)
    }

    @Test fun botAnswersAtItsAccuracy() {
        val r = Random(42)
        val wins = (1..10_000).count { Games.botAnswers(0.7, r) }
        assertTrue(wins in 6800..7200)
        assertFalse(Games.botAnswers(0.0, r))
        assertTrue(Games.botAnswers(1.0, r))
    }

    @Test fun handScoreAndResultWords() {
        val c = card("a")
        val tricks = listOf(
            Trick(c, Grade.GOOD, you = true, bot = false),
            Trick(c, Grade.WRONG, you = false, bot = true),
            Trick(c, Grade.RIGHT, you = true, bot = true),
        )
        assertEquals(Games.HandScore(2, 2), Games.score(tricks))
        assertEquals("You and the bot each won 2 of 3 tricks. A tie.", Games.handResult(Games.HandScore(2, 2), 3))
        // A loss by one trick reads like any other loss.
        assertEquals(
            "You won 2 of 5 tricks, the bot won 3. The bot wins this hand.",
            Games.handResult(Games.HandScore(2, 3), 5),
        )
    }

    // --- Patience --------------------------------------------------------------------------------

    @Test fun patienceUsesBoxesFourAndFiveLeastRecentlySeenFirst() {
        val cards = (1..12).map { card("k$it", box = if (it % 2 == 0) 4 else 5) } + card("low", box = 1)
        val seen = mapOf("k1" to 100L, "k2" to 50L)
        val deal = Games.patience(cards, emptyList(), seen, today)
        assertEquals(10, deal.cards.size)
        assertEquals(0, deal.extra)
        assertTrue(deal.cards.none { it.id == "low" })
        // Never-seen cards first, then k2 (seen at 50) before k1 (seen at 100).
        assertFalse(deal.cards.any { it.id == "k1" })
        assertNull(Games.fallbackNote(GameKind.PATIENCE, deal))
    }

    @Test fun patienceFallsBackToWellAnsweredCards() {
        val cards = listOf(
            card("top", box = 5),
            card("good-here", box = 1), // box 1, but answered well on this phone lately
            card("box3", box = 3), // no local answers, box 3
            card("box2", box = 2),
            card("bad-here", box = 2), // mostly missed here lately: left out
            card("new", box = 1), // never answered well: left out
            card("flagged", box = 5, flagged = true),
        )
        val history = listOf(
            review("good-here", Grade.GOOD), review("good-here", Grade.GOOD), review("good-here", Grade.AGAIN),
            review("bad-here", Grade.AGAIN), review("bad-here", Grade.AGAIN), review("bad-here", Grade.GOOD),
        )
        val deal = Games.patience(cards, history, emptyMap(), today)
        assertEquals(listOf("top", "good-here", "box3", "box2"), deal.cards.map { it.id })
        assertEquals(3, deal.extra)
        assertEquals(
            "Only 1 cards are in boxes 4 and 5 so far, so this round adds 3 cards you answered well recently.",
            Games.fallbackNote(GameKind.PATIENCE, deal),
        )
    }

    // --- Sprint ----------------------------------------------------------------------------------

    @Test fun sprintUsesOnlyAutoGradedCardsFromBoxThreeUp() {
        val cards = listOf(
            card("c3", type = "choice", box = 3), card("n5", type = "number", box = 5),
            card("s5", type = "self", box = 5), card("i5", type = "info", box = 5),
            card("c1", type = "choice", box = 1), card("n2", type = "number", box = 2),
        )
        val deal = Games.sprint(cards, emptyList(), emptyMap(), today)
        // c3 and n5 from the pool, then n2 as a fallback (box 2), never self or info, never the box-1 card.
        assertEquals(setOf("c3", "n5"), deal.cards.take(2).map { it.id }.toSet())
        assertEquals(listOf("n2"), deal.cards.drop(2).map { it.id })
        assertEquals(1, deal.extra)
    }

    @Test fun sprintCountsRightAnswersAndBests() {
        val c = card("a", type = "choice")
        val answers = listOf(Answer(c, Grade.RIGHT, true), Answer(c, Grade.WRONG, true), Answer(c, Grade.RIGHT, false))
        assertEquals(2, Games.sprintRight(answers))
        assertTrue(Games.isNewBest(null, 2))
        assertTrue(Games.isNewBest(1, 2))
        assertFalse(Games.isNewBest(2, 2))
        assertFalse(Games.isNewBest(null, 0))
    }

    @Test fun historyKeepsFourteenDays() {
        val h = listOf(review("a", Grade.GOOD, "2026-11-03"), review("a", Grade.GOOD, "2026-11-04"), review("a", Grade.GOOD, "2026-11-17"))
        assertEquals(listOf("2026-11-04", "2026-11-17"), History.trim(h, today).map { it.day.toString() })
    }
}
